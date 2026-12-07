import type { DataSource, DesignerElement } from './designerApi';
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
  return op(report, list, report.query === from ? to : report.query ?? null);
}

/** Deletes a query; if the report used it, it uses the first remaining one (or none). */
export function deleteQuery(report: DesignerElement, sourceId: string, name: string): Op {
  const list = sources(report);
  const s = need(list, sourceId);
  s.queries = s.queries.filter((q) => q !== name);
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
