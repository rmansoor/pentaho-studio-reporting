/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { apply } from './ops';
import { SCRIPT_CLASS, newScriptSource, scriptReason, CDA_CLASS, EXTERNAL_CLASS, OLAP4J_CLASS, SEQUENCE_CLASS, cdaIdReason, cdaPathReason, newCdaSource, newExternalSource, newOlap4jSource, newSequenceSource, sequenceReason, MDX_CLASS, PMD_CLASS, PDI_CLASS, newPdiSource, pdiPathReason, TABLE_CLASS, XML_CLASS, newXmlSource, xmlPathReason, newTableSource, tableReason, isStarterTable, valueReason, addQuery, approvedCatalog, mdxParameter, newMdxSource, withMode, connectionReason, emptyMqlQuery, filterText, mqlReason, newMqlSource, deleteQuery, deleteSource, isStored, nameReason, newSqlSource, renameQuery, schemeOf, setActive, sqlEditOp } from './dataSources';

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

describe('SQL editor model', () => {
  const sqlSource = (): DataSource => ({ ...structuredClone(sql), sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { 'Query 1': 'SELECT 1', TerritoryList: 'SELECT 2' }, scripts: { TerritoryList: 'groovy' }, globalScript: null } });
  const withSql = (): DesignerElement => ({ ...report(), dataSources: [sqlSource(), structuredClone(script)] });

  it('moves a renamed query’s text and script with it, and drops them on delete', () => {
    const r = withSql();
    const d = run(r, renameQuery(r, 'd0', 'TerritoryList', 'Regions')).doc;
    expect(d.report.dataSources![0].sql).toMatchObject({ texts: { 'Query 1': 'SELECT 1', Regions: 'SELECT 2' }, scripts: { Regions: 'groovy' } });
    const d2 = apply(d, deleteQuery(d.report, 'd0', 'Regions')).doc;
    expect(d2.report.dataSources![0].sql!.texts).toEqual({ 'Query 1': 'SELECT 1' });
    expect(d2.report.dataSources![0].sql!.scripts).toEqual({});
    const { op } = addQuery(r, 'd0');
    expect(run(r, op).doc.report.dataSources![0].sql!.texts['Query 3']).toBe('');
  });

  it('applies the editor as one undoable change, with the row limit and timeout', () => {
    const r = withSql();
    const s = structuredClone(r.dataSources![0]);
    s.sql!.texts['Query 1'] = 'SELECT CUSTOMERNAME FROM CUSTOMER_W_TER WHERE TERRITORY = ${REGION}';
    const { doc: d, inverse } = run(r, sqlEditOp(r, s, { queryLimit: 500, queryTimeout: 30 }));
    expect(d.report.dataSources![0].sql!.texts['Query 1']).toContain('${REGION}');
    expect([d.report.queryLimit, d.report.queryTimeout]).toEqual([500, 30]);
    const back = apply(d, inverse).doc;
    expect(back.report.dataSources![0].sql!.texts['Query 1']).toBe('SELECT 1');
    expect(back.report.queryLimit).toBeUndefined();
  });

  it('adds a new SQL source after the report’s own', () => {
    const r = withSql();
    const s = newSqlSource({ kind: 'jndi', name: 'SampleData' }, ['Query 1', 'TerritoryList', 's']);
    expect(s.id.startsWith('new:')).toBe(true);
    expect(s.queries).toEqual(['Query 2']);
    const d = run(r, sqlEditOp(r, s, {})).doc;
    expect(d.report.dataSources!.map((x) => x.id)).toEqual(['d0', 'd1', s.id]);
  });

  it('checks connections as the editor can', () => {
    expect(connectionReason({ kind: 'jndi', name: '' })).not.toBeNull();
    expect(connectionReason({ kind: 'jndi', name: 'SampleData' })).toBeNull();
    expect(connectionReason({ kind: 'jdbc', url: 'postgresql://x' })).not.toBeNull();
    expect(connectionReason({ kind: 'jdbc', url: 'jdbc:postgresql://db/x', driver: 'org.h2.Driver' })).not.toBeNull();
    expect(connectionReason({ kind: 'jdbc', url: 'jdbc:postgresql://db/x?password=********' })).not.toBeNull();
    expect(connectionReason({ kind: 'jdbc', url: 'jdbc:postgresql://db/x?password=********', urlHidden: true })).toBeNull();
    expect(connectionReason({ kind: 'jdbc', url: 'jdbc:postgresql://db/x', driver: 'org.postgresql.Driver' })).toBeNull();
    expect(schemeOf('jdbc:sqlserver://db;x=1')).toBe('sqlserver');
  });
});

describe('Metadata editor model', () => {
  const q1 = { domain: 'steel-wheels', model: 'BV_ORDERS', distinct: true, columns: [{ column: 'BC_ORDERS_STATUS', category: 'CAT_ORDERS', aggregation: 'NONE' }], filters: [{ column: 'BC_ORDERS_STATUS', op: 'EQUAL', values: ['Shipped'], param: 'oStatus' }], sorts: [] };
  const pmd = (): DataSource => ({ id: 'd0', class: PMD_CLASS, label: 'Metadata', queries: ['Query 1', 'StatusList'], editable: true, readOnly: null,
    mql: { domain: 'steel-wheels', texts: { 'Query 1': '<mql/>', StatusList: '<mql/>' }, builder: { 'Query 1': q1, StatusList: null }, scripts: {}, globalScript: null } });
  const rep = (): DesignerElement => ({ ...report(), query: 'Query 1', dataSources: [pmd()] });

  it('moves a renamed query’s MQL and builder form with it', () => {
    const r = rep();
    const d = run(r, renameQuery(r, 'd0', 'Query 1', 'Orders')).doc;
    expect(d.report.dataSources![0].mql!.builder.Orders).toEqual(q1);
    expect(d.report.dataSources![0].mql!.texts.Orders).toBe('<mql/>');
    expect('Query 1' in d.report.dataSources![0].mql!.builder).toBe(false);
    const d2 = apply(d, deleteQuery(d.report, 'd0', 'Orders')).doc;
    expect(Object.keys(d2.report.dataSources![0].mql!.builder)).toEqual(['StatusList']);
  });

  it('adds a new Metadata source with an empty builder query', () => {
    const s = newMqlSource('steel-wheels', 'BV_ORDERS', ['Query 1']);
    expect(s.class).toBe(PMD_CLASS);
    expect(s.queries).toEqual(['Query 2']);
    expect(s.mql!.builder['Query 2']).toEqual(emptyMqlQuery('steel-wheels', 'BV_ORDERS'));
  });

  it('checks builder queries and raw MQL as the editor can', () => {
    expect(mqlReason(q1, '')).toBeNull();
    expect(mqlReason({ ...q1, columns: [] }, '')).toContain('column');
    expect(mqlReason({ ...q1, model: '' }, '')).toContain('model');
    expect(mqlReason({ ...q1, filters: [{ column: 'X', op: 'EQUAL', values: [] }] }, '')).toContain('value');
    expect(mqlReason({ ...q1, filters: [{ column: 'X', op: 'EQUAL', values: ['a'], param: 'bad name' }] }, '')).toContain('parameter');
    // CWBA-426: a filter that can't read its parameter isn't saved with the parameter left out
    expect(mqlReason({ ...q1, filters: [{ column: 'X', op: 'GTE', values: [], param: 'From' }] }, '')).toBeNull();
    expect(mqlReason({ ...q1, filters: [{ column: 'X', op: 'BETWEEN', values: ['2026-10-01', '2026-10-31'], param: 'From' }] }, '')).toContain('two filters');
    expect(mqlReason({ ...q1, filters: [{ column: 'X', op: 'CONTAINS', values: ['a'], param: 'From' }] }, '')).toContain("can't read a parameter");
    // several filters may read one parameter, with one default
    const two = (...v: string[][]) => mqlReason({ ...q1, filters: v.map((values) => ({ column: 'X', op: 'EQUAL', values, param: 'P' })) }, '');
    expect(two(['EMEA'], ['EMEA'], [])).toBeNull();
    expect(two(['EMEA'], ['APAC'])).toContain('different default values');
    expect(mqlReason(null, '<mql><domain_id>x</domain_id></mql>')).toBeNull();
    expect(mqlReason(null, '<?xml version="1.0"?>\n<mql/>')).toBeNull();
    expect(mqlReason(null, 'SELECT 1')).toContain('<mql>');
    expect(filterText(q1.filters[0], (c) => c.toLowerCase())).toBe('bc_orders_status = ${oStatus} (default Shipped)');
  });
});

describe('MDX editor model', () => {
  const mdxSrc = (): DataSource => ({ id: 'd0', class: MDX_CLASS.banded, label: 'OLAP', queries: ['TopNMDX'], editable: true, readOnly: null,
    mdx: { family: 'mondrian', mode: 'banded', catalog: 'steelwheels', cubeFile: '../steelwheels.mondrian.xml', jndi: 'SampleData', connection: 'jndi', texts: { TopNMDX: 'with set x select 1' }, scripts: {}, globalScript: null } });

  it('switches the mode by the Mondrian class, keeping the rest', () => {
    const s = withMode(mdxSrc(), 'denormalized');
    expect(s.class).toBe(MDX_CLASS.denormalized);
    expect(s.mdx).toMatchObject({ mode: 'denormalized', catalog: 'steelwheels', texts: { TopNMDX: 'with set x select 1' } });
    expect(() => withMode({ ...mdxSrc(), mdx: { ...mdxSrc().mdx!, family: 'olap4j' } }, 'banded')).toThrow();
  });

  it('matches a design-time file name to an approved catalog', () => {
    expect(approvedCatalog('steelwheels', ['SteelWheels', 'SampleData'])).toBe('SteelWheels');
    expect(approvedCatalog('Finance', ['SteelWheels'])).toBeNull();
    expect(approvedCatalog(null, ['SteelWheels'])).toBeNull();
  });

  it('writes Parameter() as the MDX guard accepts, and renames move the MDX', () => {
    expect(mdxParameter('TopCount', 'java.lang.Number')).toBe('Parameter("TopCount", NUMERIC, 0)');
    expect(mdxParameter('sLine', 'java.lang.String')).toBe('Parameter("sLine", STRING, "")');
    const r: DesignerElement = { ...report(), query: 'TopNMDX', dataSources: [mdxSrc()] };
    const d = run(r, renameQuery(r, 'd0', 'TopNMDX', 'Top')).doc;
    expect(d.report.dataSources![0].mdx!.texts).toEqual({ Top: 'with set x select 1' });
    const n = newMdxSource('SteelWheels', ['Query 1']);
    expect([n.class, n.queries, n.mdx!.catalog]).toEqual([MDX_CLASS.banded, ['Query 2'], 'SteelWheels']);
  });
});

describe('table editor model', () => {
  const pie = { columns: [{ name: 'Product', type: 'java.lang.String' }, { name: 'Sales', type: 'java.lang.Number' }], rows: [['Stuffed Toys', '284713'], ['Electric Cars', '123312']] };

  it('checks values against their column types', () => {
    expect(valueReason('java.lang.Integer', '12')).toBeNull();
    expect(valueReason('java.lang.Integer', '12.5')).not.toBeNull();
    expect(valueReason('java.lang.Number', '1.5e3')).toBeNull();
    expect(valueReason('java.lang.Number', 'lots')).not.toBeNull();
    expect(valueReason('java.lang.Boolean', 'TRUE')).toBeNull();
    expect(valueReason('java.util.Date', '2026-01-15')).toBeNull();
    expect(valueReason('java.util.Date', '2026-02-30')).not.toBeNull();
    expect(valueReason('java.util.Date', '15/01/2026')).not.toBeNull();
    expect(valueReason('java.lang.Integer', null)).toBeNull();
    expect(valueReason('java.lang.String', 'x'.repeat(4001))).not.toBeNull();
  });

  it('checks a table as the server does, saying where', () => {
    expect(tableReason(pie)).toBeNull();
    expect(tableReason({ ...pie, rows: [...pie.rows, ['Wood Toys', 'n/a']] })).toBe('Row 3, Sales: A number');
    expect(tableReason({ ...pie, columns: [pie.columns[0], { name: 'Product', type: 'java.lang.Number' }] })).toContain('own name');
    expect(tableReason({ ...pie, columns: [pie.columns[0], { name: 'X', type: 'java.lang.Runtime' }] })).toContain('type');
    expect(tableReason({ columns: pie.columns, rows: Array.from({ length: 10_001 }, () => ['a', '1']) })).toContain('at most');
  });

  it('adds, renames and deletes tables with the panel', () => {
    const s = newTableSource(['Query 1']);
    expect(s.class).toBe(TABLE_CLASS);
    const r: DesignerElement = { ...report(), query: 'Query 2', dataSources: [s] };
    const { op } = addQuery(r, s.id);
    const d = run(r, op).doc;
    expect(Object.keys(d.report.dataSources![0].table!.tables)).toEqual(['Query 2', 'Query 3']);
    const d2 = apply(d, renameQuery(d.report, s.id, 'Query 3', 'Regions')).doc;
    expect(Object.keys(d2.report.dataSources![0].table!.tables)).toEqual(['Query 2', 'Regions']);
    const d3 = apply(d2, deleteQuery(d2.report, s.id, 'Regions')).doc;
    expect(Object.keys(d3.report.dataSources![0].table!.tables)).toEqual(['Query 2']);
  });
});

describe('a blank canvas on a model (CWBA-596)', () => {
  const starter = (): DataSource => ({ id: 'd0', class: TABLE_CLASS, label: 'Table', queries: ['default'], editable: true, readOnly: null, table: { tables: { default: { columns: [], rows: [] } } } });
  it('knows the empty Table "default" a new report starts with, and nothing else', () => {
    expect(isStarterTable(starter())).toBe(true);
    expect(isStarterTable({ ...starter(), table: undefined })).toBe(true);
    const filled = starter(); filled.table!.tables.default = { columns: [{ name: 'A', type: 'java.lang.String' }], rows: [['x']] };
    expect(isStarterTable(filled)).toBe(false);
    expect(isStarterTable({ ...starter(), queries: ['Query 1'] })).toBe(false);
    expect(isStarterTable({ ...starter(), class: PMD_CLASS })).toBe(false);
  });
  it('makes the first Metadata query the report\'s query when the report has none', () => {
    const r: DesignerElement = { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [],
      dataSources: [{ id: 'd1', class: PMD_CLASS, label: 'Metadata', queries: [], editable: true, readOnly: null, mql: { domain: 'claims.xmi', texts: {}, builder: {}, scripts: {}, globalScript: null } }] };
    const s = structuredClone(r.dataSources![0]);
    s.queries = ['Query 1'];
    s.mql = { ...s.mql!, texts: { 'Query 1': '' }, builder: { 'Query 1': { ...emptyMqlQuery('claims.xmi', 'BV_CLAIMS'), columns: [{ column: 'PAID', category: 'cat', aggregation: 'SUM' }] } } };
    const d = run(r, sqlEditOp(r, s, {})).doc;
    expect(d.report.query).toBe('Query 1');
  });
});

describe('XML data sources (RD-13.2)', () => {
  it('keeps report and repository files, and refuses addresses, server files and ..', () => {
    for (const ok of ['customer.xml', 'data/customer.xml', '/public/data/customer.xml']) expect(xmlPathReason(ok)).toBeNull();
    for (const bad of ['', 'http://example.com/c.xml', 'file:/etc/c.xml', '../c.xml', '/public/../c.xml', 'C:\\c.xml', '//host/c.xml', '/public/c.txt', '/public//c.xml'])
      expect(xmlPathReason(bad), bad).not.toBeNull();
  });

  it('adds a new XML source with one query', () => {
    const r = report();
    const s = newXmlSource('/public/c.xml', ['Query 1']);
    expect(s.class).toBe(XML_CLASS);
    expect(s.queries).toEqual(['Query 2']);
    const d = run(r, sqlEditOp(r, s, {})).doc;
    expect(d.report.dataSources?.at(-1)?.xml).toEqual({ file: '/public/c.xml', queries: { 'Query 2': { xpath: '/*/*', legacy: false } } });
  });
});

describe('PDI data sources (RD-13.1)', () => {
  it('keeps repository .ktr files only', () => {
    expect(pdiPathReason('/public/datasets/transformations/sales.ktr')).toBeNull();
    for (const bad of ['', 'sales.ktr', 'file:/tmp/a.ktr', 'http://x/a.ktr', '/public/../a.ktr', '//h/a.ktr', '/public/a.xml', '/public//a.ktr'])
      expect(pdiPathReason(bad), bad).not.toBeNull();
  });

  it('adds a new PDI source with one query', () => {
    const r = report();
    const s = newPdiSource('/public/datasets/transformations/sales.ktr', ['Query 1']);
    expect(s.class).toBe(PDI_CLASS);
    const d = run(r, sqlEditOp(r, s, {})).doc;
    expect(d.report.dataSources?.at(-1)?.pdi?.queries['Query 2']).toEqual({ kind: 'file', file: '/public/datasets/transformations/sales.ktr', step: '', arguments: [], parameters: [] });
  });
});

describe('sequence, CDA, external and olap4j data sources (RD-13.3)', () => {
  it('bounds number sequences and checks their values', () => {
    expect(sequenceReason({ kind: 'number', start: '1', step: '0.5', limit: 10, ascending: true })).toBeNull();
    expect(sequenceReason({ kind: 'number', start: '1', step: '1', limit: 10001 })).not.toBeNull();
    expect(sequenceReason({ kind: 'number', start: 'x', step: '1', limit: 5 })).not.toBeNull();
    expect(sequenceReason({ kind: 'array', column: '' })).not.toBeNull();
    expect(sequenceReason({ kind: 'other' })).not.toBeNull();
  });

  it('keeps repository .cda files and plain ids only', () => {
    expect(cdaPathReason('/public/sales/orders.cda')).toBeNull();
    for (const bad of ['', 'orders.cda', 'http://x/a.cda', '/public/../a.cda', '//h/a.cda', '/public/a.xml', 'C:\\a.cda'])
      expect(cdaPathReason(bad), bad).not.toBeNull();
    expect(cdaIdReason('regions-1')).toBeNull();
    expect(cdaIdReason('a b')).not.toBeNull();
  });

  it('adds each new source with its own part', () => {
    const r = report();
    const seq = newSequenceSource(['Query 1']);
    expect(seq.class).toBe(SEQUENCE_CLASS);
    expect(run(r, sqlEditOp(r, seq, {})).doc.report.dataSources?.at(-1)?.sequence?.queries['Query 2'].kind).toBe('number');
    const cda = newCdaSource('/public/o.cda', []);
    expect(cda.class).toBe(CDA_CLASS);
    expect(cda.cda?.queries['Query 1']).toEqual({ id: '', parameters: [] });
    const ext = newExternalSource();
    expect(ext.class).toBe(EXTERNAL_CLASS);
    expect(ext.queries).toEqual([]);
    const o = newOlap4jSource('SteelWheels', []);
    expect(o.class).toBe(OLAP4J_CLASS.banded);
    expect(o.mdx).toMatchObject({ family: 'olap4j', catalog: 'SteelWheels', serverMade: true });
    expect(withMode(o, 'denormalized').class).toBe(OLAP4J_CLASS.denormalized);
  });
});

describe('scriptable data sources (RD-13.4)', () => {
  it('adds one in JavaScript and checks the language', () => {
    const s = newScriptSource(['Query 1']);
    expect(s.class).toBe(SCRIPT_CLASS);
    expect(s.script?.queries['Query 2']).toBe('');
    expect(scriptReason(s.script!)).toBeNull();
    expect(scriptReason({ ...s.script!, language: 'beanshell' })).not.toBeNull();
    expect(scriptReason({ ...s.script!, language: 'groovy', init: 'x'.repeat(100001) })).not.toBeNull();
  });
});
