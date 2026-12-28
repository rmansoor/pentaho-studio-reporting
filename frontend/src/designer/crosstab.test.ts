/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { COUNT, CROSSTAB, SUM, addDimension, addMeasure, addOther, columnsOf, crosstabBand, crosstabLabel, crosstabOp, crosstabQueries, crosstabReason, emptyCrosstab, kindOf, newCrosstab, sendable, swap, useOf } from './crosstab';
import type { CrosstabDefinition, DesignerDocument, DesignerElement, ReportField } from './designerApi';
import { History } from './ops';
import { SavedIds } from './savedIds';

const el = (id: string, type: string, children?: DesignerElement[], more: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...more });
const doc = (report: DesignerElement, more: Partial<DesignerDocument> = {}) => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, report, parameters: [], bundle: [], opaqueValues: 0, ...more }) as DesignerDocument;
const source = (...queries: string[]) => ({ id: 'd0', class: 'x', label: 'x', queries, editable: true });

const sales = (): CrosstabDefinition => addMeasure(addDimension(addDimension(emptyCrosstab(), 'rows', 'AREA', 'text'), 'columns', 'YEAR', 'number'), 'V', 'number', undefined);
const report = () => doc(el('r', 'master-report', [
  el('r.0', 'page-header', []), el('r.1', 'report-header', [el('r.1.0', 'label')]), el('r.2', 'report-footer', [], { subreports: [el('r.2.s0', 'sub-report', [el('r.2.s0.0', 'report-header', [])], { dataSources: [] })] }),
], { query: 'Main', dataSources: [source('Main', 'Other')] }));

describe('a crosstab definition', () => {
  it('a field is in one place, and takes its titles along', () => {
    let d = sales();
    d = { ...d, rows: [{ ...d.rows[0], title: 'Area', totals: false }] };
    d = addDimension(d, 'columns', 'AREA', 'text');
    expect(d.rows).toEqual([]);
    expect(d.columns.map((x) => [x.field, x.title, x.totals])).toEqual([['YEAR', 'YEAR', true], ['AREA', 'Area', false]]);
    d = addOther(d, 'YEAR');
    expect([useOf(d, 'YEAR'), useOf(d, 'AREA'), useOf(d, 'V')]).toEqual(['other', 'column', null]);
  });

  it('adds numbers up and counts the rest, once a field', () => {
    let d = addMeasure(sales(), 'AREA', 'text', { locale: 'en', elements: [], aggregations: [{ class: SUM, label: 'Sum' }, { class: COUNT, label: 'Count' }] });
    d = addMeasure(d, 'V', 'number', undefined);
    expect(d.measures.map((m) => [m.field, m.aggregation, m.format])).toEqual([['V', SUM, '#,##0.##'], ['AREA', COUNT, undefined]]);
    expect(addMeasure(emptyCrosstab(), 'V', 'number', { locale: 'en', elements: [], aggregations: [] }).measures[0].aggregation).toBeUndefined();
  });

  it('says what is missing', () => {
    expect(crosstabReason(emptyCrosstab(), null)).toMatch(/query/);
    expect(crosstabReason(emptyCrosstab(), 'q')).toMatch(/row/);
    expect(crosstabReason({ ...sales(), measures: [] }, 'q')).toMatch(/measure/);
    expect(crosstabReason(sales(), 'q')).toBeNull();
    expect(crosstabReason({ ...sales(), others: Array.from({ length: 9 }, (_x, i) => `F${i}`) }, 'q')).toMatch(/at most 8/);
  });

  it('uses the columns of the query, by what they hold', () => {
    expect(['java.lang.Integer', 'java.sql.Timestamp', 'java.lang.String', undefined].map(kindOf)).toEqual(['number', 'date', 'text', 'text']);
    expect(columnsOf([{ name: 'A', type: 'x', source: 'table' }, { name: 'B', type: 'x', source: 'expression' }, { name: 'C', type: 'x', source: 'parameter' }] as ReportField[]).map((f) => f.name)).toEqual(['A']);
    expect(swap(['a', 'b', 'c'], 2, -1)).toEqual(['a', 'c', 'b']);
    expect(swap(['a'], 0, -1)).toEqual(['a']);
  });
});

describe('a crosstab in the report', () => {
  it('goes into the bands that can hold one', () => {
    const r = report().report;
    expect(crosstabBand(r, 'r.1.0')?.id).toBe('r.1');
    expect(crosstabBand(r, 'r.0')).toBeNull();
    expect(crosstabBand(r, 'r')).toBeNull();
    expect(crosstabBand(r, 'r.2.s0.0')?.id).toBe('r.2.s0.0');
  });

  it('uses the queries of the nearest report that has some', () => {
    const d = report();
    expect(crosstabQueries(d)).toEqual(['Main', 'Other']);
    const sub = d.report.children![2].subreports![0];
    expect(crosstabQueries({ ...d, report: sub, focus: sub.id, whole: d })).toEqual(['Main', 'Other']);
    sub.dataSources = [source('Own')] as DesignerElement['dataSources'];
    expect(crosstabQueries({ ...d, report: sub, focus: sub.id, whole: d })).toEqual(['Own']);
  });

  it('is added below its band, changed and deleted, each undone', () => {
    const h = new History(report());
    const band = h.doc.report.children![1];
    const add = crosstabOp(null, band, 'Main', sales())!;
    h.do(add);
    const at = () => h.doc.report.children![1].subreports ?? [];
    expect(at()).toHaveLength(1);
    expect(crosstabLabel(at()[0])).toBe('Crosstab: AREA by YEAR');
    expect(crosstabOp(at()[0], null, 'Main', structuredClone(at()[0].crosstab!))).toBeNull();
    h.do(crosstabOp(at()[0], null, 'Other', addOther(sales(), 'PLACE'))!);
    expect([at()[0].query, at()[0].crosstab!.others]).toEqual(['Other', ['PLACE']]);
    h.do({ kind: 'delete', id: at()[0].id });
    expect(at()).toEqual([]);
    h.undo();
    expect(at()[0].crosstab!.others).toEqual(['PLACE']);
    h.undo();
    expect([at()[0].query, at()[0].crosstab!.others]).toEqual(['Main', []]);
    h.undo();
    expect(at()).toEqual([]);
    h.redo();
    expect(at()).toHaveLength(1);
  });

  it('can\'t be changed when the server says so', () => {
    const d = report();
    d.report.children![1].subreports = [el('r.1.s0', CROSSTAB, [], { query: 'Main', crosstab: sales(), readOnly: 'laid out by hand' })];
    const h = new History(d);
    expect(() => h.do({ kind: 'crosstab', id: 'r.1.s0', query: 'Main', definition: emptyCrosstab() })).toThrow(/laid out by hand/);
    h.do({ kind: 'delete', id: 'r.1.s0' });
    expect(h.doc.report.children![1].subreports).toBeUndefined();
  });

  it('takes the file\'s headers and cells after a save, and is sent as a definition when new', () => {
    const h = new History(report());
    h.do(crosstabOp(null, h.doc.report.children![1], 'Main', sales())!);
    const sent = h.doc;
    const x = sent.report.children![1].subreports![0];
    const saved = structuredClone(sent);
    saved.report.children![1].subreports = [{ ...x, id: 'r.1.s0', children: [el('r.1.s0.0', 'page-header', [])], dataSources: [] }];
    h.renumber(SavedIds.between(sent, saved)!);
    h.saved('2', 2);
    const now = h.doc.report.children![1].subreports![0];
    expect([now.id, now.children!.length]).toEqual(['r.1.s0', 1]);
    expect(sendable(h.doc).report).toEqual(h.doc.report);
    // deleted, saved, and brought back: a new one again
    h.do({ kind: 'delete', id: 'r.1.s0' });
    h.renumber(SavedIds.between(h.doc, structuredClone(h.doc))!);
    h.undo();
    const back = sendable(h.doc).report.children![1].subreports![0];
    expect(back.id).toMatch(/^new:/);
    expect(back).toEqual({ ...newCrosstab('Main', sales()), id: back.id });
  });
});
