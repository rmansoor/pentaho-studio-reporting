/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { mdxParameter as commonMdxParameter } from '@studio/common/report/QueryPanel';
import type { CdaSource, PdiSource, SequenceQuery, XmlSource, DataSource, DesignerElement, MdxSource, MqlQuery, SqlConnection, SqlSource, StaticTable } from './designerApi';
import { newId } from './ops';
import type { Op } from './ops';
import { en, sourcesTexts as st } from '../i18n/sources';

/**
 * The data sources panel's model (RD-3.1, CWBA-245): the edits a report's data sources and active query take, as
 * one undoable operation each, checked as the server checks them (ReportData): query names 1 to 200 characters
 * without control characters, unique in their data source; only editable sources change; data sources aren't added
 * here (each type's editor adds its own).
 */

export const MAX_NAME = 200;
export const MAX_QUERIES = 200;

export function nameReason(name: string, others: string[]): string | null {
  // eslint-disable-next-line no-control-regex
  if (!name.trim() || name.length > MAX_NAME || /[\u0000-\u001f\u007f]/.test(name)) return st('reasons.queryName', { max: String(MAX_NAME) });
  if (others.includes(name)) return st('reasons.queryTaken', { name });
  return null;
}

const op = (report: DesignerElement, dataSources: DataSource[], query: string | null): Op => ({ kind: 'data', id: report.id, dataSources, query });
const sources = (report: DesignerElement) => structuredClone(report.dataSources ?? []);
const need = (list: DataSource[], id: string) => {
  const s = list.find((x) => x.id === id);
  if (!s) throw new Error(st('reasons.noSource', { id }));
  if (!s.editable) throw new Error(s.readOnly ?? st('reasons.keptAsIs'));
  return s;
};

/** Makes a query the one the report uses. */
export function setActive(report: DesignerElement, query: string): Op {
  return op(report, sources(report), query);
}

/** A new, empty query ("Query 2", …) for the query editors to fill. */
export function addQuery(report: DesignerElement, sourceId: string): { op: Op; name: string } {
  const list = sources(report);
  const s = need(list, sourceId);
  if (s.queries.length >= MAX_QUERIES) throw new Error(st('reasons.tooManyQueries', { max: String(MAX_QUERIES) }));
  const all = list.flatMap((x) => x.queries);
  let n = s.queries.length + 1;
  while (all.includes(`Query ${n}`)) n++;
  const name = `Query ${n}`;
  s.queries.push(name);
  if (s.sql) s.sql.texts[name] = '';
  if (s.mql) {
    s.mql.texts[name] = '';
    s.mql.builder[name] = null;
  }
  if (s.mdx) s.mdx.texts[name] = '';
  if (s.table) s.table.tables[name] = { columns: [{ name: 'Column 1', type: 'java.lang.String' }], rows: [] };
  return { op: op(report, list, report.query ?? (all.length === 0 ? name : null)), name };
}

/** Renames a query; its stored text follows it, and the report keeps using it if it did. */
export function renameQuery(report: DesignerElement, sourceId: string, from: string, to: string): Op {
  const list = sources(report);
  const s = need(list, sourceId);
  const why = nameReason(to, s.queries.filter((q) => q !== from));
  if (why) throw new Error(why);
  const i = s.queries.indexOf(from);
  if (i < 0) throw new Error(st('reasons.noQuery', { name: from }));
  s.queries[i] = to;
  const renamed = { ...(s.renamed ?? {}) };
  const origin = renamed[from] ?? from;
  delete renamed[from];
  if (origin !== to) renamed[to] = origin;
  if (Object.keys(renamed).length) s.renamed = renamed;
  else delete s.renamed;
  // RD-3.2: the query's text and script go with it
  if (s.sql) {
    for (const k of ['texts', 'scripts'] as const) {
      if (from in s.sql[k]) {
        s.sql[k][to] = s.sql[k][from];
        delete s.sql[k][from];
      }
    }
  }
  if (s.table && from in s.table.tables) {
    s.table.tables[to] = s.table.tables[from];
    delete s.table.tables[from];
  }
  if (s.mdx) {
    for (const k of ['texts', 'scripts'] as const) {
      if (from in s.mdx[k]) {
        s.mdx[k][to] = s.mdx[k][from];
        delete s.mdx[k][from];
      }
    }
  }
  if (s.mql) {
    for (const k of ['texts', 'scripts', 'builder'] as const) {
      const m = s.mql[k] as Record<string, unknown>;
      if (from in m) {
        m[to] = m[from];
        delete m[from];
      }
    }
  }
  return op(report, list, report.query === from ? to : report.query ?? null);
}

/** Deletes a query; if the report used it, it uses the first remaining one (or none). */
export function deleteQuery(report: DesignerElement, sourceId: string, name: string): Op {
  const list = sources(report);
  const s = need(list, sourceId);
  s.queries = s.queries.filter((q) => q !== name);
  if (s.sql) {
    delete s.sql.texts[name];
    delete s.sql.scripts[name];
  }
  if (s.table) delete s.table.tables[name];
  if (s.mdx) {
    delete s.mdx.texts[name];
    delete s.mdx.scripts[name];
  }
  if (s.mql) {
    delete s.mql.texts[name];
    delete s.mql.scripts[name];
    delete s.mql.builder[name];
  }
  if (s.renamed) {
    delete s.renamed[name];
    if (!Object.keys(s.renamed).length) delete s.renamed;
  }
  return op(report, list, report.query === name ? list.flatMap((x) => x.queries)[0] ?? null : report.query ?? null);
}

/** Deletes a data source the web designer runs (others are kept as they are). */
export function deleteSource(report: DesignerElement, sourceId: string): Op {
  const list = sources(report);
  const s = need(list, sourceId);
  const left = list.filter((x) => x !== s);
  const used = report.query && s.queries.includes(report.query);
  return op(report, left, used ? left.flatMap((x) => x.queries)[0] ?? null : report.query ?? null);
}

/** Whether a query is one the stored file has under that name (so its fields and preview can be read). */
export function isStored(source: DataSource, query: string, stored: DataSource[] | undefined): boolean {
  const s = stored?.find((x) => x.id === source.id);
  if (!s || !s.queries.includes(query)) return false;
  // renamed from a query the file still has: not saved yet (after a save, the file has the new name only)
  const origin = source.renamed?.[query];
  return !origin || !s.queries.includes(origin);
}

export const SQL_CLASS = 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory';
export const MAX_TEXT = 20_000;

/** Driver classes known for each JDBC scheme (the server's JdbcPolicy.DRIVERS). */
export const DRIVERS: Record<string, string[]> = {
  postgresql: ['org.postgresql.Driver'], mysql: ['com.mysql.cj.jdbc.Driver', 'com.mysql.jdbc.Driver'], mariadb: ['org.mariadb.jdbc.Driver'],
  sqlserver: ['com.microsoft.sqlserver.jdbc.SQLServerDriver'], oracle: ['oracle.jdbc.OracleDriver', 'oracle.jdbc.driver.OracleDriver'],
  db2: ['com.ibm.db2.jcc.DB2Driver'], hsqldb: ['org.hsqldb.jdbcDriver', 'org.hsqldb.jdbc.JDBCDriver'], h2: ['org.h2.Driver'],
  snowflake: ['net.snowflake.client.jdbc.SnowflakeDriver'], redshift: ['com.amazon.redshift.jdbc.Driver', 'com.amazon.redshift.jdbc42.Driver'], vertica: ['com.vertica.jdbc.Driver'],
};

/** The JDBC scheme of a URL (jdbc:postgresql://… → postgresql), or null. */
export function schemeOf(url: string | undefined): string | null {
  const m = /^jdbc:([a-zA-Z0-9]+):/.exec(url ?? '');
  return m ? m[1].toLowerCase() : null;
}

/** What the editor checks before applying (the server checks again, with the policy and the approved list). */
export function connectionReason(c: SqlConnection): string | null {
  if (c.kind === 'jndi') return c.name ? null : st('reasons.chooseConnection');
  if (c.kind === 'jdbc') {
    if (!c.url || !/^jdbc:/i.test(c.url)) return st('reasons.jdbcUrl');
    const sc = schemeOf(c.url);
    if (c.driver && sc && DRIVERS[sc] && !DRIVERS[sc].includes(c.driver)) return st('reasons.notDriver', { driver: c.driver, scheme: sc });
    if (c.url.includes('********') && c.urlHidden === undefined) return st('reasons.hiddenUrl');
    return null;
  }
  return st('reasons.otherConnection');
}

/**
 * The edit that applies the SQL editor: the source's connection and query texts (its scripts stay as they are), the
 * query names (added, renamed, deleted as in the panel), and the report's row limit and timeout; one undo step.
 */
export function sqlEditOp(report: DesignerElement, source: DataSource, limits: { queryLimit?: number; queryTimeout?: number }): Op {
  const list = sources(report);
  const i = list.findIndex((x) => x.id === source.id);
  if (i < 0) list.push(structuredClone(source));
  else list[i] = structuredClone(source);
  const query = report.query && list.some((x) => x.queries.includes(report.query!)) ? report.query : list.flatMap((x) => x.queries)[0] ?? null;
  return { kind: 'data', id: report.id, dataSources: list, query, ...limits };
}

/** A new SQL data source on a connection, with one empty query. */
export function newSqlSource(connection: SqlConnection, taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  const sql: SqlSource = { connection, texts: { [q]: '' }, scripts: {}, globalScript: null };
  return { id: newId(), class: SQL_CLASS, label: connection.kind === 'jndi' ? 'JDBC (JNDI)' : 'JDBC', queries: [q], editable: true, readOnly: null, sql };
}

export const PMD_CLASS = 'org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory';

/** An empty builder query on a model. */
export const emptyMqlQuery = (domain: string, model: string): MqlQuery => ({ domain, model, distinct: true, columns: [], filters: [], sorts: [] });

/** A new Metadata data source on a domain, with one query on a model (built on the server from the builder form). */
export function newMqlSource(domain: string, model: string, taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  return {
    id: newId(), class: PMD_CLASS, label: 'Metadata', queries: [q], editable: true, readOnly: null,
    mql: { domain, texts: { [q]: '' }, builder: { [q]: emptyMqlQuery(domain, model) }, scripts: {}, globalScript: null },
  };
}

/**
 * A blank canvas made on a model (New report, CWBA-383): a Metadata data source on the model's domain with no query
 * yet, since the server saves no Metadata query without columns. The model is kept on the report in a studio attribute,
 * and the source's first query starts on it.
 */
export const START_NS = 'http://studio.pentaho.org/namespaces/designer/1.0';
export const START_MODEL = 'metadata-model';

export function startMqlSource(domain: string): DataSource {
  return { id: newId(), class: PMD_CLASS, label: 'Metadata', queries: [], editable: true, readOnly: null, mql: { domain, texts: {}, builder: {}, scripts: {}, globalScript: null } };
}

/** The model the report was started on, if it is in this domain (kept as "domain/model"). */
export function startModel(report: DesignerElement, domain: string): string | null {
  const v = report.attributes[START_NS]?.[START_MODEL];
  if (typeof v !== 'string' || !v.startsWith(`${domain}/`)) return null;
  return v.slice(domain.length + 1) || null;
}

/** The conditions that can read a report parameter (MqlFormula.buildParam on the server). */
const PARAMETER_OPS = ['EQUAL', 'NOT_EQUAL', 'IN', 'NOT_IN', 'GT', 'GTE', 'LT', 'LTE'];

/** Why a builder query can't be applied (the server checks again and builds the MQL), or null. */
export function mqlReason(q: MqlQuery | null, text: string): string | null {
  if (q) {
    if (!q.model) return st('reasons.chooseModel');
    if (!q.columns.length) return st('reasons.addColumn');
    for (const f of q.filters) {
      if (f.param && !/^[A-Za-z_][A-Za-z0-9_-]{0,63}$/.test(f.param)) return st('reasons.parameterName', { name: f.param });
      if (f.param && !PARAMETER_OPS.includes(f.op)) {
        return f.op === 'BETWEEN' ? st('reasons.betweenParameter', { column: f.column })
          : st('reasons.filterParameter', { column: f.column });
      }
      const twin = f.param && f.values.length ? q.filters.find((o) => o !== f && o.param === f.param && o.values.length && o.values.join('\n') !== f.values.join('\n')) : undefined;
      if (twin) return st('reasons.twinParameter', { name: f.param });
      if (!['IS_NULL', 'NOT_NULL'].includes(f.op) && !f.values.length && !f.param) return st('reasons.needsValue', { column: f.column });
    }
    return null;
  }
  return text.trim() && !/^\s*(<\?xml[^>]*>\s*)?<mql[\s/>]/.test(text) ? st('reasons.mqlDocument') : null;
}

/** A readable line for a builder filter. */
export function filterText(f: MqlQuery['filters'][number], label: (col: string) => string): string {
  const ops: Record<string, string> = { EQUAL: '=', NOT_EQUAL: '\u2260', IN: st('filter.in'), NOT_IN: st('filter.notIn'), GT: '>', GTE: '\u2265', LT: '<', LTE: '\u2264', BETWEEN: st('filter.between'), CONTAINS: st('filter.contains'), BEGINSWITH: st('filter.beginsWith'), ENDSWITH: st('filter.endsWith'), IS_NULL: st('filter.isEmpty'), NOT_NULL: st('filter.isNotEmpty') };
  const what = f.aggregation && f.aggregation !== 'NONE' ? `${f.aggregation}(${label(f.column)})` : label(f.column);
  const val = f.param ? `\${${f.param}}${f.values.length ? ` ${st('filter.default', { values: f.values.join(', ') })}` : ''}` : f.values.join(', ');
  return `${what} ${ops[f.op] ?? f.op} ${['IS_NULL', 'NOT_NULL'].includes(f.op) ? '' : val}`.trim();
}

/** RD-3.4: the Mondrian data source class of each mode. */
export const MDX_CLASS: Record<MdxSource['mode'], string> = {
  banded: 'org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory',
  denormalized: 'org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DenormalizedMDXDataFactory',
  legacy: 'org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.LegacyBandedMDXDataFactory',
};

/** A source in another mode (another Mondrian kind, the same connection and queries). */
export function withMode(s: DataSource, mode: MdxSource['mode']): DataSource {
  if (s.mdx?.family === 'olap4j' && s.id.startsWith('new')) return { ...s, class: OLAP4J_CLASS[mode], mdx: { ...s.mdx, mode } };
  if (!s.mdx || s.mdx.family !== 'mondrian') throw new Error(st('reasons.mondrianOnly'));
  return { ...s, class: MDX_CLASS[mode], mdx: { ...s.mdx, mode } };
}

/** A new Mondrian data source on an approved catalog, with one empty query. */
export function newMdxSource(catalog: string, taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  return {
    id: newId(), class: MDX_CLASS.banded, label: 'OLAP (Mondrian)', queries: [q], editable: true, readOnly: null,
    mdx: { family: 'mondrian', mode: 'banded', catalog, connection: 'jndi', texts: { [q]: '' }, scripts: {}, globalScript: null },
  };
}

/** The catalog a name stands for among the approved ones (design-time file names are lower case), or null. */
export function approvedCatalog(name: string | null | undefined, approved: string[]): string | null {
  if (!name) return null;
  return approved.find((a) => a === name) ?? approved.find((a) => a.toLowerCase() === name.toLowerCase()) ?? null;
}

/** A Mondrian Parameter() for a report parameter, as the MDX guard accepts. */
export function mdxParameter(name: string, valueType: string | null): string {
  return commonMdxParameter(name, /Integer|Long|Double|Float|BigDecimal|Number|Short/.test(valueType ?? ''));
}

/** RD-3.5: the column types the table editor offers (the server's TableSources.TYPES), with labels. */
export const TABLE_TYPES: [string, string][] = [
  ['java.lang.String', 'Text'], ['java.lang.Integer', 'Whole number'], ['java.lang.Long', 'Long whole number'], ['java.lang.Short', 'Short whole number'],
  ['java.lang.Double', 'Decimal'], ['java.lang.Float', 'Float'], ['java.math.BigDecimal', 'Exact decimal'], ['java.lang.Number', 'Number'],
  ['java.lang.Boolean', 'True/false'], ['java.util.Date', 'Date'], ['java.sql.Date', 'Date (SQL)'], ['java.sql.Timestamp', 'Timestamp'], ['java.lang.Object', 'Any (text)'],
];
const TYPE_KEYS: Record<string, keyof typeof en.table.types> = {
  'java.lang.String': 'text', 'java.lang.Integer': 'integer', 'java.lang.Long': 'long', 'java.lang.Short': 'short', 'java.lang.Double': 'double',
  'java.lang.Float': 'float', 'java.math.BigDecimal': 'bigDecimal', 'java.lang.Number': 'number', 'java.lang.Boolean': 'boolean', 'java.util.Date': 'date',
  'java.sql.Date': 'sqlDate', 'java.sql.Timestamp': 'timestamp', 'java.lang.Object': 'object',
};
/** A column type's label in the user's language (TABLE_TYPES holds the English ones). */
export const typeLabel = (type: string): string => {
  const k = TYPE_KEYS[type];
  return k ? st(`table.types.${k}`) : type;
};
export const TABLE_LIMITS = { columns: 100, rows: 10_000, cell: 4_000, cells: 200_000 };
export const TABLE_CLASS = 'org.pentaho.reporting.engine.classic.core.TableDataFactory';

/** Why a value can't be one of a column type (the server converts again), or null. */
export function valueReason(type: string, v: string | null): string | null {
  if (v === null || v.trim() === '' || type === 'java.lang.String' || type === 'java.lang.Object') return v && v.length > TABLE_LIMITS.cell ? st('reasons.atMostChars', { max: String(TABLE_LIMITS.cell) }) : null;
  const t = v.trim();
  if (['java.lang.Integer', 'java.lang.Long', 'java.lang.Short'].includes(type)) return /^-?\d+$/.test(t) ? null : st('reasons.wholeNumber');
  if (['java.lang.Double', 'java.lang.Float', 'java.math.BigDecimal', 'java.lang.Number'].includes(type)) return /^-?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?$/.test(t) ? null : st('reasons.aNumber');
  if (type === 'java.lang.Boolean') return /^(true|false)$/i.test(t) ? null : st('reasons.trueFalse');
  if (['java.util.Date', 'java.sql.Date', 'java.sql.Timestamp'].includes(type)) {
    const m = /^(\d{4})-(\d{2})-(\d{2})(T\d{2}:\d{2}:\d{2}(\.\d{3})?)?$/.exec(t);
    if (!m) return st('reasons.aDate');
    const d = new Date(Date.UTC(+m[1], +m[2] - 1, +m[3]));
    return d.getUTCMonth() === +m[2] - 1 && d.getUTCDate() === +m[3] ? null : st('reasons.notDate');
  }
  return st('reasons.unknownType');
}

/** Why a table can't be applied, or null (the first problem, with where it is). */
export function tableReason(t: StaticTable): string | null {
  if (t.columns.length > TABLE_LIMITS.columns || t.rows.length > TABLE_LIMITS.rows || t.columns.length * t.rows.length > TABLE_LIMITS.cells) {
    return st('reasons.tableLimits', { columns: String(TABLE_LIMITS.columns), rows: String(TABLE_LIMITS.rows), cells: String(TABLE_LIMITS.cells) });
  }
  const names = t.columns.map((c) => c.name);
  // eslint-disable-next-line no-control-regex
  const badName = t.columns.findIndex((c, i) => !c.name.trim() || c.name.length > 200 || /[\u0000-\u001f\u007f]/.test(c.name) || names.indexOf(c.name) !== i);
  if (badName >= 0) return st('reasons.columnName', { n: badName + 1 });
  const badType = t.columns.find((c) => !TABLE_TYPES.some(([v]) => v === c.type));
  if (badType) return st('reasons.chooseType', { name: badType.name });
  for (let r = 0; r < t.rows.length; r++) {
    for (let c = 0; c < t.columns.length; c++) {
      const why = valueReason(t.columns[c].type, t.rows[r][c] ?? null);
      if (why) return st('reasons.rowCell', { n: String(r + 1), name: t.columns[c].name, problem: why });
    }
  }
  return null;
}

/**
 * The empty Table "default" a new report starts with (the engine's MasterReport makes it; CWBA-596). Nothing reads it:
 * a blank canvas started on a model drops it, so the model's first query becomes the report's query.
 */
export function isStarterTable(s: DataSource): boolean {
  if (s.class !== TABLE_CLASS || s.queries.length !== 1 || s.queries[0] !== 'default') return false;
  const t = s.table?.tables.default;
  return !t || (t.columns.length === 0 && t.rows.length === 0);
}

/** A new table data source with one table. */
export function newTableSource(taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  return { id: newId(), class: TABLE_CLASS, label: 'Table', queries: [q], editable: true, readOnly: null,
    table: { tables: { [q]: { columns: [{ name: 'Column 1', type: 'java.lang.String' }], rows: [[null]] } } } };
}

/** RD-13.2: the XML (XPath) data source. */
export const XML_CLASS = 'org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory';

/**
 * Why an XML file's path isn't kept (as the server checks it), or null: one of the report's files (data/c.xml) or a
 * repository file (/public/c.xml); no web addresses or server files, no empty parts, . or .., and a .xml name.
 */
export function xmlPathReason(path: string): string | null {
  const p = path.trim();
  if (!p) return st('reasons.chooseXml');
  if (p.length > 1000 || /[\x00-\x1f\x7f]/.test(p)) return st('reasons.pathLength');
  if (p.includes(':') || p.includes('\\') || p.startsWith('//')) return st('reasons.reportOrRepository');
  if ((p.startsWith('/') ? p.slice(1) : p).split('/').some((x) => x === '' || x === '.' || x === '..')) return st('reasons.emptyPart');
  if (!p.toLowerCase().endsWith('.xml')) return st('reasons.xmlFile');
  return null;
}

/** A new XML data source with one query that lists the file's rows. */
export function newXmlSource(file: string, taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  const xml: XmlSource = { file, queries: { [q]: { xpath: '/*/*', legacy: false } } };
  return { id: newId(), class: XML_CLASS, label: 'XML', queries: [q], editable: true, readOnly: null, xml };
}

/** RD-13.1: the PDI (Kettle) data source. */
export const PDI_CLASS = 'org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory';

/** Why a transformation path isn't kept (as the server checks it), or null: a repository .ktr file. */
export function pdiPathReason(path: string): string | null {
  const p = path.trim();
  if (!p) return st('reasons.chooseTransformation');
  if (!p.startsWith('/') || p.startsWith('//') || p.includes(':') || p.includes('\\') || p.length > 1000) return st('reasons.repositoryKtr', { example: '/public/datasets/transformations/sales.ktr' });
  if (p.slice(1).split('/').some((x) => x === '' || x === '.' || x === '..')) return st('reasons.emptyPart');
  if (!p.toLowerCase().endsWith('.ktr')) return st('reasons.ktrFile');
  return null;
}

/** A new PDI data source with one query on a transformation. */
export function newPdiSource(file: string, taken: string[]): DataSource {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  const q = `Query ${n}`;
  const pdi: PdiSource = { queries: { [q]: { kind: 'file', file, step: '', arguments: [], parameters: [] } } };
  return { id: newId(), class: PDI_CLASS, label: 'PDI', queries: [q], editable: true, readOnly: null, pdi };
}

/** RD-13.3: the sequence, CDA and external data sources, and olap4j sources the server connects. */
export const SEQUENCE_CLASS = 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory';
export const CDA_CLASS = 'org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory';
export const EXTERNAL_CLASS = 'org.pentaho.reporting.engine.classic.core.ExternalDataFactory';
export const OLAP4J_CLASS: Record<MdxSource['mode'], string> = {
  banded: 'org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.BandedMDXDataFactory',
  denormalized: 'org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.DenormalizedMDXDataFactory',
  legacy: 'org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.LegacyBandedMDXDataFactory',
};
export const MAX_SEQUENCE_ROWS = 10000;

function firstFree(taken: string[]): string {
  let n = 1;
  while (taken.includes(`Query ${n}`)) n++;
  return `Query ${n}`;
}

/** A new sequence data source with one query: the numbers 1 to 10. */
export function newSequenceSource(taken: string[]): DataSource {
  const q = firstFree(taken);
  return { id: newId(), class: SEQUENCE_CLASS, label: 'Sequence', queries: [q], editable: true, readOnly: null,
    sequence: { queries: { [q]: defaultSequence('number') } } };
}

/** A sequence of a kind with its starting values. */
export function defaultSequence(kind: 'number' | 'boolean' | 'array'): SequenceQuery {
  if (kind === 'number') return { kind, start: '1', step: '1', limit: 10, ascending: true };
  if (kind === 'boolean') return { kind, trueFirst: true, trueText: 'true', falseText: 'false' };
  return { kind, column: '', label: null };
}

/** Why a sequence isn't kept (as the server checks it), or null. */
export function sequenceReason(s: SequenceQuery): string | null {
  if (s.kind === 'other') return st('reasons.otherSequence');
  if (s.kind === 'number') {
    if (!Number.isInteger(s.limit) || (s.limit ?? 0) < 1 || (s.limit ?? 0) > MAX_SEQUENCE_ROWS) return st('reasons.sequenceRows', { max: MAX_SEQUENCE_ROWS });
    for (const v of [s.start, s.step]) if (v != null && v !== '' && !/^-?\d{1,15}(\.\d{1,10})?$/.test(v)) return st('reasons.startStep');
  }
  if (s.kind === 'array' && !(s.column ?? '').trim()) return st('reasons.chooseArray');
  return null;
}

/** Why a CDA file's path isn't kept (as the server checks it), or null: a repository .cda file. */
export function cdaPathReason(path: string): string | null {
  const p = path.trim();
  if (!p) return st('reasons.chooseCda');
  if (!p.startsWith('/') || p.startsWith('//') || p.includes(':') || p.includes('\\') || p.length > 1000) return st('reasons.repositoryCda', { example: '/public/sales/orders.cda' });
  if (p.slice(1).split('/').some((x) => x === '' || x === '.' || x === '..')) return st('reasons.emptyPart');
  if (!p.toLowerCase().endsWith('.cda')) return st('reasons.cdaFile');
  return null;
}

/** Why a CDA query id or parameter name isn't kept, or null. */
export function cdaIdReason(id: string): string | null {
  return /^[A-Za-z0-9_.-]{1,100}$/.test(id.trim()) ? null : st('reasons.cdaId');
}

/** A new CDA data source with one query. */
export function newCdaSource(path: string, taken: string[]): DataSource {
  const q = firstFree(taken);
  const cda: CdaSource = { path, queries: { [q]: { id: '', parameters: [] } } };
  return { id: newId(), class: CDA_CLASS, label: 'CDA', queries: [q], editable: true, readOnly: null, cda };
}

/** A new external data source: no queries; the caller hands over its table. */
export function newExternalSource(): DataSource {
  return { id: newId(), class: EXTERNAL_CLASS, label: 'External', queries: [], editable: true, readOnly: null, external: true };
}

/** A new olap4j data source on an approved catalog: the server makes its connection (Mondrian's driver). */
export function newOlap4jSource(catalog: string, taken: string[]): DataSource {
  const q = firstFree(taken);
  return {
    id: newId(), class: OLAP4J_CLASS.banded, label: 'OLAP (olap4j)', queries: [q], editable: true, readOnly: null,
    mdx: { family: 'olap4j', mode: 'banded', catalog, connection: 'jdbc', texts: { [q]: '' }, scripts: {}, globalScript: null, serverMade: true },
  };
}

/** RD-13.4: the scriptable data source; JavaScript or Groovy when edited on the web. */
export const SCRIPT_CLASS = 'org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory';
export const SCRIPT_LANGUAGES = ['javascript', 'groovy'] as const;
export const MAX_SCRIPT = 100000;

/** A new scriptable data source with one empty query script. */
export function newScriptSource(taken: string[]): DataSource {
  const q = firstFree(taken);
  return { id: newId(), class: SCRIPT_CLASS, label: 'Scriptable', queries: [q], editable: true, readOnly: null,
    script: { language: 'javascript', init: null, shutdown: null, queries: { [q]: '' } } };
}

/** Why a scriptable source's edits aren't kept (as the server checks them), or null. */
export function scriptReason(s: { language: string | null; init: string | null; shutdown: string | null; queries: Record<string, string> }): string | null {
  if (!SCRIPT_LANGUAGES.includes((s.language ?? '').toLowerCase() as typeof SCRIPT_LANGUAGES[number])) return st('reasons.chooseLanguage');
  for (const t of [s.init, s.shutdown, ...Object.values(s.queries)]) if ((t ?? '').length > MAX_SCRIPT) return st('reasons.scriptLength', { max: MAX_SCRIPT });
  return null;
}
