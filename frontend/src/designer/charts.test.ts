/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { CHARTING, KIND, changeChart, changeCollector, changeData, chartFields, chartFormulas, chartOf, chartOp, collectorTypes, firstType, fontOf, fontText, formulaAllowed, leftBehind, newChart, partRows, withChart, withChartFormula } from './charts';
import { chart as P, chartElement, md } from './charts.fixture';
import { apply } from './ops';
import type { DesignerDocument, ExpressionInfo } from './designerApi';

const none = { labels: [], numbers: [], dates: [] };

const doc = (): DesignerDocument => ({
  version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [
    { id: 'r.0', type: 'report-header', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [chartElement()] }] },
});

describe('the chart dialog model (RD-8.1)', () => {
  it('reads the chart and its data, and makes one undo step of what changed', () => {
    const el = chartElement();
    const d = chartOf(el)!;
    expect(d.chart.class).toBe(P('PieChartExpression'));
    expect(d.primary!.properties!.valueColumn).toBe('Sales');
    expect(d.secondary).toBeNull();
    expect(chartOp(el, d)).toBeNull();
    // cleared and set again: the same content in another order
    const { titleText, ...rest } = d.chart.properties!;
    expect(chartOp(el, { ...d, chart: { ...d.chart, properties: { ...rest, titleText } } })).toBeNull();

    d.chart.properties!.titleText = 'New';
    expect(chartOp(el, d)).toMatchObject({ kind: 'attributeExpression', name: 'value' });
    d.primary!.properties!.valueColumn = 'Profit';
    const both = chartOp(el, d)!;
    expect(both).toMatchObject({ kind: 'batch', ops: [{ kind: 'attributeExpression' }, { kind: 'attribute', ns: CHARTING, name: 'primary-dataset-expression' }] });
    const before = doc();
    const r = apply(before, both);
    expect(chartOf(r.doc.report.children![0].children![0])).toEqual(d);
    expect(apply(r.doc, r.inverse).doc).toEqual(before);
  });

  it('offers the collectors a chart can draw', () => {
    const labels = (cls: string) => collectorTypes(md, P(cls)).map((x) => x.label);
    expect(labels('PieChartExpression')).toEqual(['Pie data']);
    expect(labels('BarLineChartExpression')).toEqual(['Category data']);
    expect(labels('SomeNewChartExpression')).toEqual(['Category data', 'Pie data']);
  });

  it('changes the type, keeps what both types have and moves the fields over', () => {
    const d = chartOf(chartElement())!;
    d.primary!.properties!.seriesColumn = 'Product';
    const fields = { labels: ['Region'], numbers: ['Sales', 'Cost'], dates: [] };
    const bars = changeChart(d, P('BarLineChartExpression'), md, fields);
    expect(bars.chart).toEqual({ class: P('BarLineChartExpression'), properties: { titleText: 'Sales', rangeIncludesZero: 'true' } });
    // the pie's slices are the categories; its value is a list of one
    expect(bars.primary).toEqual({ class: P('collectors.CategorySetDataCollector'), properties: { categoryColumn: 'Product', valueColumn: 'Sales', seriesName: 'Sales' } });
    // the second plot had no data: the next number
    expect(bars.secondary!.properties).toEqual({ categoryColumn: 'Region', valueColumn: 'Cost', seriesName: 'Cost' });
    bars.primary!.properties!.valueColumn = '"Sales, net",Profit';
    const back = changeChart(bars, P('PieChartExpression'), md, fields);
    expect(back.primary).toEqual({ class: P('collectors.PieDataSetCollector'), properties: { seriesColumn: 'Product', valueColumn: 'Sales, net' } });
    expect(back.secondary).toBeNull();
    expect(leftBehind(bars, back)).toEqual([expect.stringMatching(/check the fields under Data/), 'This type of chart has one set of data; the second is removed.']);
    expect(changeChart(d, d.chart.class, md, fields)).toEqual(d);
    // a field the author chose isn't replaced
    expect(changeData({ class: 'x.Other', properties: {} }, P('collectors.PieDataSetCollector'), md, none).properties).toEqual({});
  });

  it("says when a script or formulas don't come along", () => {
    const d = chartOf(chartElement())!;
    d.chart.properties!.postProcessingScript = 'return chart;';
    d.chart.properties!.expressionMap = { class: 'java.util.LinkedHashMap', $map: { titleText: { $expression: {} } } };
    const bars = changeChart(d, P('BarLineChartExpression'), md, none);
    expect(bars.chart.properties).not.toHaveProperty('postProcessingScript');
    expect(leftBehind(d, bars)).toEqual([expect.stringMatching(/script/), expect.stringMatching(/formulas on titleText/), expect.stringMatching(/check the fields/)]);
    expect(leftBehind(d, d)).toEqual([]);
  });

  it('RD-8.4: sets, changes and removes a property formula, and offers formulas only on plain values', () => {
    const d = chartOf(chartElement())!;
    const F = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
    const one = withChartFormula(d.chart, 'titleText', '=[Region]');
    expect(chartFormulas(one)).toEqual({ titleText: '=[Region]' });
    expect(one.properties!.expressionMap).toEqual({ class: 'java.util.LinkedHashMap', $map: { titleText: { $expression: { class: F, properties: { active: 'true', dependencyLevel: '0', preserve: 'false', formula: '=[Region]' } } } } });
    const two = withChartFormula(withChartFormula(one, 'showLegend', '=TRUE()'), 'titleText', '="Sales " & [Region]');
    expect(chartFormulas(two)).toEqual({ titleText: '="Sales " & [Region]', showLegend: '=TRUE()' });
    expect(chartFormulas(withChartFormula(two, 'titleText', undefined))).toEqual({ showLegend: '=TRUE()' });
    expect(chartFormulas(d.chart)).toEqual({});
    const p = (name: string, type: string | null, role: string | null = null) => ({ name, label: name, type, role, mandatory: false, computed: false, hidden: false, expert: false, deprecated: false });
    expect(formulaAllowed(p('titleText', 'java.lang.String'))).toBe(true);
    expect(formulaAllowed(p('showLegend', 'boolean'))).toBe(true);
    expect(formulaAllowed(p('plotBackgroundColor', 'java.awt.Color'))).toBe(true);
    for (const bad of [p('postProcessingScript', 'java.lang.String'), p('backgroundImage', 'java.lang.String'), p('urlFormula', 'java.lang.String'),
      p('x', 'java.lang.String', 'Resource'), p('x', 'java.lang.String', 'Formula'), p('seriesColor', '[Ljava.lang.String;'), p('expressionMap', 'java.util.Map')]) {
      expect(formulaAllowed(bad)).toBe(false);
    }
  });

  it('reads the columns a chart can use: texts and dates name things, measures come before numbers that name a row', () => {
    const f = (name: string, type: string, source = 'table') => ({ name, type, source });
    expect(chartFields([f('YEAR_ID', 'java.lang.Integer'), f('ORDERNUMBER', 'java.lang.Integer'), f('SALES', 'java.math.BigDecimal'), f('ORDERDATE', 'java.util.Date'), f('LINE', 'java.lang.String'),
      f('Region', 'java.lang.String', 'parameter'), f('Total', 'java.lang.Integer', 'expression')]))
      .toEqual({ labels: ['LINE', 'ORDERDATE', 'YEAR_ID', 'ORDERNUMBER'], numbers: ['SALES', 'YEAR_ID', 'ORDERNUMBER'], dates: ['ORDERDATE'] });
  });

  // The server's test (ChartEditTest.everyTypeIsAddedAndDrawsItsData) saves and draws each chart in this file, so the
  // defaults are known to draw. After a change here: npx vitest run -u charts.test
  it('makes a new chart of every type, the same ones the server draws', async () => {
    const type = (cls: string, extra: Partial<ExpressionInfo>) => ({ name: cls, label: cls, class: P(cls), function: false, resultType: null, hidden: false, deprecated: false, expert: false, properties: [], ...extra });
    const all = { ...md, expressions: [
      ...Object.keys(KIND).map((c) => type(c, { chart: 'chart', secondData: c === 'BarLineChartExpression' || c === 'XYAreaLineChartExpression' })),
      ...['CategorySetDataCollector', 'PivotCategorySetCollector', 'PieDataSetCollector', 'XYSeriesCollector', 'TimeSeriesCollector', 'IntervalXYSeriesCollector', 'XYZSeriesCollector', 'ValueDataSetCollector'].map((c) => type(`collectors.${c}`, { chart: 'data' })),
    ] };
    expect(firstType(all)).toBe(P('BarChartExpression'));
    const fields = chartFields([['LINE', 'lang.String'], ['YEAR', 'lang.Integer'], ['DAY', 'util.Date'], ['SALES', 'lang.Double'], ['COST', 'lang.Double'], ['QTY', 'lang.Integer']].map(([name, t]) => ({ name, type: `java.${t}`, source: 'table' })));
    const types = Object.keys(KIND).sort((a, b) => Number(b === 'BarChartExpression') - Number(a === 'BarChartExpression') || a.localeCompare(b));
    const make = (c: string, f: typeof fields, id = c) => withChart(
      { id: `new:${id}`, type: 'legacy-chart', attributes: {}, styles: { 'min-width': '280.0', 'min-height': '190.0' }, attributeExpressions: {}, styleExpressions: {} }, newChart(P(c), all, f));
    // bars along an axis read dates when there are some, and plain numbers when there are none
    const charts = [...types.map((c) => make(c, fields)), make('XYBarChartExpression', { ...fields, dates: [] }, 'XYBarChartExpression-no-dates')];
    await expect(`${JSON.stringify(charts, null, 2)}\n`).toMatchFileSnapshot('../../../backend/src/test/resources/new-charts.json');
  });

  it('gives bubbles a size and bars over plain numbers a width, also when the type or the collector changes', () => {
    const fields = { labels: ['LINE'], numbers: ['SALES', 'COST'], dates: [] };
    const bare = { chart: { class: P('BubbleChartExpression'), properties: { maxBubbleSize: '0.0', showLegend: 'true' } }, primary: null, secondary: null };
    expect(changeCollector(bare, 'primary', P('collectors.XYZSeriesCollector'), md, fields)).toMatchObject({
      chart: { properties: { maxBubbleSize: '30.0', showLegend: 'true' } }, primary: { properties: { XValueColumn: 'COST', YValueColumn: 'SALES', seriesColumn: 'LINE' } } });
    const bars = { chart: { class: P('XYBarChartExpression'), properties: { stacked: 'false' } }, primary: null, secondary: null };
    expect(changeCollector(bars, 'primary', P('collectors.XYSeriesCollector'), md, fields).chart.properties).toEqual({ stacked: 'true' });
    expect(changeCollector(bars, 'primary', null, md, fields)).toEqual(bars);
  });

  /** CWBA-1442: a new chart's series are named as people read the value column; the columns are still read by their own names. */
  it('names a new chart\'s series by the value column\'s label', () => {
    const cols = [{ name: 'LC_cr_PRODUCT_NAME', type: 'java.lang.String', source: 'table' }, { name: 'LC_cr_RATING', type: 'java.lang.Integer', source: 'table' }];
    const names = new Map([['LC_cr_RATING', 'Rating'], ['LC_cr_PRODUCT_NAME', 'Product Name']]);
    const d = newChart(P('BarLineChartExpression'), md, chartFields(cols, names));
    expect(d.primary).toEqual({ class: P('collectors.CategorySetDataCollector'),
      properties: { categoryColumn: 'LC_cr_PRODUCT_NAME', valueColumn: 'LC_cr_RATING', seriesName: 'Rating' } });
    // without labels, as before
    expect(newChart(P('BarLineChartExpression'), md, chartFields(cols)).primary?.properties?.seriesName).toBe('LC_cr_RATING');
  });

  it('still adds a chart when the report has no columns to read', () => {
    const d = newChart(P('PieChartExpression'), md, none);
    expect(d.primary).toEqual({ class: P('collectors.PieDataSetCollector'), properties: {} });
    expect(chartOf(withChart({ ...chartElement(), attributes: {}, attributeExpressions: {} }, d))).toEqual(d);
  });

  it('groups the properties, finds them, and leaves out scripts and internal names', () => {
    const info = md.expressions!.find((x) => x.class === P('PieChartExpression'));
    expect(partRows(info, true).map(([g, ps]) => [g, ps.map((p) => p.name)])).toEqual([['Title', ['titleFont', 'titleText']], ['General', ['backgroundColor']], ['Legend', ['showLegend']]]);
    expect(partRows(info, false, 'legend').map(([g]) => g)).toEqual(['Legend']);
  });

  it('reads and writes fonts as the engine does', () => {
    expect(fontOf('SansSerif--8')).toEqual({ family: 'SansSerif', bold: false, italic: false, size: '8' });
    expect(fontOf('SansSerif-BOLD-14')).toMatchObject({ bold: true, italic: false, size: '14' });
    expect(fontText(fontOf('Arial-bolditalic-9'))).toBe('Arial-bolditalic-9');
    expect(fontText({ family: 'Arial', bold: false, italic: true, size: '' })).toBe('Arial-italic-10');
    expect(fontText({ family: '', bold: true, italic: false, size: '8' })).toBe('');
  });
});
