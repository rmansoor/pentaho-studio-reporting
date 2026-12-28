/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { CrosstabColumn, CrosstabDefinition, CrosstabMeasure, DesignerDocument, DesignerElement, DesignerMetadata, ReportField } from './designerApi';
import { CORE } from './canvasStyle';
import { newId, type Op } from './ops';
import { elementsTexts as t } from '../i18n/elements';

/**
 * Crosstabs (RD-9.1, CWBA-266). A crosstab goes below the elements of a band and is described by a definition: its
 * row, column and other fields, totals, titles and measures. The server makes its headers and cells from that, so a
 * new crosstab's node holds nothing else.
 */
export const CROSSTAB = 'crosstab-report';
/** The bands that can hold one (DocumentApplier.CROSSTAB_BANDS on the server). */
export const CROSSTAB_BANDS = new Set(['report-header', 'report-footer', 'group-header', 'group-footer', 'itemband', 'no-data-band']);
/** The server's limits (Crosstabs). */
export const MAX_FIELDS = 8;
export const MAX_MEASURES = 20;
export const SUM = 'org.pentaho.reporting.engine.classic.core.function.TotalGroupSumFunction';
export const COUNT = 'org.pentaho.reporting.engine.classic.core.function.TotalItemCountFunction';

export type Axis = 'rows' | 'columns';
export type Kind = 'text' | 'number' | 'date';

export const emptyCrosstab = (): CrosstabDefinition => ({ rows: [], columns: [], others: [], measures: [] });

/** What a field holds, from its Java type. */
export function kindOf(type: string | undefined): Kind {
  if (!type) return 'text';
  if (/\.(Byte|Short|Integer|Long|Float|Double|Number|BigDecimal|BigInteger)$/.test(type)) return 'number';
  return /\.(Date|Time|Timestamp|Calendar)$/.test(type) ? 'date' : 'text';
}

/** The columns of a crosstab's query: what its rows, columns and measures can use (not functions: the engine doesn't work them out in a crosstab). */
export const columnsOf = (fields: ReportField[]) => fields.filter((f) => f.source === 'table');

/** Where a field is used, or null. */
export function useOf(d: CrosstabDefinition, field: string): 'row' | 'column' | 'other' | null {
  return d.rows.some((x) => x.field === field) ? 'row' : d.columns.some((x) => x.field === field) ? 'column' : d.others.includes(field) ? 'other' : null;
}

/** Adds a field to the rows or columns; one that is there, or in another place, moves with its titles and totals. */
export function addDimension(d: CrosstabDefinition, axis: Axis, field: string, kind: Kind): CrosstabDefinition {
  const had = [...d.rows, ...d.columns].find((x) => x.field === field);
  const bare = without(d, field);
  return { ...bare, [axis]: [...bare[axis], had ?? { field, title: field, totals: true, totalsTitle: 'Total', kind }] };
}

export function addOther(d: CrosstabDefinition, field: string): CrosstabDefinition {
  const bare = without(d, field);
  return { ...bare, others: [...bare.others, field] };
}

/** A measure: numbers are added up, anything else is counted. A field can be a measure once, also when it is a row or column. */
export function addMeasure(d: CrosstabDefinition, field: string, kind: Kind, md: DesignerMetadata | undefined): CrosstabDefinition {
  if (d.measures.some((m) => m.field === field)) return d;
  const offered = (c: string) => !md?.aggregations || md.aggregations.some((a) => a.class === c);
  const how = kind === 'number' ? SUM : COUNT;
  return { ...d, measures: [...d.measures, { field, title: field, ...(offered(how) ? { aggregation: how } : {}), kind, ...(kind === 'number' ? { format: '#,##0.##' } : {}) }] };
}

/** The definition without a field in its rows, columns and other fields. */
export function without(d: CrosstabDefinition, field: string): CrosstabDefinition {
  return { ...d, rows: d.rows.filter((x) => x.field !== field), columns: d.columns.filter((x) => x.field !== field), others: d.others.filter((x) => x !== field) };
}

export function swap<T>(list: T[], i: number, by: -1 | 1): T[] {
  const j = i + by;
  if (j < 0 || j >= list.length) return list;
  const out = [...list];
  [out[i], out[j]] = [out[j], out[i]];
  return out;
}

export const change = (d: CrosstabDefinition, axis: Axis, i: number, to: Partial<CrosstabColumn>): CrosstabDefinition =>
  ({ ...d, [axis]: d[axis].map((x, k) => (k === i ? { ...x, ...to } : x)) });
export const changeMeasure = (d: CrosstabDefinition, i: number, to: Partial<CrosstabMeasure>): CrosstabDefinition =>
  ({ ...d, measures: d.measures.map((x, k) => (k === i ? { ...x, ...to } : x)) });

/** What a crosstab still needs before it can be made, or null. */
export function crosstabReason(d: CrosstabDefinition, query: string | null): string | null {
  if (!query) return t('crosstab.reasons.query');
  if (!d.rows.length) return t('crosstab.reasons.row');
  if (!d.columns.length) return t('crosstab.reasons.column');
  if (!d.measures.length) return t('crosstab.reasons.measure');
  for (const [key, list] of [['maxRow', d.rows], ['maxColumn', d.columns], ['maxOther', d.others]] as const) {
    if (list.length > MAX_FIELDS) return t(`crosstab.reasons.${key}`, { max: MAX_FIELDS });
  }
  return d.measures.length > MAX_MEASURES ? t('crosstab.reasons.maxMeasures', { max: MAX_MEASURES }) : null;
}

export function newCrosstab(query: string, definition: CrosstabDefinition): DesignerElement {
  return { id: newId(), type: CROSSTAB, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, query, crosstab: definition };
}

/** The insert (a new crosstab goes last in its band) or the change; null when nothing changed. */
export function crosstabOp(el: DesignerElement | null, band: DesignerElement | null, query: string, definition: CrosstabDefinition): Op | null {
  if (el) {
    if (el.query === query && JSON.stringify(el.crosstab) === JSON.stringify(definition)) return null;
    return { kind: 'crosstab', id: el.id, query, definition };
  }
  return band ? { kind: 'insert', parent: band.id, index: band.subreports?.length ?? 0, element: newCrosstab(query, definition) } : null;
}

/** The band a crosstab goes into: the selected one, or the one the selected element is in. */
export function crosstabBand(report: DesignerElement, selected: string): DesignerElement | null {
  const walk = (e: DesignerElement, band: DesignerElement | null): DesignerElement | null | undefined => {
    const b = CROSSTAB_BANDS.has(e.type) ? e : band;
    if (e.id === selected) return b;
    for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
      const r = walk(c, e.type === CROSSTAB ? null : b);
      if (r !== undefined) return r;
    }
    return undefined;
  };
  return walk(report, null) ?? null;
}

/** The queries a crosstab can use: those of the report or sub-report it is in, else those of the reports around it. */
export function crosstabQueries(doc: DesignerDocument): string[] {
  const path: DesignerElement[] = [];
  const walk = (e: DesignerElement): boolean => {
    const report = e.dataSources !== undefined;
    if (report) path.push(e);
    if (e.id === doc.report.id || [...(e.children ?? []), ...(e.subreports ?? [])].some(walk)) return true;
    if (report) path.pop();
    return false;
  };
  walk((doc.whole ?? doc).report);
  for (const r of path.reverse()) {
    const names = (r.dataSources ?? []).flatMap((s) => s.queries);
    if (names.length) return [...new Set(names)];
  }
  return [];
}

export const XT = 'http://reporting.pentaho.org/namespaces/engine/attributes/crosstab';

export interface CrosstabPart {
  field: string;
  group: DesignerElement;
  title?: DesignerElement;
  header?: DesignerElement;
  summary?: DesignerElement;
  totals: boolean;
}

/** A crosstab's headers and cells, as the server made them; null when there are none yet. */
export function crosstabParts(e: DesignerElement): { others: CrosstabPart[]; rows: CrosstabPart[]; columns: CrosstabPart[]; details?: DesignerElement; cell: (row: string | null, column: string | null) => DesignerElement | undefined } | null {
  const out = { others: [] as CrosstabPart[], rows: [] as CrosstabPart[], columns: [] as CrosstabPart[] };
  const on = (f: string) => [...(e.crosstab?.rows ?? []), ...(e.crosstab?.columns ?? [])].some((x) => x.field === f && x.totals);
  const child = (p: DesignerElement | undefined, type: RegExp) => (p?.children ?? []).find((c) => type.test(c.type));
  let body = child(child(e, /^crosstab$/), /-body$/);
  while (body && body.type !== 'crosstab-cell-body') {
    const g: DesignerElement | undefined = child(body, /^crosstab-(other|row|column)-group$/);
    if (!g) return null;
    const field = String(g.attributes[CORE]?.field ?? g.fields?.[0] ?? '');
    const part: CrosstabPart = { field, group: g, title: child(g, /title-header$/), header: child(g, /^(crosstab|group)-header$/), summary: child(g, /summary-header$/), totals: on(field) };
    (g.type === 'crosstab-other-group' ? out.others : g.type === 'crosstab-row-group' ? out.rows : out.columns).push(part);
    body = child(g, /-body$/);
  }
  if (!body || !out.rows.length || !out.columns.length) return null;
  const cells = (body.children ?? []).filter((c) => c.type === 'crosstab-cell');
  const key = (v: unknown) => (typeof v === 'string' && v ? v : null);
  return { ...out, details: child(body, /^details-header$/), cell: (row, column) => cells.find((c) => key(c.attributes[XT]?.['row-field']) === row && key(c.attributes[XT]?.['column-field']) === column) };
}

export const WIZARD = 'http://reporting.pentaho.org/namespaces/engine/attributes/wizard';

/** What the property sheet doesn't change inside a crosstab (Crosstabs.looks on the server), because it comes from the definition; or undefined. */
export function fixedInCrosstab(selected: DesignerElement[], namespace: string | undefined, name: string): string | undefined {
  const fixed = namespace === XT || (namespace === CORE && name === 'field') || (namespace === WIZARD && (name === 'aggregation-type' || name === 'label-for'))
    || (namespace === CORE && name === 'value' && selected.some((e) => e.attributes[WIZARD]?.['label-for'] !== undefined));
  return fixed ? t('crosstab.fixed') : undefined;
}

/** Whether the headers and cells still are those of an earlier definition: the server makes them again at the next save. */
export function partsOutdated(e: DesignerElement): boolean {
  const p = crosstabParts(e);
  const d = e.crosstab;
  if (!p || !d) return true;
  const cells = (p.cell(null, null)?.children ?? []).map((c) => c.attributes[CORE]?.field).filter(Boolean);
  const list = (x: unknown[]) => JSON.stringify(x);
  return list(p.others.map((x) => x.field)) !== list(d.others) || list(p.rows.map((x) => x.field)) !== list(d.rows.map((x) => x.field))
    || list(p.columns.map((x) => x.field)) !== list(d.columns.map((x) => x.field)) || list(cells) !== list(d.measures.map((x) => x.field));
}

/** A crosstab in a few words: "Crosstab: Line by Year". */
export function crosstabLabel(e: DesignerElement): string {
  if (e.name && !e.name.startsWith('anonymous')) return t('crosstab.labelNamed', { name: e.name });
  const d = e.crosstab;
  const of = (l: CrosstabColumn[] | undefined) => (l ?? []).map((x) => x.field).join(', ');
  return d?.rows?.length && d.columns?.length ? t('crosstab.labelBy', { rows: of(d.rows), columns: of(d.columns) }) : t('crosstab.label');
}

/**
 * The document as it is sent: a crosstab that isn't in the file yet goes as its definition only. (One brought back by
 * an undo after a save still has the headers and cells the server once made; the server makes them again.)
 */
export function sendable(doc: DesignerDocument): DesignerDocument {
  const bare = (e: DesignerElement): DesignerElement => {
    if (e.type === CROSSTAB && e.id.startsWith('new:')) {
      return { ...newCrosstab(e.query ?? '', e.crosstab ?? emptyCrosstab()), id: e.id, ...(e.name ? { name: e.name } : {}) };
    }
    if (!e.children && !e.subreports) return e;
    return { ...e, ...(e.children ? { children: e.children.map(bare) } : {}), ...(e.subreports ? { subreports: e.subreports.map(bare) } : {}) };
  };
  // the server makes its comparison (CWBA-384) again, and the Quick settings go beside the document (quickPart)
  const { quick: _q, quickState: _s, layoutBase: _l, ...rest } = doc;
  return { ...rest, report: bare(doc.report) };
}
