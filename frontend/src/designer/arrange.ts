import { bands, points, type DesignLayout, type DesignerElement } from './designerApi';
import { lockedBy, type Op } from './ops';

/**
 * Selecting, moving and resizing elements on the band canvas (RD-1.4, CWBA-233), as geometry over the design layout.
 * Boxes are in points. The layout gives each element's box relative to its root-level band; an element's own
 * position (the styles x and y) is relative to the band it is in, so a nested band's elements are placed relative
 * to that band. Moving keeps the element's size; resizing sets its minimum width and height, as Report Designer does.
 */

export interface Box {
  x: number;
  y: number;
  width: number;
  height: number;
}

export type Handle = 'n' | 's' | 'e' | 'w' | 'ne' | 'nw' | 'se' | 'sw';
export const HANDLES: Handle[] = ['nw', 'n', 'ne', 'e', 'se', 's', 'sw', 'w'];

/** Shift+arrow nudges by the grid step: Report Designer's default grid is 4 pt. */
export const GRID = 4;

/** Where an element is: its band, the root band it is drawn in, its box there, and its band's origin there. */
export interface Placed {
  el: DesignerElement;
  parent: DesignerElement;
  root: string;
  box: Box;
  origin: { x: number; y: number };
  /** Its band's size: what a percentage position or size (a negative style value) is a share of. */
  size: { width: number; height: number };
}

/**
 * Every element the layout places, by id (inside nested bands too, but not inside sub-reports). `boxes` overrides the layout's boxes (the canvas's own boxes for an edit
 * whose layout hasn't arrived yet).
 */
export function placements(report: DesignerElement, layout: DesignLayout | undefined, boxes?: Map<string, Box>, pageWidth = 468): Map<string, Placed> {
  const out = new Map<string, Placed>();
  if (!layout) return out;
  const walk = (parent: DesignerElement, root: string, origin: { x: number; y: number }, size: { width: number; height: number }) => {
    for (const c of parent.children ?? []) {
      const box = boxes?.get(c.id) ?? layout.elements[c.id];
      if (!box) continue;
      const b = { x: box.x, y: box.y, width: box.width, height: box.height };
      out.set(c.id, { el: c, parent, root, box: b, origin, size });
      // a band inside a band holds elements of its own; a sub-report is one box (its content is another report)
      if (c.type === 'band') walk(c, root, { x: b.x, y: b.y }, { width: b.width, height: b.height });
    }
  };
  for (const { el } of bands(report)) walk(el, el.id, { x: 0, y: 0 }, { width: pageWidth, height: layout.bands[el.id]?.height ?? 0 });
  return out;
}

/**
 * The elements a move or resize applies to: the selected ones the designer may change (not read-only, not inside a
 * read-only part), without those inside another selected element (they move with it).
 */
export function movable(report: DesignerElement, placed: Map<string, Placed>, selection: string[]): string[] {
  const set = new Set(selection.filter((id) => placed.has(id) && !lockedBy(report, id)));
  const inside = (id: string): boolean => {
    for (const s of set) {
      if (s !== id && isWithin(placed.get(s)!.el, id)) return true;
    }
    return false;
  };
  return [...set].filter((id) => !inside(id));
}

function isWithin(e: DesignerElement, id: string): boolean {
  return (e.children ?? []).some((c) => c.id === id || isWithin(c, id));
}

/** A box resized by dragging one of its handles; it never turns inside out. */
export function resized(b: Box, h: Handle, dx: number, dy: number): Box {
  let { x, y, width, height } = b;
  if (h.includes('e')) width = Math.max(0, width + dx);
  if (h.includes('s')) height = Math.max(0, height + dy);
  if (h.includes('w')) {
    const d = Math.min(dx, width);
    x += d;
    width -= d;
  }
  if (h.includes('n')) {
    const d = Math.min(dy, height);
    y += d;
    height -= d;
  }
  return { x, y, width, height };
}

export const intersects = (a: Box, b: Box) => a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;

/** A rectangle from two corners. */
export const rect = (x1: number, y1: number, x2: number, y2: number): Box => ({ x: Math.min(x1, x2), y: Math.min(y1, y2), width: Math.abs(x2 - x1), height: Math.abs(y2 - y1) });

/** Rubber-band selection in a root band: its elements whose box the rectangle touches (zero-size lines included). */
export function rubberBand(placed: Map<string, Placed>, root: string, r: Box): string[] {
  const out: string[] = [];
  for (const [id, p] of placed) {
    if (p.root !== root) continue;
    const b = { ...p.box, width: Math.max(p.box.width, 0.5), height: Math.max(p.box.height, 0.5) };
    if (intersects(r, b)) out.push(id);
  }
  return out;
}

/** A number as a style value: two decimals at most, no trailing zeros. */
export function num(n: number): string {
  return String(Math.round(n * 100) / 100);
}

/** Where a move puts an element: a band other than its own, and that band's origin in the target root band. */
export interface Target {
  band: DesignerElement;
  origin: { x: number; y: number };
  size: { width: number; height: number };
}

/**
 * The operations that put an element at a box (in its root band's points; for a move to another band, in that band's
 * root band): into the target band when it isn't the element's own, then its position, and its size when resized.
 * Only values that change are written. A position or size the element gives as a percentage of its band stays a
 * percentage (of the band it ends up in), as Report Designer keeps it.
 */
export function placeOps(p: Placed, box: Box, target: Target | null, sized: boolean): Op[] {
  const ops: Op[] = [];
  const moved = !!target && target.band.id !== p.parent.id;
  const origin = moved ? target!.origin : p.origin;
  const size = moved ? target!.size : p.size;
  if (moved) {
    ops.push({ kind: 'move', id: p.el.id, parent: target!.band.id, index: Number.MAX_SAFE_INTEGER });
  }
  /** Writes a value in points, or as a percentage of `base` when the element gives it as one. */
  const set = (name: string, v: number, base: number, fallback: number) => {
    const own = points(p.el.styles[name]);
    const pct = own != null && own < 0 && base > 0;
    const value = pct ? -(v * 100) / base : v;
    // a value the element doesn't set itself is compared with what it is drawn at (a position: always written)
    const current = own != null && (pct || own >= 0) ? own : fallback;
    if (!(Math.abs(value - current) <= 0.004) || (moved && pct)) ops.push({ kind: 'style', id: p.el.id, name, value: num(value) });
  };
  set('x', Math.max(0, box.x - origin.x), size.width, Number.NaN);
  set('y', Math.max(0, box.y - origin.y), size.height, Number.NaN);
  if (sized) {
    set('min-width', box.width, size.width, p.box.width);
    set('min-height', box.height, size.height, p.box.height);
  }
  return ops;
}

/** One undo step for a whole move or resize, or null when nothing changes. */
export function batch(ops: Op[]): Op | null {
  return ops.length ? { kind: 'batch', ops } : null;
}
