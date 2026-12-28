/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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

// ---------- RD-1.6 (CWBA-235): align, distribute, same size, layer order ----------

export type Align = 'left' | 'center' | 'right' | 'top' | 'middle' | 'bottom';
export type Distribute = 'left' | 'center' | 'right' | 'horizontal' | 'top' | 'middle' | 'bottom' | 'vertical';

/**
 * Align (Report Designer's AlignLeft... actions): every element lines up with the selection's outermost edge, or with
 * the middle of the whole selection. Needs two elements.
 */
export function align(placed: Map<string, Placed>, ids: string[], how: Align): Map<string, Box> {
  const out = new Map<string, Box>();
  const bs = ids.map((id) => [id, placed.get(id)!.box] as const);
  if (bs.length < 2) return out;
  const minX = Math.min(...bs.map(([, b]) => b.x));
  const maxX = Math.max(...bs.map(([, b]) => b.x + b.width));
  const minY = Math.min(...bs.map(([, b]) => b.y));
  const maxY = Math.max(...bs.map(([, b]) => b.y + b.height));
  for (const [id, b] of bs) {
    const x = how === 'left' ? minX : how === 'right' ? maxX - b.width : how === 'center' ? minX + (maxX - minX) / 2 - b.width / 2 : b.x;
    const y = how === 'top' ? minY : how === 'bottom' ? maxY - b.height : how === 'middle' ? minY + (maxY - minY) / 2 - b.height / 2 : b.y;
    if (x !== b.x || y !== b.y) out.set(id, { ...b, x, y });
  }
  return out;
}

/**
 * Distribute (Report Designer's Distribute... actions), ordered by position: the first and last elements stay and the
 * ones between get evenly spaced left edges, centres or right edges (or tops, middles, bottoms); "horizontal" and
 * "vertical" (justify) make the gaps between them equal. Needs three elements.
 */
export function distribute(placed: Map<string, Placed>, ids: string[], how: Distribute): Map<string, Box> {
  const out = new Map<string, Box>();
  if (ids.length < 3) return out;
  const across = ['left', 'center', 'right', 'horizontal'].includes(how);
  const pos = (b: Box) => (across ? b.x : b.y);
  const size = (b: Box) => (across ? b.width : b.height);
  const at = (b: Box, p: number): Box => (across ? { ...b, x: p } : { ...b, y: p });
  const bs = ids.map((id) => [id, placed.get(id)!.box] as const).sort((a, b) => pos(a[1]) - pos(b[1]));
  const n = bs.length;
  if (how === 'horizontal' || how === 'vertical') {
    const start = Math.min(...bs.map(([, b]) => pos(b)));
    const end = Math.max(...bs.map(([, b]) => pos(b) + size(b)));
    const gap = (end - start - bs.reduce((t, [, b]) => t + size(b), 0)) / (n - 1);
    let cur = start;
    for (const [id, b] of bs) {
      if (Math.abs(pos(b) - cur) > 0.001) out.set(id, at(b, cur));
      cur += size(b) + gap;
    }
    return out;
  }
  // the anchor: an element's left (top), centre (middle) or right (bottom) edge
  const k = how === 'left' || how === 'top' ? 0 : how === 'center' || how === 'middle' ? 0.5 : 1;
  const anchor = (b: Box) => pos(b) + size(b) * k;
  const first = anchor(bs[0][1]);
  const step = (anchor(bs[n - 1][1]) - first) / (n - 1);
  bs.forEach(([id, b], i) => {
    const p = first + step * i - size(b) * k;
    if (Math.abs(pos(b) - p) > 0.001) out.set(id, at(b, p));
  });
  return out;
}

/** Same width, height or size as the reference element (the one selected last). */
export function sameSize(placed: Map<string, Placed>, ids: string[], ref: string, what: 'width' | 'height' | 'both'): Map<string, Box> {
  const out = new Map<string, Box>();
  const r = placed.get(ref)?.box;
  if (!r) return out;
  for (const id of ids) {
    if (id === ref) continue;
    const b = placed.get(id)!.box;
    const n = { ...b, width: what === 'height' ? b.width : r.width, height: what === 'width' ? b.height : r.height };
    if (n.width !== b.width || n.height !== b.height) out.set(id, n);
  }
  return out;
}

export type Layer = 'top' | 'up' | 'down' | 'bottom';

/**
 * Layer order (Report Designer's Layer... actions): a band draws its elements in order, so the last is on top. Top and
 * bottom move the selected elements to the end or the start of their band (keeping their order); up and down move each
 * one step past its neighbour.
 */
export function layerOps(report: DesignerElement, ids: string[], how: Layer): Op[] {
  const ops: Op[] = [];
  const parents = new Map<string, DesignerElement>();
  const walk = (e: DesignerElement) => (e.children ?? []).forEach((c) => { if (ids.includes(c.id)) parents.set(c.id, e); walk(c); });
  walk(report);
  const byParent = new Map<DesignerElement, string[]>();
  for (const [id, p] of parents) byParent.set(p, [...(byParent.get(p) ?? []), id]);
  for (const [p, sel] of byParent) {
    const order = (p.children ?? []).map((c) => c.id);
    let next = [...order];
    if (how === 'top') next = [...order.filter((id) => !sel.includes(id)), ...order.filter((id) => sel.includes(id))];
    else if (how === 'bottom') next = [...order.filter((id) => sel.includes(id)), ...order.filter((id) => !sel.includes(id))];
    else if (how === 'up') {
      for (let i = next.length - 2; i >= 0; i--) if (sel.includes(next[i]) && !sel.includes(next[i + 1])) [next[i], next[i + 1]] = [next[i + 1], next[i]];
    } else {
      for (let i = 1; i < next.length; i++) if (sel.includes(next[i]) && !sel.includes(next[i - 1])) [next[i], next[i - 1]] = [next[i - 1], next[i]];
    }
    // moves that turn the current order into the new one, applied in order
    const cur = [...order];
    next.forEach((id, i) => {
      if (cur[i] !== id) {
        cur.splice(cur.indexOf(id), 1);
        cur.splice(i, 0, id);
        ops.push({ kind: 'move', id, parent: p.id, index: i });
      }
    });
  }
  return ops;
}
