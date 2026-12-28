/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaModel, ReportColumn, ReportSource } from '@studio/common/lib/types';
import { defaultSummary } from '@studio/common/report/reportModel';
import { reportTexts as t } from '../i18n/report';

/** Fields and columns, without the report editor (the designer's New report uses them too). */

/**
 * Number format from a model mask (CWBA-1040: studio-common's, shared by every tool). A column doesn't keep it: without
 * a format of its own it shows as its model field's mask says, when shown, so a later change to the model applies.
 */
export { maskFormat } from '@studio/common/lib/format';

/** A field added to the report as a column, with its default total and format. */
// CWBA-518: modelLabel: the heading is the model's name, in each reader's language when the report runs
export const columnOf = (c: MetaColumn): ReportColumn => ({ id: uid('c'), column: c.id, category: c.category, caption: c.name, ...modelLabel, dataType: c.dataType, aggregation: c.defaultAggregation || 'NONE', summary: defaultSummary(c) });

/** The fields of a query source as a one-category model, so the editor works the same (CWBA-104). */
export function sourceModel(source: ReportSource): MetaModel {
  return {
    domain: '', model: '', name: t('picker.sourceModel', { name: source.name }), description: '',
    categories: [{ id: 'query', name: t('picker.queryCategory'), columns: source.columns.map((c) => ({ id: c.name, name: c.name, category: 'query', dataType: c.dataType, aggregations: [], defaultAggregation: 'NONE' })) }],
  } as unknown as MetaModel;
}

/** CWBA-518: marks a column or group whose heading is the model's name for its field (studio-common's types don't list it). */
export const modelLabel = { modelLabel: true } as unknown as Record<string, never>;
