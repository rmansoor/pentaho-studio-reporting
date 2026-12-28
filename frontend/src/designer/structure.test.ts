/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { History, apply } from './ops';
import { DESIGNER_NS, HIDE, hideOp, isHiddenInDesigner, pathTo, treeDrop, whereOnRow } from './structure';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});
function doc(): DesignerDocument {
  return {
    version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
    report: el('r', 'master-report', [
      el('r.0', 'report-header', [el('a', 'label'), el('b', 'label'), el('c', 'label'), el('n', 'band', [el('n.0', 'label')]), el('s', 'sub-report')]),
      el('r.1', 'itemband', [el('d', 'text-field')]),
      el('r.2', 'report-footer', [el('ro', 'legacy-chart', [], { readOnly: 'charts (RD-8)' })]),
    ]),
  };
}
const order = (d: DesignerDocument, band: string) => pathTo(d.report, band).at(-1)!.children!.map((c) => c.id).join(' ');
const drop = (ids: string[], target: string, where: 'before' | 'after' | 'inside') => {
  const d = doc();
  const r = treeDrop(d.report, ids, target, where);
  return 'error' in r ? r.error : apply(d, { kind: 'batch', ops: r.ops }).doc;
};

describe('reordering in the tree (the drawing order)', () => {
  it.each([
    [['c'], 'a', 'before', 'c a b n s'],
    [['a'], 'c', 'after', 'b c a n s'],
    [['a', 'b'], 'c', 'after', 'c a b n s'],
    [['b', 'a'], 's', 'after', 'c n s a b'], // the moving elements keep their order
    [['c'], 'r.0', 'inside', 'a b n s c'], // into the band: last, drawn on top
    [['s'], 'a', 'before', 's a b c n'], // a sub-report may move within its band
  ] as const)('%j %s %s', (ids, target, where, want) => {
    const after = drop([...ids], target, where);
    expect(typeof after === 'string' ? after : order(after, 'r.0')).toBe(want);
  });

  it('is one undo step', () => {
    const d = doc();
    const r = treeDrop(d.report, ['a'], 'n', 'after') as { ops: never[] };
    const h = new History(d);
    h.do({ kind: 'batch', ops: r.ops });
    h.undo();
    expect(order(h.doc, 'r.0')).toBe('a b c n s');
    expect(h.dirty).toBe(false);
  });
});

describe('moving to another band in the tree', () => {
  it('into another band, before an element there, or into a band inside a band', () => {
    const into = drop(['a'], 'r.1', 'inside') as DesignerDocument;
    expect([order(into, 'r.0'), order(into, 'r.1')]).toEqual(['b c n s', 'd a']);
    expect(order(drop(['b'], 'd', 'before') as DesignerDocument, 'r.1')).toBe('b d');
    expect(order(drop(['d'], 'n', 'inside') as DesignerDocument, 'n')).toBe('n.0 d');
  });

  it("refuses what Report Designer's structure doesn't allow", () => {
    expect(drop(['r.1'], 'r.0', 'inside')).toMatch(/fixed structure/);
    expect(drop(['n'], 'n.0', 'before')).toMatch(/inside itself/);
    expect(drop(['a'], 'b', 'inside')).toMatch(/can't hold elements/);
    expect(drop(['s'], 'r.1', 'inside')).toMatch(/sub-report/);
    // next to a read-only element is fine (its band is editable); into a read-only part isn't
    expect(order(drop(['a'], 'ro', 'before') as DesignerDocument, 'r.2')).toBe('a ro');
    expect(drop(['a'], 'ro', 'inside')).toMatch(/can't hold elements/);
    expect(drop(['a'], 'r.0', 'before')).toMatch(/only go into bands/);
  });
});

describe('where a drop lands on a row', () => {
  it('bands take drops in their middle; elements before or after', () => {
    expect([whereOnRow(el('x', 'band'), 0.1), whereOnRow(el('x', 'band'), 0.5), whereOnRow(el('x', 'band'), 0.9)]).toEqual(['before', 'inside', 'after']);
    expect([whereOnRow(el('x', 'label'), 0.4), whereOnRow(el('x', 'label'), 0.6)]).toEqual(['before', 'after']);
  });
});

describe('hiding in the designer', () => {
  it("sets Report Designer's attribute, undoably", () => {
    const d = doc();
    const h = new History(d);
    const band = d.report.children![1];
    h.do(hideOp(band, true));
    const hidden = h.doc.report.children![1];
    expect(hidden.attributes[DESIGNER_NS][HIDE]).toBe('true');
    expect(isHiddenInDesigner(hidden)).toBe(true);
    h.do(hideOp(hidden, false));
    expect(isHiddenInDesigner(h.doc.report.children![1])).toBe(false);
    expect(h.doc.report.children![1].attributes[DESIGNER_NS]).toBeUndefined();
  });
});

describe('every element is reachable', () => {
  it('the way to any element, through bands, groups and sub-reports', () => {
    const d = doc();
    d.report.children![0].children![4].children = [el('s.0', 'report-header', [el('deep', 'label')])];
    expect(pathTo(d.report, 'deep').map((e) => e.id)).toEqual(['r', 'r.0', 's', 's.0', 'deep']);
  });
});
