/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { MetaModel, ReportSpec } from '@studio/common/lib/types';
import { previousOfDraft, previousOfSpec, specFromDraft, type ReportDraft } from './assistantDraft';

const model: MetaModel = {
  domain: 'sales.xmi', model: 'SALES', name: 'Sales', description: '',
  categories: [{ id: 'CAT', name: 'Sales', columns: [
    { id: 'REGION', category: 'CAT', name: 'Region', description: '', dataType: 'STRING', defaultAggregation: 'NONE', aggregations: ['NONE'] },
    { id: 'COUNTRY', category: 'CAT', name: 'Country', description: '', dataType: 'STRING', defaultAggregation: 'NONE', aggregations: ['NONE'] },
    { id: 'AMOUNT', category: 'CAT', name: 'Amount', description: '', dataType: 'NUMERIC', defaultAggregation: 'SUM', aggregations: ['SUM', 'AVERAGE', 'MAXIMUM'], mask: '#,##0.00' },
  ] }],
} as unknown as MetaModel;

const draft = (more: Partial<ReportDraft> = {}): ReportDraft => ({
  action: 'draft', title: 'Sales by region',
  groups: [{ category: 'CAT', id: 'REGION', sort: 'ASC', totals: true }],
  columns: [{ category: 'CAT', id: 'COUNTRY', aggregation: 'NONE' }, { category: 'CAT', id: 'AMOUNT', aggregation: 'AVERAGE', sort: 'DESC' }],
  filters: [{ category: 'CAT', id: 'COUNTRY', op: 'IN', values: ['France', 'Spain'] }],
  grandTotal: true, detailRows: true, page: { size: 'LETTER', orientation: 'landscape' },
  chart: { type: 'bar', category: { category: 'CAT', id: 'REGION' }, measures: [{ category: 'CAT', id: 'AMOUNT' }] },
  notes: null, ...more,
});

describe('a draft becomes Quick’s settings (CWBA-1007)', () => {
  it('a new report on the model, as Quick would make it by hand', () => {
    const s = specFromDraft(draft(), model);
    expect([s.domain, s.model, s.title]).toEqual(['sales.xmi', 'SALES', 'Sales by region']);
    expect(s.groups.map((g) => [g.column, g.caption, g.sort, g.showSummary])).toEqual([['REGION', 'Region', 'ASC', true]]);
    expect(s.columns.map((c) => [c.column, c.aggregation, c.sort])).toEqual([['COUNTRY', 'NONE', undefined], ['AMOUNT', 'AVERAGE', 'DESC']]);
    expect(s.columns[1].summary).toBe('AVERAGE'); // the total follows the aggregation
    expect(s.filters.map((f) => [f.column, f.op, f.values])).toEqual([['COUNTRY', 'IN', ['France', 'Spain']]]);
    expect(s.options).toMatchObject({ showGrandTotal: true, page: { size: 'LETTER', orientation: 'landscape', unit: 'mm' } });
    expect(s.options.hideDetails).toBeUndefined();
    expect(s.charts).toEqual([expect.objectContaining({ type: 'bar', group: -1, band: 'header', category: 'REGION', measures: ['AMOUNT'] })]);
  });

  it('totals only, and a field the model doesn’t have is left out', () => {
    const s = specFromDraft(draft({ detailRows: false, columns: [{ category: 'CAT', id: 'SALARY', aggregation: 'SUM' }, { category: 'CAT', id: 'AMOUNT', aggregation: 'SUM' }], chart: null, page: null }), model);
    expect(s.columns.map((c) => c.column)).toEqual(['AMOUNT']);
    expect([s.options.hideDetails, s.charts, s.options.page]).toEqual([true, undefined, undefined]);
  });

  it('changing the open report keeps what stays as it was, with its format and calculated columns', () => {
    const base = specFromDraft(draft({ chart: null }), model);
    const open: ReportSpec = {
      ...base,
      columns: [{ ...base.columns[1], caption: 'Avg amount', format: { decimals: 1 } as never }, { ...base.columns[0], id: 'calc1', column: 'calc1', calc: { formula: '1' } } as never],
      options: { ...base.options, page: { size: 'A4', orientation: 'portrait', unit: 'in', margins: { top: 1, right: 1, bottom: 1, left: 1 } } },
    };
    const s = specFromDraft(draft({ columns: [{ category: 'CAT', id: 'AMOUNT', aggregation: 'MAXIMUM' }], page: { size: 'A4', orientation: 'landscape' }, chart: null }), model, open);
    expect(s.columns.map((c) => [c.column, c.caption, c.format, c.aggregation])).toEqual([['AMOUNT', 'Avg amount', { decimals: 1 }, 'MAXIMUM'], ['calc1', base.columns[0].caption, base.columns[0].format, base.columns[0].aggregation]]);
    expect(s.groups[0].id).toBe(base.groups[0].id);
    expect(s.options.page).toEqual({ size: 'A4', orientation: 'landscape', unit: 'in', margins: { top: 1, right: 1, bottom: 1, left: 1 } });
  });

  it('what the assistant is told: names as category|id, never values of the data', () => {
    const s = specFromDraft(draft(), model);
    const told = previousOfSpec(s) as { columns: { field: string }[]; chart: { category: string; measures: string[] } };
    expect(told.columns.map((c) => c.field)).toEqual(['CAT|COUNTRY', 'CAT|AMOUNT']);
    expect(told.chart).toEqual({ type: 'bar', category: 'CAT|REGION', measures: ['CAT|AMOUNT'] });
    expect(previousOfDraft(draft())).toEqual(previousOfSpec(s));
  });
});
