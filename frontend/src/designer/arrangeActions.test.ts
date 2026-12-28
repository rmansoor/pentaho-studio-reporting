/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignLayout, DesignerDocument, DesignerElement, DesignerMetadata } from './designerApi';
import { align, distribute, layerOps, placements, sameSize, type Box } from './arrange';
import { messageFields } from '@studio/common/report/formatPatterns';
import { morphOps } from './morph';
import { History, apply } from './ops';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});

/** The test selection: three boxes of different sizes, out of order. */
const BOXES: Record<string, Box> = {
  a: { x: 10, y: 40, width: 50, height: 10 },
  b: { x: 200, y: 5, width: 100, height: 30 },
  c: { x: 90, y: 20, width: 20, height: 20 },
};
function fixture() {
  const report = el('r', 'master-report', [el('r.0', 'report-header', [el('a', 'label'), el('b', 'text-field'), el('c', 'label'), el('d', 'label')])]);
  const layout: DesignLayout = { bands: { 'r.0': { height: 60 } }, elements: { ...BOXES, d: { x: 0, y: 0, width: 5, height: 5 } }, ms: 1 };
  return { report, placed: placements(report, layout) };
}
const ids = ['a', 'b', 'c'];
const xs = (m: Map<string, Box>) => Object.fromEntries(ids.map((id) => [id, (m.get(id) ?? BOXES[id]).x]));
const ys = (m: Map<string, Box>) => Object.fromEntries(ids.map((id) => [id, (m.get(id) ?? BOXES[id]).y]));

describe('align (to the selection)', () => {
  const { placed } = fixture();
  it.each([
    ['left', { a: 10, b: 10, c: 10 }],
    ['right', { a: 250, b: 200, c: 280 }],
    ['center', { a: 130, b: 105, c: 145 }], // the selection spans 10..300: centre 155
  ] as const)('%s', (how, want) => expect(xs(align(placed, ids, how))).toEqual(want));
  it.each([
    ['top', { a: 5, b: 5, c: 5 }],
    ['bottom', { a: 40, b: 20, c: 30 }],
    ['middle', { a: 22.5, b: 12.5, c: 17.5 }], // 5..50: middle 27.5
  ] as const)('%s', (how, want) => expect(ys(align(placed, ids, how))).toEqual(want));
  it('needs two elements, and leaves alone what is already there', () => {
    expect(align(placed, ['a'], 'left').size).toBe(0);
    expect([...align(placed, ids, 'left').keys()]).toEqual(['b', 'c']);
  });
});

describe('distribute (the outermost stay)', () => {
  const { placed } = fixture();
  // sorted by x: a (10..60, centre 35), c (90..110), b (200..300, centre 250)
  it.each([
    ['left', { a: 10, b: 200, c: 105 }],
    ['center', { a: 10, b: 200, c: 132.5 }], // centres 35 .. 250: the middle one's at 142.5
    ['right', { a: 10, b: 200, c: 160 }], // right edges 60 .. 300: 180
    ['horizontal', { a: 10, b: 200, c: 120 }], // 10..300 holds 170 of widths: gaps of 60
  ] as const)('%s', (how, want) => expect(xs(distribute(placed, ids, how))).toEqual(want));
  // sorted by y: b (5..35), c (20..40), a (40..50)
  it.each([
    ['top', { a: 40, b: 5, c: 22.5 }],
    ['middle', { a: 40, b: 5, c: 22.5 }], // middles 20 .. 45: 32.5
    ['bottom', { a: 40, b: 5, c: 22.5 }], // bottoms 35 .. 50: 42.5
    ['vertical', { a: 40, b: 5, c: 27.5 }], // 5..50 holds 60 of heights: gaps of -7.5 (they overlap)
  ] as const)('%s', (how, want) => expect(ys(distribute(placed, ids, how))).toEqual(want));
  it('needs three elements', () => expect(distribute(placed, ['a', 'b'], 'left').size).toBe(0));
});

describe('same size', () => {
  const { placed } = fixture();
  it('takes the last selected element as the reference', () => {
    const m = sameSize(placed, ids, 'c', 'both');
    expect([...m.entries()]).toEqual([['a', { ...BOXES.a, width: 20, height: 20 }], ['b', { ...BOXES.b, width: 20, height: 20 }]]);
    expect(sameSize(placed, ids, 'b', 'width').get('a')).toEqual({ ...BOXES.a, width: 100 });
    expect(sameSize(placed, ids, 'b', 'height').get('a')).toEqual({ ...BOXES.a, height: 30 });
  });
});

describe('layer order', () => {
  const order = (how: 'top' | 'up' | 'down' | 'bottom', sel: string[]) => {
    const { report } = fixture();
    const doc: DesignerDocument = { version: 1, report, parameters: [], bundle: [], opaqueValues: 0, path: '/x.prpt', fileVersion: '1', lastModified: 1 };
    const after = apply(doc, { kind: 'batch', ops: layerOps(report, sel, how) }).doc;
    return after.report.children![0].children!.map((c) => c.id).join('');
  };
  it.each([
    ['top', ['a'], 'bcda'], ['bottom', ['c'], 'cabd'], ['up', ['a'], 'bacd'], ['down', ['c'], 'acbd'],
    ['up', ['d'], 'abcd'], ['down', ['a'], 'abcd'], ['top', ['a', 'c'], 'bdac'], ['up', ['a', 'b'], 'cabd'],
  ] as const)('%s of %j', (how, sel, want) => expect(order(how, [...sel])).toBe(want));
});

describe('morph', () => {
  const md: DesignerMetadata = {
    locale: 'en',
    elements: [
      { name: 'label', label: 'Label', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'value' }] },
      { name: 'message', label: 'Message', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'value' }] },
      { name: 'text-field', label: 'Text field', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'field' }] },
      { name: 'date-field', label: 'Date field', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'field' }, { namespace: CORE, name: 'format-string' }] },
      { name: 'number-field', label: 'Number field', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'field' }, { namespace: CORE, name: 'format-string' }] },
    ],
  };
  const doc = (e: DesignerElement): DesignerDocument => ({ version: 1, report: el('r', 'master-report', [el('r.0', 'report-header', [e])]), parameters: [], bundle: [], opaqueValues: 0, path: '/x', fileVersion: '1', lastModified: 1 });
  const morphed = (e: DesignerElement, to: string) => apply(doc(e), { kind: 'batch', ops: morphOps(e, to, md) }).doc.report.children![0].children![0];

  it("reads Report Designer's message fields", () => {
    expect(messageFields('On $(ORDERDATE, date, MMMM dd, yyyy) for $(TOTAL, number, #,##0.00) by $(NAME)')).toEqual([
      { field: 'ORDERDATE', type: 'date', format: 'MMMM dd, yyyy' }, { field: 'TOTAL', type: 'number', format: '#,##0.00' }, { field: 'NAME', type: undefined, format: undefined },
    ]);
  });

  it('a message becomes a date, number or text field from its fields', () => {
    const m = el('m', 'message', undefined, { name: 'n', styles: { 'font-size': '14' }, attributes: { [CORE]: { value: 'On $(ORDERDATE, date, MMMM dd, yyyy) for $(TOTAL, number, #,##0.00)' } } });
    expect(morphed(m, 'date-field')).toMatchObject({ id: 'm', type: 'date-field', name: 'n', styles: { 'font-size': '14' }, attributes: { [CORE]: { field: 'ORDERDATE', 'format-string': 'MMMM dd, yyyy' } } });
    expect(morphed(m, 'date-field').attributes[CORE].value).toBeUndefined();
    expect(morphed(m, 'number-field').attributes[CORE]).toEqual({ field: 'TOTAL', 'format-string': '#,##0.00' });
    expect(morphed(m, 'text-field').attributes[CORE]).toEqual({ field: 'ORDERDATE' });
    expect(morphed(m, 'label').attributes[CORE]).toEqual({ value: 'On $(ORDERDATE, date, MMMM dd, yyyy) for $(TOTAL, number, #,##0.00)' });
  });

  it('a field becomes a message with its format', () => {
    const d = el('d', 'date-field', undefined, { attributes: { [CORE]: { field: 'ORDERDATE', 'format-string': 'yyyy-MM-dd' } } });
    expect(morphed(d, 'message').attributes[CORE]).toEqual({ value: '$(ORDERDATE, date, yyyy-MM-dd)' });
    expect(morphed(el('t', 'text-field', undefined, { attributes: { [CORE]: { field: 'NAME' } } }), 'message').attributes[CORE]).toEqual({ value: '$(NAME)' });
  });

  it('a label becomes a text field without its text, and back in one undo', () => {
    const l = el('l', 'label', undefined, { attributes: { [CORE]: { value: 'Hello' } } });
    const h = new History(doc(l));
    h.do({ kind: 'batch', ops: morphOps(l, 'text-field', md) });
    expect(h.doc.report.children![0].children![0]).toMatchObject({ type: 'text-field', attributes: {} });
    h.undo();
    expect(h.doc.report.children![0].children![0]).toMatchObject({ type: 'label', attributes: { [CORE]: { value: 'Hello' } } });
  });

  it('only between basic types', () => {
    expect(morphOps(el('b', 'band', []), 'label', md)).toEqual([]);
    expect(() => apply(doc(el('x', 'label')), { kind: 'retype', id: 'x', type: 'legacy-chart' })).toThrow();
  });
});
