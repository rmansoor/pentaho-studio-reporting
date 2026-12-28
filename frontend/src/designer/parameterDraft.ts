/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DataSource, DesignerDocument, ReportParameter } from './designerApi';
import type { ProposedParameter } from './assistantApi';
import type { Op } from './ops';
import { CORE, LIST, PLAIN, arrayType } from './parameters';

/**
 * CWBA-1009: turns the parameter assistant's proposal into the report's parameters, the queries for their lists of values
 * and the filter on the report's query. Only this code writes SQL, from names the server checked; the language model
 * never sees or writes a query. The report's query is wrapped, not edited: `SELECT * FROM (<query>) q WHERE …`, and a
 * list's values come from `SELECT DISTINCT q.<column> FROM (<query>) q`. That needs the report's query to be SQL the web
 * designer can change; otherwise the parameters are added without filters, and the notes say what to wire by hand.
 */

export type DraftNote =
  | { kind: 'notSql' }
  | { kind: 'column'; column: string; name: string }
  | { kind: 'plainInstead'; name: string; column: string }
  | { kind: 'notWired'; name: string };

export interface ParameterDraft {
  /** The new parameters, as the editor lists them. */
  parameters: ReportParameter[];
  /** The report's data sources with the filtered query and the list queries; null when nothing changes there. */
  dataSources: DataSource[] | null;
  notes: DraftNote[];
}

const JAVA: Record<ProposedParameter['type'], string> = { text: 'java.lang.String', number: 'java.math.BigDecimal', date: 'java.util.Date' };

/** A column the query can name without quotes (quoting differs between databases). */
const PLAIN_NAME = /^[A-Za-z_][A-Za-z0-9_]*$/;
/** The server's checks again (ParameterAssistant.NAME and OPS): SQL is only written from what passes them here too. */
const PARAMETER_NAME = /^[A-Za-z][A-Za-z0-9_]{0,63}$/;
const OPS: ReadonlySet<string> = new Set(['=', '>=', '<=', 'in']);
const safe = (p: ProposedParameter) => PARAMETER_NAME.test(p.name) && (!p.filter || OPS.has(p.filter.op));

/** The name of the query that lists a parameter's values. */
export const valuesQuery = (name: string) => `${name}Values`;

/** The report's query as SQL the web designer can change: its data source and text; null otherwise. */
export function mainSql(doc: DesignerDocument): { source: DataSource; query: string; text: string } | null {
  const query = doc.report.query;
  if (!query) return null;
  const source = (doc.report.dataSources ?? []).find((s) => s.queries.includes(query));
  if (!source?.editable || source.readOnly || !source.sql) return null;
  if (query in (source.sql.scripts ?? {})) return null;
  const text = source.sql.texts[query];
  return typeof text === 'string' && text.trim() ? { source, query, text } : null;
}

/** The query without the semicolon and spaces at its end, to put inside another. */
const inner = (sql: string) => sql.trim().replace(/;+\s*$/, '').trim();

/** One proposed parameter as a report parameter; `values` is the query listing its values, when it has one. */
export function toParameter(p: ProposedParameter, values: string | null): ReportParameter {
  const type = JAVA[p.type];
  const render = p.type === 'date' && !values ? 'datepicker' : values ? (p.multi ? 'list' : 'dropdown') : 'textbox';
  const core: Record<string, string> = { label: p.label || p.name, 'parameter-render-type': render };
  if (p.defaultFormula) core['default-value-formula'] = p.defaultFormula;
  if (p.type === 'date') core['data-format'] = 'yyyy-MM-dd';
  const defaults = p.default == null ? [] : p.multi ? p.default.split(',').map((v) => v.trim()).filter(Boolean) : [p.default.trim()];
  const base: ReportParameter = {
    name: p.name,
    class: values ? LIST : PLAIN,
    valueType: p.multi ? arrayType(type) : type,
    mandatory: p.mandatory,
    defaultValue: !defaults.length ? null : p.multi ? { $array: defaults } : defaults[0],
    attributes: { [CORE]: core },
  };
  return values ? { ...base, query: values, keyColumn: p.values ?? '', textColumn: p.values ?? '', multiSelect: p.multi, strict: true } : base;
}

const condition = (p: ProposedParameter) => {
  const col = `q.${p.filter!.column}`;
  const value = `\${${p.name}}`;
  return p.filter!.op === 'in' ? `${col} IN (${value})` : `${col} ${p.filter!.op} ${value}`;
};

/**
 * The draft for these proposed parameters, from the document as it is (not as the editor has it): applying it again
 * with fewer of them gives their part of the same result.
 */
export function draftFor(doc: DesignerDocument, proposed: ProposedParameter[]): ParameterDraft {
  const sql = mainSql(doc);
  const notes: DraftNote[] = [];
  const parameters: ReportParameter[] = [];
  const conditions: string[] = [];
  const lists: Record<string, string> = {};
  const taken = new Set(sql?.source.queries ?? []);
  if (!sql && proposed.some((p) => p.filter || p.values)) notes.push({ kind: 'notSql' });
  for (const p of proposed) {
    let values: string | null = null;
    if (sql && (p.values || p.filter) && !safe(p)) {
      notes.push({ kind: 'notWired', name: p.name });
      parameters.push(toParameter(p, null));
      continue;
    }
    if (p.values) {
      const name = valuesQuery(p.name);
      if (sql && PLAIN_NAME.test(p.values) && !taken.has(name)) {
        values = name;
        taken.add(name);
        lists[name] = `SELECT DISTINCT q.${p.values}\nFROM (\n${inner(sql.text)}\n) q\nORDER BY 1`;
      } else {
        notes.push({ kind: 'plainInstead', name: p.name, column: p.values });
      }
    }
    if (p.filter && sql) {
      if (PLAIN_NAME.test(p.filter.column)) conditions.push(condition(p));
      else notes.push({ kind: 'column', column: p.filter.column, name: p.name });
    }
    parameters.push(toParameter(p, values));
  }
  if (!sql || (!conditions.length && !Object.keys(lists).length)) return { parameters, dataSources: null, notes };
  const texts = { ...sql.source.sql!.texts, ...lists };
  if (conditions.length) texts[sql.query] = `SELECT *\nFROM (\n${inner(sql.text)}\n) q\nWHERE ${conditions.join('\n  AND ')}`;
  const changed: DataSource = { ...sql.source, queries: [...sql.source.queries, ...Object.keys(lists)], sql: { ...sql.source.sql!, texts } };
  return { parameters, dataSources: (doc.report.dataSources ?? []).map((s) => (s.id === sql.source.id ? changed : s)), notes };
}

/**
 * What Apply sends: the editor's parameter list, and, when assistant parameters are still in it (by name), the data
 * change for them first. One batch, so one undo step.
 */
export function applyOp(doc: DesignerDocument, parameters: ReportParameter[], proposed: ProposedParameter[]): Op {
  const kept = proposed.filter((p) => parameters.some((x) => x.name === p.name));
  const draft = kept.length ? draftFor(doc, kept) : null;
  const params: Op = { kind: 'parameters', parameters };
  if (!draft?.dataSources) return params;
  return {
    kind: 'batch',
    ops: [{ kind: 'data', id: doc.report.id, dataSources: draft.dataSources, query: doc.report.query ?? null, queryLimit: doc.report.queryLimit, queryTimeout: doc.report.queryTimeout }, params],
  };
}
