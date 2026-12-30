/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { NumberFormat, ReportColumn, ReportSpec } from '@studio/common/lib/types';

/**
 * CWBA-1276: a year is a number, but "2,022" is not how anyone writes one. A number column that holds years and has
 * no format of its own shows and prints without a thousands separator.
 *
 * A column holds years when both are true:
 * - its name ends in the word year, yr or fy, maybe followed by id, number or no (year, Year, order_year, Fiscal Year,
 *   calendarYear, YEAR_ID), so year_to_date_sales or years_open don't count;
 * - every value in the rows the editor has is a whole number from 1000 to 9999, and there is at least one.
 * A format the user chose, or the model field's own mask, always wins.
 */
export const YEAR_FORMAT: NumberFormat = { category: 'number', decimals: 0, grouping: false };

const words = (name: string) =>
  name.replace(/([a-z0-9])([A-Z])/g, '$1 $2').toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);

export function yearName(name: string): boolean {
  const w = words(name);
  if (['id', 'number', 'num', 'no'].includes(w[w.length - 1] ?? '') && w.length > 1) w.pop();
  return ['year', 'yr', 'fy'].includes(w[w.length - 1] ?? '');
}

export const yearValues = (values: unknown[]): boolean => {
  const seen = values.filter((v) => v !== null && v !== undefined && v !== '');
  return seen.length > 0 && seen.every((v) => typeof v === 'number' && Number.isInteger(v) && v >= 1000 && v <= 9999);
};

/**
 * The ids of the report's columns that hold years and have no format: `fields` are the query's columns, in the order of
 * each row's values; `masked` says whether a model field has a mask of its own.
 */
export function yearColumns(
  columns: ReportColumn[],
  fields: { column: string }[] | undefined,
  rows: unknown[][] | undefined,
  masked: (field: string) => boolean = () => false,
): Set<string> {
  const out = new Set<string>();
  if (!fields || !rows) return out;
  for (const c of columns) {
    if (c.format || c.calc || c.dataType !== 'NUMERIC' || masked(c.column)) continue;
    if (!yearName(c.column) && !yearName(c.caption)) continue;
    const i = fields.findIndex((f) => f.column === c.column);
    if (i >= 0 && yearValues(rows.map((r) => r[i]))) out.add(c.id);
  }
  return out;
}

/** A column as the editor first saw it: a field put in its place is a new column. */
export const yearKey = (c: ReportColumn) => `${c.id}:${c.column}`;

/** The report with those columns' format set to a plain year; the same object when there are none. */
export function withYearFormats(spec: ReportSpec, ids: Set<string>): ReportSpec {
  if (!ids.size || !spec.columns.some((c) => ids.has(c.id) && !c.format)) return spec;
  return { ...spec, columns: spec.columns.map((c) => (ids.has(c.id) && !c.format ? { ...c, format: { ...YEAR_FORMAT } } : c)) };
}
