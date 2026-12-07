import { describe, expect, it } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { apply } from './ops';
import { addQuery, deleteQuery, deleteSource, isStored, nameReason, renameQuery, setActive } from './dataSources';

const sql: DataSource = { id: 'd0', class: 'SQLReportDataFactory', label: 'JDBC', queries: ['Query 1', 'TerritoryList'], editable: true, readOnly: null };
const script: DataSource = { id: 'd1', class: 'ScriptableDataFactory', label: 'Scripting', queries: ['s'], editable: false, readOnly: 'Runs a script' };
const report = (): DesignerElement => ({ id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], query: 'Query 1', dataSources: [structuredClone(sql), structuredClone(script)] });
const doc = (r: DesignerElement): DesignerDocument => ({ version: 1, report: r, parameters: [], bundle: [], opaqueValues: 0, path: '/a.prpt', fileVersion: null, lastModified: 0 });
const run = (r: DesignerElement, o: ReturnType<typeof setActive>) => apply(doc(r), o);

describe('data sources panel', () => {
  it('switches the active query, undoably', () => {
    const r = report();
    const { doc: d, inverse } = run(r, setActive(r, 'TerritoryList'));
    expect(d.report.query).toBe('TerritoryList');
    expect(apply(d, inverse).doc.report.query).toBe('Query 1');
  });

  it('renames a query so its stored text follows, and keeps it active', () => {
    const r = report();
    const d1 = run(r, renameQuery(r, 'd0', 'Query 1', 'Sales')).doc;
    expect(d1.report.query).toBe('Sales');
    expect(d1.report.dataSources![0]).toMatchObject({ queries: ['Sales', 'TerritoryList'], renamed: { Sales: 'Query 1' } });
    // renamed again: still points at the stored name; back to the stored name: no rename
    const d2 = apply(d1, renameQuery(d1.report, 'd0', 'Sales', 'Totals')).doc;
    expect(d2.report.dataSources![0].renamed).toEqual({ Totals: 'Query 1' });
    const d3 = apply(d2, renameQuery(d2.report, 'd0', 'Totals', 'Query 1')).doc;
    expect(d3.report.dataSources![0].renamed).toBeUndefined();
    expect(isStored(d1.report.dataSources![0], 'Sales', r.dataSources)).toBe(false);
    expect(isStored(d3.report.dataSources![0], 'Query 1', r.dataSources)).toBe(true);
    // once saved, the file has the new name and not the old one
    const savedSources = [{ ...r.dataSources![0], queries: ['Sales', 'TerritoryList'] }];
    expect(isStored(d1.report.dataSources![0], 'Sales', savedSources)).toBe(true);
  });

  it('adds empty queries with new names and deletes them', () => {
    const r = report();
    const { op, name } = addQuery(r, 'd0');
    expect(name).toBe('Query 3');
    const d = run(r, op).doc;
    expect(d.report.dataSources![0].queries).toEqual(['Query 1', 'TerritoryList', 'Query 3']);
    const d2 = apply(d, deleteQuery(d.report, 'd0', 'Query 1')).doc;
    expect(d2.report.query).toBe('TerritoryList');
    expect(d2.report.dataSources![0].queries).toEqual(['TerritoryList', 'Query 3']);
  });

  it('deletes a data source it runs, never others', () => {
    const r = report();
    const d = run(r, deleteSource(r, 'd0')).doc;
    expect(d.report.dataSources!.map((s) => s.id)).toEqual(['d1']);
    expect(d.report.query).toBe('s');
    expect(() => deleteSource(r, 'd1')).toThrow('Runs a script');
    expect(() => renameQuery(r, 'd1', 's', 't')).toThrow();
    expect(() => addQuery(r, 'd1')).toThrow();
  });

  it('checks names as the server does', () => {
    expect(nameReason('', [])).not.toBeNull();
    expect(nameReason(' ', [])).not.toBeNull();
    expect(nameReason('a\nb', [])).not.toBeNull();
    expect(nameReason('x'.repeat(201), [])).not.toBeNull();
    expect(nameReason('Query 1', ['Query 1'])).not.toBeNull();
    expect(nameReason('Sales by region', ['Query 1'])).toBeNull();
    const r = report();
    expect(() => renameQuery(r, 'd0', 'Query 1', 'TerritoryList')).toThrow('already');
  });
});
