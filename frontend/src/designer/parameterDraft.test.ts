/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DataSource, DesignerDocument } from './designerApi';
import type { ProposedParameter } from './assistantApi';
import { CORE, LIST, PLAIN } from './parameters';
import { applyOp, draftFor, mainSql, toParameter } from './parameterDraft';

const SQL = 'SELECT ORDER_DATE, REGION, SALES FROM ORDERS;';
const source = (over: Partial<DataSource> = {}): DataSource => ({
  id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'SQL', queries: ['Main'], editable: true,
  sql: { connection: { kind: 'jndi', name: 'SampleData' } as never, texts: { Main: SQL }, scripts: {}, globalScript: null }, ...over,
});
const doc = (s: DataSource = source(), query = 'Main') =>
  ({ path: '/home/suzy/a.prpt', parameters: [], report: { id: 'r', type: 'master-report', query, dataSources: [s] } } as unknown as DesignerDocument);

const p = (over: Partial<ProposedParameter>): ProposedParameter => ({
  name: 'P', label: 'P', type: 'text', multi: false, mandatory: false, values: null, default: null, defaultFormula: null, filter: null, ...over,
});
const start = p({ name: 'StartDate', label: 'From', type: 'date', mandatory: true, defaultFormula: '=DATE(YEAR(TODAY());1;1)', filter: { column: 'ORDER_DATE', op: '>=' } });
const end = p({ name: 'EndDate', label: 'To', type: 'date', mandatory: true, defaultFormula: '=TODAY()', filter: { column: 'ORDER_DATE', op: '<=' } });
const regions = p({ name: 'Regions', label: 'Regions', multi: true, mandatory: true, values: 'REGION', default: 'North, South', filter: { column: 'REGION', op: 'in' } });

describe('parameters from the assistant (CWBA-1009)', () => {
  it('wraps the report’s SQL with the filters and adds a query for each list of values', () => {
    const d = draftFor(doc(), [start, end, regions]);
    expect(d.notes).toEqual([]);
    const sql = d.dataSources![0].sql!.texts;
    expect(sql.Main).toBe('SELECT *\nFROM (\nSELECT ORDER_DATE, REGION, SALES FROM ORDERS\n) q\nWHERE q.ORDER_DATE >= ${StartDate}\n  AND q.ORDER_DATE <= ${EndDate}\n  AND q.REGION IN (${Regions})');
    expect(sql.RegionsValues).toBe('SELECT DISTINCT q.REGION\nFROM (\nSELECT ORDER_DATE, REGION, SALES FROM ORDERS\n) q\nORDER BY 1');
    expect(d.dataSources![0].queries).toEqual(['Main', 'RegionsValues']);
  });

  it('makes report parameters of the right kind, type, control and defaults', () => {
    const [s, , r] = draftFor(doc(), [start, end, regions]).parameters;
    expect(s).toMatchObject({ name: 'StartDate', class: PLAIN, valueType: 'java.util.Date', mandatory: true, defaultValue: null });
    expect(s.attributes![CORE]).toEqual({ label: 'From', 'parameter-render-type': 'datepicker', 'default-value-formula': '=DATE(YEAR(TODAY());1;1)', 'data-format': 'yyyy-MM-dd' });
    expect(r).toMatchObject({ class: LIST, valueType: '[Ljava.lang.String;', query: 'RegionsValues', keyColumn: 'REGION', textColumn: 'REGION', multiSelect: true, strict: true,
      defaultValue: { $array: ['North', 'South'] } });
    expect(r.attributes![CORE]['parameter-render-type']).toBe('list');
    expect(toParameter(p({ name: 'Top', type: 'number', default: '10' }), null)).toMatchObject({ valueType: 'java.math.BigDecimal', defaultValue: '10' });
  });

  it('adds the parameters without filters or lists when the report’s query isn’t SQL it can change', () => {
    for (const s of [source({ editable: false }), source({ sql: undefined }), source({ sql: { ...source().sql!, scripts: { Main: 'x' } } })]) {
      const d = draftFor(doc(s), [regions]);
      expect(d.dataSources).toBeNull();
      expect(d.notes).toEqual([{ kind: 'notSql' }, { kind: 'plainInstead', name: 'Regions', column: 'REGION' }]);
      expect(d.parameters[0].class).toBe(PLAIN);
    }
    expect(mainSql(doc(source(), 'Other'))).toBeNull();
  });

  it('leaves a column that needs quotes to the author', () => {
    const d = draftFor(doc(), [p({ name: 'Rep', filter: { column: 'Sales Rep', op: '=' }, values: 'Sales Rep' })]);
    expect(d.dataSources).toBeNull();
    expect(d.notes).toEqual([{ kind: 'plainInstead', name: 'Rep', column: 'Sales Rep' }, { kind: 'column', column: 'Sales Rep', name: 'Rep' }]);
  });

  it('writes no SQL from a name or operator the server would have refused', () => {
    for (const bad of [
      p({ name: 'x) OR 1=1 --', filter: { column: 'REGION', op: '=' } }),
      p({ name: 'Rep', filter: { column: 'REGION', op: '; DROP' as never } }),
      p({ name: 'Bad Name', values: 'REGION' }),
    ]) {
      const d = draftFor(doc(), [bad]);
      expect(d.dataSources).toBeNull();
      expect(d.notes).toEqual([{ kind: 'notWired', name: bad.name }]);
      expect(d.parameters[0].class).toBe(PLAIN);
    }
    // the good ones in the same proposal are still wired
    expect(draftFor(doc(), [p({ name: '1x', filter: { column: 'REGION', op: '=' } }), start]).dataSources![0].sql!.texts.Main).toContain('${StartDate}');
  });

  it('Apply wires only the assistant’s parameters still in the list, as one batch', () => {
    const d = doc();
    const listed = draftFor(d, [start, regions]).parameters.filter((x) => x.name === 'StartDate');
    const op = applyOp(d, listed, [start, regions]);
    expect(op.kind).toBe('batch');
    const [data, params] = (op as { ops: { kind: string; dataSources?: DataSource[] }[] }).ops;
    expect(data.kind).toBe('data');
    expect(data.dataSources![0].sql!.texts.Main).toContain('WHERE q.ORDER_DATE >= ${StartDate}');
    expect(data.dataSources![0].sql!.texts.Main).not.toContain('Regions');
    expect(data.dataSources![0].queries).toEqual(['Main']);
    expect(params.kind).toBe('parameters');
    expect(applyOp(d, [], [start])).toEqual({ kind: 'parameters', parameters: [] });
  });
});
