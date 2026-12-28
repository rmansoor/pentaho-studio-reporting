/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement, DesignerMetadata, ExpressionInfo, ExpressionPropertyInfo } from './designerApi';

/** A small part of the engine's chart metadata, for the chart dialog's tests. */
export const chart = (name: string) => `org.pentaho.plugin.jfreereport.reportcharts.${name}`;
const LIST = '[Ljava.lang.String;';
const prop = (name: string, group: string, extra: Partial<ExpressionPropertyInfo> = {}): ExpressionPropertyInfo =>
  ({ name, label: name, group, type: 'java.lang.String', role: 'Value', mandatory: false, computed: false, hidden: false, expert: false, deprecated: false, ...extra });
const type = (cls: string, label: string, extra: Partial<ExpressionInfo>): ExpressionInfo =>
  ({ name: cls, label, class: chart(cls), group: 'Chart', function: false, resultType: null, hidden: false, deprecated: false, expert: false, properties: [], ...extra });
const look = [
  prop('titleText', 'Title'), prop('titleFont', 'Title', { format: 'font' }), prop('backgroundColor', 'General', { format: 'color' }),
  prop('dataSource', 'Required', { role: 'Field' }), prop('postProcessingScript', 'Scripting'), prop('title', 'Title', { hidden: true }),
];
const legend = prop('showLegend', 'Legend', { type: 'boolean', default: 'true' });
const value = prop('valueColumn', 'Common', { role: 'Field' });

export const md: DesignerMetadata = {
  locale: 'en', elements: [],
  expressions: [
    type('PieChartExpression', 'Pie Chart', { chart: 'chart', secondData: false, properties: [...look, legend] }),
    type('BarLineChartExpression', 'Bar Line Chart', { chart: 'chart', secondData: true, properties: look }),
    type('collectors.PieDataSetCollector', 'Pie data', { chart: 'data', properties: [value, prop('seriesColumn', 'Series', { type: LIST, role: 'Field' }), prop('resetGroup', 'Group', { role: 'Group' })] }),
    type('collectors.CategorySetDataCollector', 'Category data', { chart: 'data', properties: [{ ...value, type: LIST }, prop('categoryColumn', 'Common', { role: 'Field' }), prop('seriesColumn', 'Series', { type: LIST, role: 'Field' }), prop('seriesName', 'Series', { type: LIST })] }),
    type('collectors.OldCollector', 'Old', { chart: 'data', hidden: true }),
  ],
};

export const chartElement = (): DesignerElement => ({
  id: 'r.0.0', type: 'legacy-chart', styles: {}, styleExpressions: {},
  attributes: { 'http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0': {
    'primary-dataset-expression': { $expression: { class: chart('collectors.PieDataSetCollector'), properties: { valueColumn: 'Sales', resetGroup: '' } } },
  } },
  attributeExpressions: { 'http://reporting.pentaho.org/namespaces/engine/attributes/core': {
    value: { class: chart('PieChartExpression'), properties: { titleText: 'Sales', showLegend: 'true' } },
  } },
});
