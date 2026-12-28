/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement } from './designerApi';
import { SHAPES } from './canvasStyle';
import { isSubReport } from './subreports';
import type { Box, Handle, Placed } from './arrange';
import type { CanvasSettings } from './canvasSettings';
import { designerTexts as t } from '../i18n/designer';

/**
 * Grid, snapping, guides, rulers and overlaps (RD-1.5, CWBA-234), as Report Designer has them. Positions are in points
 * in a root band (x across the page, y down the band).
 */

/** Report Designer keeps guide lines in the report: across the page on the report, down each band on the band. */
export const DESIGNER_NS = 'http://reporting.pentaho.org/namespaces/report-designer/2.0';
/** On the report: the x positions of the vertical guides (Report Designer's "horizontal" lineal model). */
export const X_GUIDES = 'HorizontalGuideLines';
/** On each root band: the y positions of the horizontal guides. */
export const Y_GUIDES = 'VerticalGuideLines';

export interface Guide {
  position: number;
  active: boolean;
}

/** Guide lines as Report Designer writes them: "(true,72.0) (false,144.5)". */
export function parseGuides(v: unknown): Guide[] {
  if (typeof v !== 'string') return [];
  const out: Guide[] = [];
  for (const m of v.matchAll(/\(\s*(\w*)\s*,\s*(\d*(?:\.\d*)?)\s*\)/g)) {
    const position = Number(m[2]);
    if (Number.isFinite(position)) out.push({ position, active: m[1] === 'true' });
  }
  return out;
}

export function formatGuides(gs: Guide[]): string | undefined {
  if (!gs.length) return undefined;
  // Report Designer writes Java doubles: always with a decimal point
  return gs.map((g) => `(${g.active},${Number.isInteger(g.position) ? `${g.position}.0` : String(g.position)})`).join(' ');
}

export const guidesOf = (el: DesignerElement, name: string) => parseGuides(el.attributes[DESIGNER_NS]?.[name]);

/** A snap: how far to shift, and the line it lines up with (for an alignment hint). */
export interface Snap {
  delta: number;
  line: number;
}

/**
 * The snap for edges that move: the nearest candidate line (or grid line) within the threshold of any edge.
 * Null when nothing is close enough.
 */
export function snapEdges(edges: number[], lines: number[], grid: number | null, threshold: number): Snap | null {
  let best: Snap | null = null;
  const consider = (edge: number, line: number) => {
    const d = line - edge;
    if (Math.abs(d) <= threshold && (!best || Math.abs(d) < Math.abs(best.delta))) best = { delta: d, line };
  };
  for (const e of edges) {
    for (const l of lines) consider(e, l);
    if (grid && grid > 0) consider(e, Math.round(e / grid) * grid);
  }
  return best;
}

/** The lines an element can snap to in a root band: other elements' edges and the active guides, as switched on. */
export function snapLines(placed: Map<string, Placed>, root: string, exclude: Set<string>, settings: CanvasSettings,
  guides: { x: Guide[]; y: Guide[] }, bandSize: { width: number; height: number }): { x: number[]; y: number[] } {
  const x: number[] = [];
  const y: number[] = [];
  if (settings.snapToElements) {
    // the band's own edges count, as in Report Designer
    x.push(0, bandSize.width);
    y.push(0, bandSize.height);
    for (const [id, p] of placed) {
      if (p.root !== root || exclude.has(id)) continue;
      x.push(p.box.x, p.box.x + p.box.width);
      y.push(p.box.y, p.box.y + p.box.height);
    }
  }
  if (settings.snapToGuides) {
    x.push(...guides.x.filter((g) => g.active).map((g) => g.position));
    y.push(...guides.y.filter((g) => g.active).map((g) => g.position));
  }
  return { x, y };
}

/** The box around boxes. */
export function union(boxes: Box[]): Box {
  const x = Math.min(...boxes.map((b) => b.x));
  const y = Math.min(...boxes.map((b) => b.y));
  return { x, y, width: Math.max(...boxes.map((b) => b.x + b.width)) - x, height: Math.max(...boxes.map((b) => b.y + b.height)) - y };
}

/** The edges of a box a gesture moves: both for a move, the dragged sides for a resize. */
export function movingEdges(b: Box, h: Handle | null): { x: number[]; y: number[] } {
  if (!h) return { x: [b.x, b.x + b.width], y: [b.y, b.y + b.height] };
  return {
    x: h.includes('w') ? [b.x] : h.includes('e') ? [b.x + b.width] : [],
    y: h.includes('n') ? [b.y] : h.includes('s') ? [b.y + b.height] : [],
  };
}

/**
 * Elements that overlap another element of their band (Report Designer highlights them: overlapping text can't be
 * exported to table formats). Shapes, lines and bands are left out, as they're meant to sit under or around others.
 */
export function overlaps(placed: Map<string, Placed>): Set<string> {
  const out = new Set<string>();
  const byParent = new Map<string, Placed[]>();
  for (const p of placed.values()) {
    if (SHAPES.has(p.el.type) || isSubReport(p.el)) continue;
    const list = byParent.get(p.parent.id) ?? [];
    list.push(p);
    byParent.set(p.parent.id, list);
  }
  for (const list of byParent.values()) {
    for (let i = 0; i < list.length; i++) {
      for (let j = i + 1; j < list.length; j++) {
        const a = list[i].box;
        const b = list[j].box;
        const w = Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x);
        const h = Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y);
        if (w > 0.01 && h > 0.01) {
          out.add(list[i].el.id);
          out.add(list[j].el.id);
        }
      }
    }
  }
  return out;
}

/** Ruler units: points per unit, and the major and minor tick steps in that unit. */
export const UNITS = {
  // labels in the user's language when read (CWBA-54)
  in: { get label() { return t('units.in'); }, perUnit: 72, major: 1, minor: 1 / 8 },
  mm: { get label() { return t('units.mm'); }, perUnit: 72 / 25.4, major: 10, minor: 1 },
  cm: { get label() { return t('units.cm'); }, perUnit: 72 / 2.54, major: 1, minor: 0.1 },
  pt: { get label() { return t('units.pt'); }, perUnit: 1, major: 72, minor: 9 },
} as const;
export type Unit = keyof typeof UNITS;

/** Ruler ticks over a length in points: each tick's position (points), whether it is major, and its label. */
export function ticks(lengthPt: number, unit: Unit, scale: number): { at: number; major: boolean; label?: string }[] {
  const u = UNITS[unit];
  const minorPt = u.minor * u.perUnit;
  // minor ticks closer than 4 px are left out; then halves of the major step
  const step = minorPt * scale >= 4 ? u.minor : u.major / 2;
  const out: { at: number; major: boolean; label?: string }[] = [];
  const n = Math.floor(lengthPt / (step * u.perUnit) + 1e-9);
  const perMajor = Math.round(u.major / step);
  for (let i = 0; i <= n; i++) {
    const major = i % perMajor === 0;
    const value = Math.round(i * step * 1000) / 1000;
    out.push({ at: i * step * u.perUnit, major, label: major ? String(value) : undefined });
  }
  return out;
}
