/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignLayout, DesignerDocument, DesignerElement } from './designerApi';
import { batch, movable, num, placeOps, placements, rect, resized, rubberBand } from './arrange';
import { History, apply } from './ops';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});

/** Report header: a label at (10, 5), a band at (200, 0) holding a field at (4, 2); details: twenty labels; a read-only chart. */
function fixture() {
  const labels = Array.from({ length: 20 }, (_, i) => el(`r.1.${i}`, 'label', undefined, { styles: { x: String(i * 20), y: '0', 'min-width': '18', 'min-height': '12' } }));
  const report = el('r', 'master-report', [
    el('r.0', 'report-header', [
      el('r.0.0', 'label', undefined, { styles: { x: '10', y: '5', 'min-width': '100', 'min-height': '20' } }),
      el('r.0.1', 'band', [el('r.0.1.0', 'text-field', undefined, { styles: { x: '4', y: '2' } })], { styles: { x: '200', y: '0' } }),
      el('r.0.2', 'legacy-chart', undefined, { readOnly: 'charts (RD-8)' }),
    ]),
    el('r.1', 'itemband', labels),
  ]);
  const layout: DesignLayout = {
    bands: { 'r.0': { height: 60 }, 'r.1': { height: 14 } },
    elements: {
      'r.0.0': { x: 10, y: 5, width: 100, height: 20 },
      'r.0.1': { x: 200, y: 0, width: 120, height: 40 },
      'r.0.1.0': { x: 204, y: 2, width: 100, height: 14 },
      'r.0.2': { x: 350, y: 0, width: 80, height: 50 },
      ...Object.fromEntries(labels.map((l, i) => [l.id, { x: i * 20, y: 0, width: 18, height: 12 }])),
    },
    ms: 1,
  };
  const doc: DesignerDocument = { version: 1, report, parameters: [], bundle: [], opaqueValues: 0, path: '/x.prpt', fileVersion: '1', lastModified: 1 };
  return { doc, layout, placed: placements(report, layout) };
}

const styles = (d: DesignerDocument, id: string) => {
  const find = (e: DesignerElement): DesignerElement | undefined => (e.id === id ? e : (e.children ?? []).map(find).find(Boolean));
  return find(d.report)!.styles;
};

describe('placements', () => {
  it("knows each element's band, root band and its band's origin", () => {
    const { placed } = fixture();
    expect(placed.get('r.0.1.0')).toMatchObject({ root: 'r.0', origin: { x: 200, y: 0 }, box: { x: 204, y: 2 } });
    expect(placed.get('r.1.5')).toMatchObject({ root: 'r.1', origin: { x: 0, y: 0 } });
    expect(placed.get('r.1.5')!.parent.id).toBe('r.1');
  });

  it('moves and resizes only what may change, and not what moves with its band', () => {
    const { doc, placed } = fixture();
    expect(movable(doc.report, placed, ['r.0.0', 'r.0.2', 'r.0.1', 'r.0.1.0', 'r.0'])).toEqual(['r.0.0', 'r.0.1']);
  });
});

describe('moving', () => {
  it('moves one element: its position changes, nothing else', () => {
    const { doc, placed } = fixture();
    const p = placed.get('r.0.0')!;
    const op = batch(placeOps(p, { ...p.box, x: 25, y: 9 }, null, false))!;
    const after = apply(doc, op).doc;
    expect(styles(after, 'r.0.0')).toEqual({ x: '25', y: '9', 'min-width': '100', 'min-height': '20' });
  });

  it('places an element in a nested band relative to that band', () => {
    const { doc, placed } = fixture();
    const p = placed.get('r.0.1.0')!;
    const after = apply(doc, batch(placeOps(p, { ...p.box, x: 210, y: 6 }, null, false))!).doc;
    expect(styles(after, 'r.0.1.0')).toMatchObject({ x: '10', y: '6' });
  });

  it('moves twenty elements as one undo step', () => {
    const { doc, placed } = fixture();
    const ids = movable(doc.report, placed, doc.report.children![1].children!.map((c) => c.id));
    expect(ids).toHaveLength(20);
    const h = new History(doc);
    h.do(batch(ids.flatMap((id) => { const p = placed.get(id)!; return placeOps(p, { ...p.box, x: p.box.x + 5, y: p.box.y + 1 }, null, false); }))!);
    expect(ids.map((id) => styles(h.doc, id).x)).toEqual(Array.from({ length: 20 }, (_, i) => String(i * 20 + 5)));
    expect(styles(h.doc, 'r.1.19').y).toBe('1');
    h.undo();
    expect(h.dirty).toBe(false);
    expect(styles(h.doc, 'r.1.19')).toMatchObject({ x: '380', y: '0' });
  });

  it('moving onto another band reparents, positioned in that band', () => {
    const { doc, placed } = fixture();
    const p = placed.get('r.0.0')!;
    const target = { band: doc.report.children![1], origin: { x: 0, y: 0 }, size: { width: 468, height: 14 } };
    const h = new History(doc);
    h.do(batch(placeOps(p, { ...p.box, x: 30, y: 2 }, target, false))!);
    expect(h.doc.report.children![0].children!.map((c) => c.id)).not.toContain('r.0.0');
    expect(h.doc.report.children![1].children!.at(-1)).toMatchObject({ id: 'r.0.0', styles: { x: '30', y: '2' } });
    h.undo();
    expect(h.doc.report.children![0].children![0]).toMatchObject({ id: 'r.0.0', styles: { x: '10', y: '5' } });
  });

  it('into a nested band, relative to it', () => {
    const { doc, placed } = fixture();
    const p = placed.get('r.0.0')!;
    const after = apply(doc, batch(placeOps(p, { ...p.box, x: 230, y: 12 }, { band: placed.get('r.0.1')!.el, origin: { x: 200, y: 0 }, size: { width: 120, height: 40 } }, false))!).doc;
    expect(after.report.children![0].children![0].children!.at(-1)).toMatchObject({ id: 'r.0.0', styles: { x: '30', y: '12' } });
  });

  it('writes a position the element only had from its layout, never a negative one', () => {
    const { placed } = fixture();
    const p = { ...placed.get('r.0.0')!, el: el('z', 'label') };
    expect(placeOps(p, { x: 10, y: -4, width: 100, height: 20 }, null, false)).toEqual([
      { kind: 'style', id: 'z', name: 'x', value: '10' },
      { kind: 'style', id: 'z', name: 'y', value: '0' },
    ]);
    expect(batch(placeOps(placed.get('r.0.0')!, placed.get('r.0.0')!.box, null, false))).toBeNull();
  });
});

describe('resizing', () => {
  it('each handle changes its sides and never turns the box inside out', () => {
    const b = { x: 10, y: 10, width: 100, height: 20 };
    expect(resized(b, 'se', 5, 4)).toEqual({ x: 10, y: 10, width: 105, height: 24 });
    expect(resized(b, 'nw', 5, 4)).toEqual({ x: 15, y: 14, width: 95, height: 16 });
    expect(resized(b, 'e', -500, 0)).toEqual({ x: 10, y: 10, width: 0, height: 20 });
    expect(resized(b, 'n', 0, 50)).toEqual({ x: 10, y: 30, width: 100, height: 0 });
  });

  it('sets the minimum size (and the position for a top or left handle), for one or twenty elements', () => {
    const { doc, placed } = fixture();
    const one = placed.get('r.0.0')!;
    expect(placeOps(one, resized(one.box, 'w', -10, 0), null, true)).toEqual([
      { kind: 'style', id: 'r.0.0', name: 'x', value: '0' },
      { kind: 'style', id: 'r.0.0', name: 'min-width', value: '110' },
    ]);
    const ids = doc.report.children![1].children!.map((c) => c.id);
    const after = apply(doc, batch(ids.flatMap((id) => placeOps(placed.get(id)!, resized(placed.get(id)!.box, 'se', 2, 3), null, true)))!).doc;
    expect(ids.every((id) => styles(after, id)['min-width'] === '20' && styles(after, id)['min-height'] === '15')).toBe(true);
  });
});

describe('percentages', () => {
  it('a percentage position or size stays a percentage of the band, as Report Designer keeps it', () => {
    const { placed } = fixture();
    const p = { ...placed.get('r.0.0')!, el: el('pc', 'label', undefined, { styles: { x: '-10', y: '5', 'min-width': '-25', 'min-height': '20' } }) };
    // the report header is 468 x 60: x 10% = 46.8 pt, width 25% = 117 pt
    expect(placeOps(p, { x: 93.6, y: 5, width: 117, height: 20 }, null, true)).toEqual([{ kind: 'style', id: 'pc', name: 'x', value: '-20' }]);
    expect(placeOps(p, { x: 46.8, y: 5, width: 234, height: 20 }, null, true)).toEqual([{ kind: 'style', id: 'pc', name: 'min-width', value: '-50' }]);
    // moved into the 120 x 40 nested band: still a percentage, of that band
    expect(placeOps(p, { x: 212, y: 5, width: 117, height: 20 }, { band: placed.get('r.0.1')!.el, origin: { x: 200, y: 0 }, size: { width: 120, height: 40 } }, false)).toEqual([
      { kind: 'move', id: 'pc', parent: 'r.0.1', index: Number.MAX_SAFE_INTEGER },
      { kind: 'style', id: 'pc', name: 'x', value: '-10' },
    ]);
  });
});

describe('rubber band', () => {
  it('selects the elements it touches in its band, lines included', () => {
    const { placed } = fixture();
    expect(rubberBand(placed, 'r.1', rect(30, 20, 65, 5))).toEqual(['r.1.1', 'r.1.2', 'r.1.3']);
    expect(rubberBand(placed, 'r.0', rect(0, 0, 220, 6)).sort()).toEqual(['r.0.0', 'r.0.1', 'r.0.1.0']);
    const line = new Map([['l', { ...placed.get('r.1.0')!, box: { x: 5, y: 5, width: 100, height: 0 } }]]);
    expect(rubberBand(line, 'r.1', rect(0, 0, 10, 5.2))).toEqual(['l']);
  });

  it('formats numbers as styles', () => {
    expect([num(12), num(12.5), num(1 / 3), num(-0)]).toEqual(['12', '12.5', '0.33', '0']);
  });
});

describe('sub-reports', () => {
  it('are one box: what is inside one is not placed', () => {
    const sub = el('r.0.9', 'sub-report', [el('r.0.9.0', 'relational-group', [el('r.0.9.0.0', 'group-data-body')])]);
    const report = el('r', 'master-report', [el('r.0', 'report-header', [sub])]);
    const layout: DesignLayout = { bands: {}, elements: { 'r.0.9': { x: 0, y: 0, width: 400, height: 30 }, 'r.0.9.0': { x: 0, y: 0, width: 400, height: 30 }, 'r.0.9.0.0': { x: 0, y: 0, width: 400, height: 30 } }, ms: 1 };
    expect([...placements(report, layout).keys()]).toEqual(['r.0.9']);
  });
});
