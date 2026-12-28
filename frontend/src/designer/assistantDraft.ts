/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaModel, MetaOp, ReportChart, ReportChartType, ReportColumn, ReportFilter, ReportGroup, ReportPage, ReportSpec, SummaryType } from '@studio/common/lib/types';
import { defaultSummary, newReport } from '@studio/common/report/reportModel';
import { columnOf, modelLabel } from '../report/columns';
import { DEFAULT_PAGE } from '../report/PageSetup';

/**
 * The report assistant's drafts (CWBA-1007). The server checks every field against the data the author may see and
 * answers with this shape; here a draft becomes Quick's report settings, the same ones the author would make by hand.
 */
export interface DraftRef { category: string; id: string }
export interface DraftColumn extends DraftRef { aggregation: string; sort?: 'ASC' | 'DESC' }
export interface DraftGroup extends DraftRef { sort: 'ASC' | 'DESC'; totals: boolean }
export interface DraftFilter extends DraftRef { op: MetaOp; values: string[] }
export interface DraftChart { type: ReportChartType; category: DraftRef; measures: DraftRef[] }
export interface ReportDraft {
  action: 'draft';
  title: string;
  columns: DraftColumn[];
  groups: DraftGroup[];
  filters: DraftFilter[];
  grandTotal: boolean;
  detailRows: boolean;
  page: { size: ReportPage['size']; orientation: ReportPage['orientation'] } | null;
  chart: DraftChart | null;
  notes: string | null;
}
export type AssistantAnswer = ReportDraft | { action: 'ask'; question: string };

/** The model's column a draft names, or undefined. */
export function fieldOf(model: MetaModel, ref: DraftRef): MetaColumn | undefined {
  return model.categories.flatMap((c) => c.columns).find((c) => c.id === ref.id && (c.category ?? '') === ref.category);
}

/** A column's total for an aggregation: what Quick would pick for a field whose default it was. */
const summaryFor = (meta: MetaColumn, aggregation: string): SummaryType => defaultSummary({ ...meta, defaultAggregation: aggregation });

const same = (a: { column: string; category: string }, b: DraftRef) => a.column === b.id && a.category === b.category;

/**
 * Quick's settings for a draft. With `base` (the open report, CWBA-1007 in Quick) what the draft keeps is kept as it
 * was, with its formats, rules and headings; what it leaves out goes; the report's other settings stay.
 */
export function specFromDraft(d: ReportDraft, model: MetaModel, base?: ReportSpec): ReportSpec {
  const start = base ?? newReport(model.domain, model.model, model.name);
  const columns: ReportColumn[] = [];
  for (const c of d.columns) {
    const meta = fieldOf(model, c);
    if (!meta) continue;
    const kept = base?.columns.find((x) => !x.calc && same(x, c));
    const col = kept ?? columnOf(meta);
    columns.push({ ...col, aggregation: c.aggregation, summary: summaryFor(meta, c.aggregation), sort: c.sort });
  }
  if (base) columns.push(...base.columns.filter((x) => x.calc)); // calculated columns aren't the assistant's to drop
  const groups: ReportGroup[] = [];
  for (const g of d.groups) {
    const meta = fieldOf(model, g);
    if (!meta) continue;
    const kept = base?.groups.find((x) => same(x, g));
    groups.push(kept ? { ...kept, sort: g.sort, showSummary: g.totals }
      : { id: uid('g'), column: meta.id, category: meta.category, caption: meta.name, ...modelLabel, dataType: meta.dataType, sort: g.sort, showSummary: g.totals });
  }
  const filters: ReportFilter[] = [];
  for (const f of d.filters) {
    const meta = fieldOf(model, f);
    if (!meta) continue;
    const kept = base?.filters.find((x) => same(x, f) && x.op === f.op);
    filters.push(kept ? { ...kept, values: f.values } : { id: uid('f'), column: meta.id, category: meta.category, caption: meta.name, dataType: meta.dataType, op: f.op, values: f.values });
  }
  const placed = new Set([...columns.map((c) => c.column), ...groups.map((g) => g.column)]);
  let charts: ReportChart[] | undefined = base?.charts?.filter((c) => placed.has(c.category) && c.measures.every((m) => placed.has(m)));
  if (d.chart) {
    const chart: ReportChart = { id: uid('ch'), type: d.chart.type, group: -1, band: 'header', category: d.chart.category.id, measures: d.chart.measures.map((m) => m.id), height: 200 };
    charts = [chart, ...(charts ?? []).slice(1)];
  }
  const page: ReportPage | undefined = d.page
    ? { ...(start.options.page ?? DEFAULT_PAGE), size: d.page.size, orientation: d.page.orientation }
    : start.options.page;
  return {
    ...start,
    title: d.title.trim() || start.title,
    columns,
    groups,
    filters,
    charts: charts?.length ? charts : undefined,
    options: { ...start.options, showGrandTotal: d.grandTotal, hideDetails: !d.detailRows || undefined, page },
  };
}

const ref = (x: { category: string; column: string }) => `${x.category}|${x.column}`;
const refOf = (r: DraftRef) => `${r.category}|${r.id}`;

/** What the assistant is told the report is now, so it can change it (names only, never values). */
export function previousOfSpec(s: ReportSpec): unknown {
  // a chart names report fields by column id; the assistant knows them as "category|id"
  const placed = [...s.groups, ...s.columns.filter((c) => !c.calc)];
  const chartField = (column: string) => { const p = placed.find((x) => x.column === column); return p ? ref(p) : column; };
  return {
    title: s.title,
    columns: s.columns.filter((c) => !c.calc).map((c) => ({ field: ref(c), aggregation: c.aggregation, sort: c.sort ?? 'NONE' })),
    groups: s.groups.map((g) => ({ field: ref(g), sort: g.sort, totals: g.showSummary })),
    filters: s.filters.map((f) => ({ field: ref(f), op: f.op, values: f.values })),
    grandTotal: s.options.showGrandTotal,
    detailRows: !s.options.hideDetails,
    page: s.options.page ? { size: s.options.page.size, orientation: s.options.page.orientation } : null,
    chart: s.charts?.[0] ? { type: s.charts[0].type, category: chartField(s.charts[0].category), measures: s.charts[0].measures.map(chartField) } : null,
  };
}

/** A draft as the assistant wrote it, to change it again. */
export function previousOfDraft(d: ReportDraft): unknown {
  return {
    title: d.title,
    columns: d.columns.map((c) => ({ field: refOf(c), aggregation: c.aggregation, sort: c.sort ?? 'NONE' })),
    groups: d.groups.map((g) => ({ field: refOf(g), sort: g.sort, totals: g.totals })),
    filters: d.filters.map((f) => ({ field: refOf(f), op: f.op, values: f.values })),
    grandTotal: d.grandTotal,
    detailRows: d.detailRows,
    page: d.page,
    chart: d.chart ? { type: d.chart.type, category: refOf(d.chart.category), measures: d.chart.measures.map(refOf) } : null,
  };
}
