import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaModel, NumberFormat, ReportColumn, ReportSource } from '@studio/common/lib/types';
import { defaultSummary } from '@studio/common/report/reportModel';
import { reportTexts as t } from '../i18n/report';

/** Fields and columns, without the report editor (the designer's New report uses them too). */

/**
 * Number format from the metadata column mask, e.g. "$#,##0.00" -> currency with 2 decimals. A plain number whose
 * decimals are all optional ("#,###.##", Steel Wheels' Number) gets none: the model's own mask then applies, so whole
 * numbers show without decimals and others keep theirs (CWBA-785 R3; it used to become "#,##0.00").
 */
export function maskFormat(mask?: string): NumberFormat | undefined {
  if (!mask) return undefined;
  const positive = mask.split(';')[0]; // "$#,##0.00;($#,##0.00)" -> positive section only
  const fraction = positive.split('.')[1]?.match(/^[0#]+/)?.[0] ?? '';
  const decimals = fraction.length;
  if (mask.includes('%')) return { category: 'percent', decimals };
  const cur = mask.match(/[$€£¥]/)?.[0];
  if (cur) return { category: 'currency', decimals, currencySymbol: cur };
  if (!fraction.includes('0') && fraction.length > 0) return undefined;
  return { category: 'number', decimals };
}

/** A field added to the report as a column, with its default total and format. */
// CWBA-518: modelLabel: the heading is the model's name, in each reader's language when the report runs
export const columnOf = (c: MetaColumn): ReportColumn => ({ id: uid('c'), column: c.id, category: c.category, caption: c.name, ...modelLabel, dataType: c.dataType, aggregation: c.defaultAggregation || 'NONE', summary: defaultSummary(c), format: maskFormat(c.mask) });

/** The fields of a query source as a one-category model, so the editor works the same (CWBA-104). */
export function sourceModel(source: ReportSource): MetaModel {
  return {
    domain: '', model: '', name: t('picker.sourceModel', { name: source.name }), description: '',
    categories: [{ id: 'query', name: t('picker.queryCategory'), columns: source.columns.map((c) => ({ id: c.name, name: c.name, category: 'query', dataType: c.dataType, aggregations: [], defaultAggregation: 'NONE' })) }],
  } as unknown as MetaModel;
}

/** CWBA-518: marks a column or group whose heading is the model's name for its field (studio-common's types don't list it). */
export const modelLabel = { modelLabel: true } as unknown as Record<string, never>;
