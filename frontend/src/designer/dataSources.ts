import type { DataSource, DesignerElement, SqlConnection, SqlSource } from './designerApi';
import { newId } from './ops';
import type { Op } from './ops';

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
  if (!name.trim() || name.length > MAX_NAME || /[\u0000-\u001f\u007f]/.test(name)) return `A query name is 1 to ${MAX_NAME} characters, without control characters`;
  if (others.includes(name)) return `There's already a query named ${name}`;
  return null;
}

const op = (report: DesignerElement, dataSources: DataSource[], query: string | null): Op => ({ kind: 'data', id: report.id, dataSources, query });
const sources = (report: DesignerElement) => structuredClone(report.dataSources ?? []);
const need = (list: DataSource[], id: string) => {
  const s = list.find((x) => x.id === id);
  if (!s) throw new Error(`No data source ${id}`);
  if (!s.editable) throw new Error(s.readOnly ?? 'This data source is kept as it is; edit it in Report Designer');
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
  if (s.queries.length >= MAX_QUERIES) throw new Error(`A data source has at most ${MAX_QUERIES} queries`);
  const all = list.flatMap((x) => x.queries);
  let n = s.queries.length + 1;
  while (all.includes(`Query ${n}`)) n++;
  const name = `Query ${n}`;
  s.queries.push(name);
  if (s.sql) s.sql.texts[name] = '';
  return { op: op(report, list, report.query ?? (all.length === 0 ? name : null)), name };
}

/** Renames a query; its stored text follows it, and the report keeps using it if it did. */
export function renameQuery(report: DesignerElement, sourceId: string, from: string, to: string): Op {
  const list = sources(report);
  const s = need(list, sourceId);
  const why = nameReason(to, s.queries.filter((q) => q !== from));
  if (why) throw new Error(why);
  const i = s.queries.indexOf(from);
  if (i < 0) throw new Error(`No query ${from}`);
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
  if (c.kind === 'jndi') return c.name ? null : 'Choose a connection';
  if (c.kind === 'jdbc') {
    if (!c.url || !/^jdbc:/i.test(c.url)) return 'A JDBC URL starts with jdbc:';
    const sc = schemeOf(c.url);
    if (c.driver && sc && DRIVERS[sc] && !DRIVERS[sc].includes(c.driver)) return `${c.driver} isn't a driver for jdbc:${sc}`;
    if (c.url.includes('********') && c.urlHidden === undefined) return 'Type the URL\'s hidden part again';
    return null;
  }
  return 'This kind of connection is edited in Report Designer';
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
