import type { DesignerElement, DesignerMetadata, DocValue, ExpressionInfo, ExpressionPropertyInfo } from './designerApi';
import { infoOf, listOf, propertyRows } from './functions';
import type { Op } from './ops';

/**
 * RD-8.1 (CWBA-263): the chart dialog's model. A chart element has the chart, an expression on its value, and one or
 * two collectors of its data, expressions held as attribute values. The dialog edits a copy of the three; the engine's
 * metadata gives each type's properties, and the server applies only what differs.
 */
export const CHART = 'legacy-chart';
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
export const CHARTING = 'http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0';

export interface ChartPart {
  class: string;
  name?: string;
  properties?: Record<string, unknown>;
}
export interface ChartDraft {
  chart: ChartPart;
  primary: ChartPart | null;
  secondary: ChartPart | null;
}
export type Side = 'primary' | 'secondary';

const short = (cls: string) => cls.slice(cls.lastIndexOf('.') + 1);

/** The data each chart type draws, and the collectors that give it. A type that isn't here is offered every collector. */
const DATA: Record<string, string[]> = {
  category: ['CategorySetDataCollector', 'PivotCategorySetCollector'],
  pie: ['PieDataSetCollector'],
  xy: ['XYSeriesCollector', 'TimeSeriesCollector', 'IntervalXYSeriesCollector', 'XYZSeriesCollector'],
  xyz: ['XYZSeriesCollector'],
  value: ['ValueDataSetCollector'],
};
const KIND: Record<string, keyof typeof DATA> = {
  AreaChartExpression: 'category', BarChartExpression: 'category', BarLineChartExpression: 'category', LineChartExpression: 'category',
  MultiPieChartExpression: 'category', RadarChartExpression: 'category', WaterfallChartExpressions: 'category',
  PieChartExpression: 'pie', RingChartExpression: 'pie', ThermometerChartExpression: 'value', BubbleChartExpression: 'xyz',
  ExtendedXYLineChartExpression: 'xy', ScatterPlotChartExpression: 'xy', XYAreaChartExpression: 'xy', XYAreaLineChartExpression: 'xy',
  XYBarChartExpression: 'xy', XYLineChartExpression: 'xy',
};

/** A chart element's parts; null when it has no chart expression the web can show. */
export function chartOf(el: DesignerElement): ChartDraft | null {
  const chart = el.attributeExpressions[CORE]?.value as ChartPart | undefined;
  if (!chart?.class) return null;
  const data = (side: Side) => {
    const v = el.attributes[CHARTING]?.[`${side}-dataset-expression`] as { $expression?: ChartPart } | undefined;
    return v?.$expression ? structuredClone(v.$expression) : null;
  };
  return { chart: structuredClone(chart), primary: data('primary'), secondary: data('secondary') };
}

const offered = (md: DesignerMetadata | undefined, kind: 'chart' | 'data') =>
  (md?.expressions ?? []).filter((x) => x.chart === kind && !x.hidden && !x.deprecated).sort((a, b) => a.label.localeCompare(b.label));

export const chartTypes = (md: DesignerMetadata | undefined) => offered(md, 'chart');

/** The collectors whose data a chart type can draw. */
export function collectorTypes(md: DesignerMetadata | undefined, chart: string): ExpressionInfo[] {
  const fits = DATA[KIND[short(chart)]];
  const all = offered(md, 'data');
  if (!fits) return all;
  return all.filter((x) => fits.includes(short(x.class))).sort((a, b) => fits.indexOf(short(a.class)) - fits.indexOf(short(b.class)));
}

/** Properties the dialog doesn't show: names the engine gives itself, and scripts. */
const NOT_SHOWN = new Set(['dataSource', 'secondaryDataSet', 'expressionMap', 'postProcessingScript', 'postProcessingLanguage']);

/** A part's properties by the engine's groups; a search looks in labels and names. */
export function partRows(info: ExpressionInfo | undefined, expert: boolean, search = ''): [string, ExpressionPropertyInfo[]][] {
  const q = search.trim().toLowerCase();
  const out = new Map<string, ExpressionPropertyInfo[]>();
  for (const p of propertyRows(info, expert)) {
    if (NOT_SHOWN.has(p.name) || (q && !`${p.label} ${p.name} ${p.group ?? ''}`.toLowerCase().includes(q))) continue;
    const g = p.group ?? 'Other';
    out.set(g, [...(out.get(g) ?? []), p]);
  }
  const order = ['Required', 'Common', 'Title', 'General', 'Options'];
  const at = (g: string) => (order.includes(g) ? order.indexOf(g) : order.length);
  return [...out.entries()].sort(([a], [b]) => at(a) - at(b) || a.localeCompare(b));
}

/** Another type for a part: the new type takes the values of properties it also has; the rest start as the engine's. */
export function changeType(part: ChartPart | null, cls: string, md: DesignerMetadata | undefined): ChartPart {
  if (part?.class === cls) return part;
  const to = infoOf(md, cls);
  const from = part ? infoOf(md, part.class) : undefined;
  const properties: Record<string, unknown> = {};
  for (const p of propertyRows(to, true)) {
    const v = part?.properties?.[p.name];
    const old = from?.properties.find((x) => x.name === p.name);
    if (NOT_SHOWN.has(p.name) || typeof v !== 'string' || !old) continue;
    // a list of columns becomes the first one where the new type reads one; one column is a list of one
    if (old.type === p.type || p.type?.startsWith('[')) properties[p.name] = v;
    else if (old.type?.startsWith('[') && p.type === 'java.lang.String' && listOf(v).length) properties[p.name] = listOf(v)[0];
  }
  return { class: cls, properties };
}

/** Another chart type, with collectors that give it its data. */
export function changeChart(d: ChartDraft, cls: string, md: DesignerMetadata | undefined): ChartDraft {
  const fits = collectorTypes(md, cls);
  const data = (part: ChartPart | null) => (part && fits.length && !fits.some((x) => x.class === part.class) ? changeType(part, fits[0].class, md) : part);
  return { chart: changeType(d.chart, cls, md), primary: data(d.primary), secondary: infoOf(md, cls)?.secondData ? data(d.secondary) : null };
}

/** What a change of type leaves behind, or leaves to do, that the author may miss. */
export function leftBehind(from: ChartDraft, to: ChartDraft): string[] {
  if (from.chart.class === to.chart.class) return [];
  const out: string[] = [];
  const p = from.chart.properties ?? {};
  if (p.postProcessingScript) out.push("The chart's script isn't kept when its type changes.");
  const map = (p.expressionMap as { $map?: Record<string, unknown> } | undefined)?.$map ?? {};
  if (Object.keys(map).length) out.push(`The formulas on ${Object.keys(map).join(', ')} aren't kept when the chart's type changes.`);
  if (from.primary && to.primary && from.primary.class !== to.primary.class) out.push('This type of chart reads its data another way: check the fields under Data, or the chart may be empty.');
  if (from.secondary && !to.secondary) out.push('This type of chart has one set of data; the second is removed.');
  return out;
}

/** The same content, whatever the order of the properties (one cleared and set again moves to the end). */
const sorted = (v: unknown): unknown => (Array.isArray(v) ? v.map(sorted) : v && typeof v === 'object'
  ? Object.fromEntries(Object.entries(v).sort(([a], [b]) => (a < b ? -1 : 1)).map(([k, x]) => [k, sorted(x)])) : v);
const same = (a: unknown, b: unknown) => JSON.stringify(sorted(a ?? null)) === JSON.stringify(sorted(b ?? null));

/** The draft as one undo step on the element; null when nothing differs. */
export function chartOp(el: DesignerElement, d: ChartDraft): Op | null {
  const was = chartOf(el);
  const ops: Op[] = [];
  if (!same(was?.chart, d.chart)) ops.push({ kind: 'attributeExpression', id: el.id, ns: CORE, name: 'value', value: d.chart });
  for (const side of ['primary', 'secondary'] as const) {
    if (same(was?.[side], d[side])) continue;
    const value = d[side] ? ({ $expression: d[side] } as unknown as DocValue) : undefined;
    ops.push({ kind: 'attribute', id: el.id, ns: CHARTING, name: `${side}-dataset-expression`, value });
  }
  return ops.length === 0 ? null : ops.length === 1 ? ops[0] : { kind: 'batch', ops };
}

/** A font as the engine writes it: SansSerif-bold-12; an empty style (SansSerif--8) is plain. */
export interface FontValue { family: string; bold: boolean; italic: boolean; size: string }
export function fontOf(v: string): FontValue {
  const m = /^(.*)-([a-z]*)-(\d+)$/i.exec(v.trim());
  const style = (m?.[2] ?? '').toLowerCase();
  return { family: m ? m[1] : v.trim(), bold: style.startsWith('bold'), italic: style.endsWith('italic'), size: m?.[3] ?? '' };
}
export function fontText(f: FontValue): string {
  if (!f.family.trim()) return '';
  const style = f.bold && f.italic ? 'bolditalic' : f.bold ? 'bold' : f.italic ? 'italic' : 'plain';
  return `${f.family.trim()}-${style}-${f.size || '10'}`;
}

/** The lengths of time an axis can count in. */
export const PERIODS = ['Millisecond', 'Second', 'Minute', 'Hour', 'Day', 'Week', 'Month', 'Quarter', 'Year'].map((label) => ({ label, value: `org.jfree.data.time.${label}` }));
