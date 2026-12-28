/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { CORE } from './canvasStyle';
import { History } from './ops';
import { numericField, quickOps, scopes } from './quickFunctions';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra });
const amount = el('amt', 'number-field', undefined, {
  attributes: { [CORE]: { field: 'AMOUNT', 'format-string': '#,##0.00' } },
  styles: { x: '300.0', y: '0.0', 'min-width': '80.0', 'min-height': '14.0', 'font-size': '9' },
});

function doc(groupName = 'Customer'): DesignerDocument {
  const details = el('gdb', 'group-data-body', [el('dh', 'details-header', []), el('ib', 'itemband', [amount]), el('df', 'details-footer', []), el('nd', 'no-data-band', [])]);
  const g = el('g', 'relational-group', [el('gh', 'group-header', []), details, el('gf', 'group-footer', [el('lbl', 'label', undefined, { styles: { x: '0.0', y: '0.0', 'min-width': '100.0', 'min-height': '14.0' } })])], { name: groupName, fields: ['CUSTOMER'] });
  return {
    version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
    report: el('r', 'master-report', [el('ph', 'page-header', []), el('rh', 'report-header', []), g, el('rf', 'report-footer', []), el('pf', 'page-footer', []), el('wm', 'watermark', [])],
      { expressions: [{ id: 'f0', class: 'x', name: 'AMOUNT_Sum_Customer' }] }),
  };
}

describe('quick functions (RD-5.3)', () => {
  it('offers each group and the whole report for a number field', () => {
    expect(numericField(amount)).toBe('AMOUNT');
    expect(numericField(el('t', 'text-field'))).toBeNull();
    expect(scopes(doc()).map((s) => s.label)).toEqual(['Customer (CUSTOMER)', 'The whole report']);
  });

  it("a group sum: Report Designer's ItemSumFunction for the group, and a field in its footer under the column", () => {
    const r = quickOps(doc(), 'amt', 'sum', 'g');
    if ('error' in r) throw new Error(r.error);
    expect(r.name).toBe('AMOUNT_Sum_Customer2'); // the name was taken
    const h = new History(doc());
    h.do({ kind: 'batch', ops: r.ops });
    const fn = h.doc.report.expressions!.at(-1)!;
    expect(fn).toMatchObject({ class: 'org.pentaho.reporting.engine.classic.core.function.ItemSumFunction', properties: { field: 'AMOUNT', group: 'Customer' } });
    const footer = h.doc.report.children![2].children![2];
    const added = footer.children!.at(-1)!;
    expect(added.type).toBe('number-field');
    expect(added.attributes[CORE]).toMatchObject({ field: 'AMOUNT_Sum_Customer2', 'format-string': '#,##0.00' });
    expect(added.styles).toMatchObject({ x: '300.0', y: '0.0', 'min-width': '80.0', 'font-size': '9' }); // the label at x 0 doesn't overlap
    h.undo();
    expect(h.doc.report.expressions).toHaveLength(1);
  });

  it('a count for the report goes in the report footer; a running total and a percentage under the field', () => {
    const count = quickOps(doc(), 'amt', 'count', 'report');
    if ('error' in count) throw new Error(count.error);
    const fn = (count.ops[0] as { expression: { properties: Record<string, unknown> } }).expression;
    expect(fn.properties).toEqual({});
    expect((count.ops[1] as { parent: string }).parent).toBe('rf');
    const pct = quickOps(doc(), 'amt', 'percent', 'g');
    if ('error' in pct) throw new Error(pct.error);
    const placed = (pct.ops[1] as { parent: string; element: DesignerElement });
    expect(placed.parent).toBe('ib');
    expect(placed.element.styles.y).toBe('14.0');
    expect(placed.element.attributes[CORE]['format-string']).toBe('0.0%');
    // the engine returns a fraction only with scaleToHundred off; 0.0% then shows 25.0%, not 2500.0%
    expect((pct.ops[0] as { expression: { properties: Record<string, unknown> } }).expression.properties).toMatchObject({ field: 'AMOUNT', group: 'Customer', scaleToHundred: 'false' });
    const run = quickOps(doc(), 'amt', 'running', 'g');
    if ('error' in run) throw new Error(run.error);
    expect((run.ops[0] as { expression: { class: string } }).expression.class).toMatch(/ItemSumFunction$/);
  });

  it('needs a named group and a number field', () => {
    expect(quickOps(doc(''), 'amt', 'sum', 'g')).toEqual({ error: expect.stringMatching(/Name the group/) });
    expect(quickOps(doc(), 'lbl', 'sum', 'g')).toEqual({ error: 'Choose a number field' });
  });
});
