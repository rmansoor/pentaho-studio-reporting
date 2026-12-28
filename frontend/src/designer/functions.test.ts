/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerMetadata, ExpressionInfo } from './designerApi';
import { editorOf, functionsReason, listOf, lockedReason, newFunction, offered, propertyRows, textArray, withProperty } from './functions';
import { History } from './ops';

const prop = (name: string, extra: Partial<ExpressionInfo['properties'][number]> = {}) =>
  ({ name, label: name, type: 'java.lang.String', role: 'Value', mandatory: false, computed: false, hidden: false, expert: false, deprecated: false, ...extra });
const SUM: ExpressionInfo = {
  name: 'ItemSumFunction', label: 'Sum', class: 'x.ItemSumFunction', group: 'Summary', function: true, resultType: 'java.math.BigDecimal', hidden: false, deprecated: false, expert: false,
  properties: [prop('name'), prop('field', { role: 'Field', mandatory: true }), prop('group', { role: 'Group' }), prop('dependencyLevel', { type: 'int' }), prop('crosstabFilterGroup', { expert: true })],
};
const md: DesignerMetadata = {
  locale: 'en', elements: [],
  expressions: [
    SUM,
    { ...SUM, name: 'Formula', label: 'Open Formula', class: 'x.FormulaExpression', group: 'Common', function: false, properties: [prop('formula', { role: 'Formula' }), prop('failOnError', { type: 'java.lang.Boolean' })] },
    { ...SUM, name: 'Hidden', label: 'Hidden', class: 'x.Hidden', hidden: true },
    { ...SUM, name: 'Script', label: 'BSH', class: 'x.BSHExpression', restricted: true, restrictedReason: 'Runs scripts' },
    { ...SUM, name: 'Cols', label: 'Column sum', class: 'x.ColumnSum', properties: [prop('field', { type: '[Ljava.lang.String;', role: 'Field' })] },
  ],
};

describe('the function editor (RD-5.2)', () => {
  it('offers the visible types, grouped', () => {
    expect(offered(md).map((x) => x.label)).toEqual(['BSH', 'Column sum', 'Sum', 'Open Formula'].sort((a, b) => {
      const g = (l: string) => (l === 'Open Formula' ? 'Common' : 'Summary');
      return g(a).localeCompare(g(b)) || a.localeCompare(b);
    }));
  });

  it('edits each property by its role and type', () => {
    expect(propertyRows(SUM, false).map((p) => p.name)).toEqual(['field', 'group']);
    expect(propertyRows(SUM, true).map((p) => p.name)).toContain('crosstabFilterGroup');
    expect(editorOf(prop('field', { role: 'Field' }), undefined)).toBe('field');
    expect(editorOf(prop('group', { role: 'Group' }), 'G')).toBe('group');
    expect(editorOf(prop('formula', { role: 'Formula' }), undefined)).toBe('formula');
    expect(editorOf(prop('b', { type: 'java.lang.Boolean' }), 'true')).toBe('boolean');
    expect(editorOf(prop('field', { type: '[Ljava.lang.String;' }), textArray(['A']))).toBe('fields');
    expect(editorOf(prop('seriesName', { type: '[Ljava.lang.String;' }), undefined)).toBe('texts');
    expect(editorOf(prop('seriesColor', { type: '[Ljava.lang.String;', format: 'color' }), undefined)).toBe('colors');
    expect(editorOf(prop('titleFont', { format: 'font' }), 'SansSerif--8')).toBe('font');
    expect(editorOf(prop('rangeTimePeriod', { type: 'java.lang.Class' }), undefined)).toBe('period');
    expect(editorOf(prop('x'), { $opaque: 'y' })).toBe('readonly');
    // a list is the engine's text: what the server sends, and takes for new functions too
    const items = ['A', 'B, C', 'say "x"'];
    expect(textArray(items)).toBe('A,"B, C","say ""x""' + '"');
    expect(listOf(textArray(items))).toEqual(items);
    expect(listOf({ $array: ['A'], of: 'java.lang.String' })).toEqual(['A']);
    expect(listOf('red,,blue', true)).toEqual(['red', '', 'blue']);
    expect(listOf('')).toEqual([]);
  });

  it('names new functions uniquely and checks names and mandatory values', () => {
    const a = newFunction(SUM, []);
    expect(a.name).toBe('Sum1');
    expect(a.id?.startsWith('new:')).toBe(true);
    expect(newFunction(SUM, ['Sum1']).name).toBe('Sum2');
    expect(functionsReason([a], md)).toMatch(/needs field/);
    const ok = withProperty(a, 'field', 'AMOUNT');
    expect(functionsReason([ok], md)).toBeNull();
    expect(functionsReason([ok, { ...ok, id: 'f0' }], md)).toMatch(/Two functions are named Sum1/);
    expect(withProperty(ok, 'field', '').properties).toEqual({});
    expect(lockedReason({ class: 'x.BSHExpression', name: 's' }, md.expressions![3])).toMatch(/scripts/);
  });

  it('replaces the list as one undo step', () => {
    const doc: DesignerDocument = {
      version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
      report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], expressions: [{ id: 'f0', class: 'x.ItemSumFunction', name: 'Total', properties: { field: 'AMOUNT' } }] },
    };
    const h = new History(doc);
    h.do({ kind: 'functions', expressions: [] });
    expect(h.doc.report.expressions).toEqual([]);
    h.undo();
    expect(h.doc.report.expressions?.[0].name).toBe('Total');
  });
});
