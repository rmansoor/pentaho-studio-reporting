/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignLayout, DesignerDocument, DesignerElement } from './designerApi';
import { placements } from './arrange';
import { DEFAULT_SETTINGS, parseSettings } from './canvasSettings';
import { History } from './ops';
import { formatGuides, movingEdges, overlaps, parseGuides, snapEdges, snapLines, ticks, union } from './snap';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});

describe('guide lines', () => {
  it("read and write Report Designer's format", () => {
    expect(parseGuides('(true,72.0) (false,144.5)')).toEqual([{ position: 72, active: true }, { position: 144.5, active: false }]);
    expect(parseGuides(undefined)).toEqual([]);
    expect(parseGuides('rubbish')).toEqual([]);
    expect(formatGuides([{ position: 72, active: true }, { position: 144.5, active: false }])).toBe('(true,72.0) (false,144.5)');
    expect(formatGuides([])).toBeUndefined();
  });
});

describe('snapping', () => {
  it('snaps the closest edge within the threshold, to a line or the grid', () => {
    expect(snapEdges([10, 110], [113, 200], null, 5)).toEqual({ delta: 3, line: 113 });
    expect(snapEdges([10, 110], [120], null, 5)).toBeNull();
    expect(snapEdges([12], [], 5, 5)).toEqual({ delta: -2, line: 10 });
    // a line closer than the grid wins
    expect(snapEdges([12], [12.5], 5, 5)).toEqual({ delta: 0.5, line: 12.5 });
  });

  it('snaps to other elements, the band and guides, as switched on', () => {
    const report = el('r', 'master-report', [el('r.0', 'report-header', [el('a', 'label'), el('b', 'label')])]);
    const layout: DesignLayout = { bands: { 'r.0': { height: 60 } }, elements: { a: { x: 10, y: 5, width: 100, height: 20 }, b: { x: 200, y: 30, width: 50, height: 10 } }, ms: 1 };
    const placed = placements(report, layout);
    const guides = { x: [{ position: 300, active: true }, { position: 310, active: false }], y: [{ position: 45, active: true }] };
    const on = snapLines(placed, 'r.0', new Set(['a']), DEFAULT_SETTINGS, guides, { width: 468, height: 60 });
    expect(on).toEqual({ x: [0, 468, 200, 250], y: [0, 60, 30, 40] });
    const all = snapLines(placed, 'r.0', new Set(['a']), { ...DEFAULT_SETTINGS, snapToGuides: true }, guides, { width: 468, height: 60 });
    expect(all.x).toContain(300);
    expect(all.x).not.toContain(310);
    expect(all.y).toContain(45);
    expect(snapLines(placed, 'r.0', new Set(), { ...DEFAULT_SETTINGS, snapToElements: false }, guides, { width: 468, height: 60 })).toEqual({ x: [], y: [] });
  });

  it('moves snap both edges; resizes the dragged sides', () => {
    const b = { x: 10, y: 20, width: 100, height: 30 };
    expect(movingEdges(b, null)).toEqual({ x: [10, 110], y: [20, 50] });
    expect(movingEdges(b, 'se')).toEqual({ x: [110], y: [50] });
    expect(movingEdges(b, 'w')).toEqual({ x: [10], y: [] });
    expect(union([b, { x: 0, y: 40, width: 20, height: 20 }])).toEqual({ x: 0, y: 20, width: 110, height: 40 });
  });
});

describe('overlaps', () => {
  it('finds text elements that overlap in their band, not shapes or neighbours that only touch', () => {
    const report = el('r', 'master-report', [el('r.0', 'report-header', [el('a', 'label'), el('b', 'text-field'), el('c', 'label'), el('d', 'rectangle')])]);
    const layout: DesignLayout = {
      bands: {}, ms: 1,
      elements: { a: { x: 0, y: 0, width: 100, height: 20 }, b: { x: 90, y: 10, width: 50, height: 20 }, c: { x: 140, y: 10, width: 50, height: 20 }, d: { x: 0, y: 0, width: 400, height: 40 } },
    };
    expect([...overlaps(placements(report, layout))].sort()).toEqual(['a', 'b']);
  });
});

describe('rulers', () => {
  it('ticks in inches, millimetres and points, thinned when they would crowd', () => {
    const inch = ticks(144, 'in', 1.333);
    expect(inch.filter((t) => t.major).map((t) => [t.at, t.label])).toEqual([[0, '0'], [72, '1'], [144, '2']]);
    expect(inch).toHaveLength(17); // eighths
    const mm = ticks(72, 'mm', 2.667); // 200%: 1 mm is 7.6 px
    expect(mm.filter((t) => t.major).map((t) => t.label)).toEqual(['0', '10', '20']);
    expect(ticks(72, 'mm', 0.5).length).toBeLessThan(mm.length); // 1 mm would be 1.4 px apart: halves only
    expect(ticks(144, 'pt', 1).filter((t) => t.major).map((t) => t.label)).toEqual(['0', '72', '144']);
  });
});

describe('settings', () => {
  it("default to Report Designer's and keep only sensible stored values", () => {
    expect(parseSettings(null)).toEqual(DEFAULT_SETTINGS);
    expect(DEFAULT_SETTINGS).toMatchObject({ gridSize: 5, gridDivisions: 10, unit: 'in', showGrid: true, snapToGrid: false, snapToElements: true, snapToGuides: false, showOverlaps: true, alignmentHints: false });
    expect(parseSettings('{"gridSize":8,"snapToGrid":true,"unit":"mm","extra":1}')).toMatchObject({ gridSize: 8, snapToGrid: true, unit: 'mm' });
    expect(parseSettings('{"gridSize":-3,"unit":"furlong","showGrid":"yes","gridDivisions":1e9}')).toMatchObject({ gridSize: 1, unit: 'in', showGrid: true, gridDivisions: 100 });
    expect(parseSettings('not json')).toEqual(DEFAULT_SETTINGS);
  });
});

describe('repeated nudges', () => {
  const doc = (): DesignerDocument => ({
    version: 1, report: el('r', 'master-report', [el('r.0', 'report-header', [el('a', 'label', undefined, { styles: { x: '0' } })])]),
    parameters: [], bundle: [], opaqueValues: 0, path: '/x.prpt', fileVersion: '1', lastModified: 1,
  });
  const nudge = (h: History, x: number, t: number, key = 'nudge:a') => h.do({ kind: 'style', id: 'a', name: 'x', value: String(x) }, key, t);
  const x = (h: History) => h.doc.report.children![0].children![0].styles.x;

  it('are one undo step', () => {
    const h = new History(doc());
    nudge(h, 1, 1000);
    nudge(h, 2, 1200);
    nudge(h, 3, 1900);
    expect(x(h)).toBe('3');
    h.undo();
    expect(x(h)).toBe('0');
    expect(h.dirty).toBe(false);
    h.redo();
    expect(x(h)).toBe('3');
  });

  it('but not after a pause, another selection, another edit, or a save', () => {
    const h = new History(doc());
    nudge(h, 1, 1000);
    nudge(h, 2, 3000); // a pause
    h.undo();
    expect(x(h)).toBe('1');
    nudge(h, 5, 3100, 'nudge:b'); // another key
    nudge(h, 6, 3200);
    h.undo();
    expect(x(h)).toBe('5');
    h.do({ kind: 'rename', id: 'a', name: 'n' }); // another edit in between
    nudge(h, 7, 3300);
    h.undo();
    expect(x(h)).toBe('5');
    nudge(h, 8, 3400);
    h.saved('2', 2);
    nudge(h, 9, 3500); // after the save: its own step, so undo returns to the saved state
    h.undo();
    expect(x(h)).toBe('8');
    expect(h.dirty).toBe(false);
  });
});
