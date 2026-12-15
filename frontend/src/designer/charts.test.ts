import { describe, expect, it } from 'vitest';
import { CHARTING, changeChart, chartOf, chartOp, collectorTypes, fontOf, fontText, leftBehind, partRows } from './charts';
import { chart as P, chartElement, md } from './charts.fixture';
import { apply } from './ops';
import type { DesignerDocument } from './designerApi';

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

  it('changes the type and keeps what both types have', () => {
    const d = chartOf(chartElement())!;
    const bars = changeChart(d, P('BarLineChartExpression'), md);
    expect(bars.chart).toEqual({ class: P('BarLineChartExpression'), properties: { titleText: 'Sales' } });
    // the pie's one value column is a list of one for categories
    expect(bars.primary).toEqual({ class: P('collectors.CategorySetDataCollector'), properties: { valueColumn: 'Sales' } });
    bars.primary!.properties!.valueColumn = '"Sales, net",Profit';
    bars.secondary = { class: P('collectors.CategorySetDataCollector'), properties: { valueColumn: 'Profit' } };
    const back = changeChart(bars, P('PieChartExpression'), md);
    expect(back.primary).toEqual({ class: P('collectors.PieDataSetCollector'), properties: { valueColumn: 'Sales, net' } });
    expect(back.secondary).toBeNull();
    expect(leftBehind(bars, back)).toEqual([expect.stringMatching(/check the fields under Data/), 'This type of chart has one set of data; the second is removed.']);
    expect(changeChart(d, d.chart.class, md)).toEqual(d);
  });

  it("says when a script or formulas don't come along", () => {
    const d = chartOf(chartElement())!;
    d.chart.properties!.postProcessingScript = 'return chart;';
    d.chart.properties!.expressionMap = { class: 'java.util.LinkedHashMap', $map: { titleText: { $expression: {} } } };
    const ring = changeChart(d, P('BarLineChartExpression'), md);
    expect(ring.chart.properties).not.toHaveProperty('postProcessingScript');
    expect(leftBehind(d, ring)).toEqual([expect.stringMatching(/script/), expect.stringMatching(/formulas on titleText/), expect.stringMatching(/check the fields/)]);
    expect(leftBehind(d, d)).toEqual([]);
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
