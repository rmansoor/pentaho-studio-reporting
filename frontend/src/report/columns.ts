import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaModel, NumberFormat, ReportColumn, ReportSource } from '@studio/common/lib/types';
import { defaultSummary } from '@studio/common/report/reportModel';
import { reportTexts as t } from '../i18n/report';

/** Fields and columns, without the report editor (the designer's New report uses them too). */

/** Number format from the metadata column mask, e.g. "$#,##0.00" -> currency with 2 decimals. */
function maskFormat(mask?: string): NumberFormat | undefined {
  if (!mask) return undefined;
  const positive = mask.split(';')[0]; // "$#,##0.00;($#,##0.00)" -> positive section only
  const decimals = (positive.split('.')[1]?.match(/^[0#]+/)?.[0] ?? '').length;
  if (mask.includes('%')) return { category: 'percent', decimals };
  const cur = mask.match(/[$€£¥]/)?.[0];
  return cur ? { category: 'currency', decimals, currencySymbol: cur } : { category: 'number', decimals };
}

/** A field added to the report as a column, with its default total and format. */
export const columnOf = (c: MetaColumn): ReportColumn => ({ id: uid('c'), column: c.id, category: c.category, caption: c.name, dataType: c.dataType, aggregation: c.defaultAggregation || 'NONE', summary: defaultSummary(c), format: maskFormat(c.mask) });

/** The fields of a query source as a one-category model, so the editor works the same (CWBA-104). */
export function sourceModel(source: ReportSource): MetaModel {
  return {
    domain: '', model: '', name: t('picker.sourceModel', { name: source.name }), description: '',
    categories: [{ id: 'query', name: t('picker.queryCategory'), columns: source.columns.map((c) => ({ id: c.name, name: c.name, category: 'query', dataType: c.dataType, aggregations: [], defaultAggregation: 'NONE' })) }],
  } as unknown as MetaModel;
}
