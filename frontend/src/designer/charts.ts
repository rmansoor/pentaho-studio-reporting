/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement, DesignerMetadata, DocValue, ExpressionInfo, ExpressionPropertyInfo, ReportField } from './designerApi';
import { elementTypeFor } from './fieldsModel';
import { infoOf, listOf, propertyRows, textArray } from './functions';
import type { Op } from './ops';
import { elementsTexts as tx } from '../i18n/elements';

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
  xybar: ['TimeSeriesCollector', 'XYSeriesCollector', 'IntervalXYSeriesCollector'],
  xyz: ['XYZSeriesCollector'],
  value: ['ValueDataSetCollector'],
};
export const KIND: Record<string, keyof typeof DATA> = {
  AreaChartExpression: 'category', BarChartExpression: 'category', BarLineChartExpression: 'category', LineChartExpression: 'category',
  MultiPieChartExpression: 'category', RadarChartExpression: 'category', WaterfallChartExpressions: 'category',
  PieChartExpression: 'pie', RingChartExpression: 'pie', ThermometerChartExpression: 'value', BubbleChartExpression: 'xyz',
  ExtendedXYLineChartExpression: 'xy', ScatterPlotChartExpression: 'xy', XYAreaChartExpression: 'xy', XYAreaLineChartExpression: 'xy',
  XYBarChartExpression: 'xybar', XYLineChartExpression: 'xy',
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

/** Texts the engine reads only these values of, without saying so in its metadata. */
const POSITIONS = ['top', 'bottom', 'left', 'right'];
const withSuggestions = (p: ExpressionPropertyInfo): ExpressionPropertyInfo => (p.name === 'titlePositionText' && !p.suggestions ? { ...p, suggestions: POSITIONS } : p);

/** A part's properties by the engine's groups; a search looks in labels and names. */
export function partRows(info: ExpressionInfo | undefined, expert: boolean, search = ''): [string, ExpressionPropertyInfo[]][] {
  const q = search.trim().toLowerCase();
  const out = new Map<string, ExpressionPropertyInfo[]>();
  for (const p of propertyRows(info, expert)) {
    if (NOT_SHOWN.has(p.name) || (q && !`${p.label} ${p.name} ${p.group ?? ''}`.toLowerCase().includes(q))) continue;
    const g = p.group ?? 'Other';
    out.set(g, [...(out.get(g) ?? []), withSuggestions(p)]);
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

/** The report's columns a new chart can read: texts (or dates) to name things, numbers to draw. */
export interface ChartFields {
  labels: string[]; numbers: string[]; dates: string[];
  /** CWBA-1442: the names people read ("Rating"), for a new chart's series names; a field is still read by its own name. */
  names?: ReadonlyMap<string, string>;
}

/** Numbers that name a row rather than measure it: YEAR_ID, ORDERNUMBER, ZIPCODE... */
const NAMES_A_ROW = /(^|_|\b)(id|key|year|month|day|quarter|qtr|code|zip)$|(id|number|code)$/i;

export function chartFields(fields: ReportField[], names?: ReadonlyMap<string, string>): ChartFields {
  const columns = fields.filter((f) => f.source === 'table');
  const of = (type: string) => columns.filter((f) => elementTypeFor(f.type) === type).map((f) => f.name);
  const numbers = of('number-field');
  const rows = numbers.filter((n) => NAMES_A_ROW.test(n));
  const dates = of('date-field');
  return { labels: [...of('text-field'), ...dates, ...rows], numbers: [...numbers.filter((n) => !rows.includes(n)), ...rows], dates, ...(names ? { names } : {}) };
}

/** What a collector's fields mean, whatever the collector calls them. */
interface Roles { label?: string; series?: string; values: string[]; x?: string; xEnd?: string; z?: string; time?: string }

function rolesOf(part: ChartPart | null): Roles {
  const p = part?.properties ?? {};
  const first = (name: string) => listOf(p[name])[0];
  switch (part ? short(part.class) : '') {
    case 'PieDataSetCollector': return { label: first('seriesColumn'), values: listOf(p.valueColumn) };
    case 'XYSeriesCollector':
    case 'XYZSeriesCollector': return { series: first('seriesColumn'), x: first('XValueColumn'), z: first('ZValueColumn'), values: listOf(p.YValueColumn) };
    case 'IntervalXYSeriesCollector': return { series: first('seriesColumn'), x: first('XMinValueColumn'), xEnd: first('XMaxValueColumn'), values: listOf(p.YMaxValueColumn) };
    case 'TimeSeriesCollector': return { label: first('timeValueColumn'), time: first('timeValueColumn'), series: first('seriesColumn'), values: listOf(p.valueColumn) };
    default: return { label: first('categoryColumn'), series: first('seriesColumn'), values: listOf(p.valueColumn) };
  }
}

/** The fields a collector needs to draw something, from what an earlier one read, else from the report's columns. */
function fieldsFor(cls: string, r: Roles, f: ChartFields): Record<string, string | undefined> {
  const values = r.values.length ? r.values : f.numbers.slice(0, 1);
  const label = r.label ?? f.labels[0];
  const others = f.numbers.filter((n) => !values.includes(n));
  const x = r.x ?? others[0] ?? values[0];
  // the series' names: a column's, or the value columns' own, as people read them (CWBA-1442)
  const named = (v: string) => f.names?.get(v) ?? v;
  const series = r.series && r.series !== label ? { seriesColumn: r.series } : { seriesName: textArray(values.map(named)) };
  const one = r.series ? { seriesColumn: r.series } : { seriesName: values[0] === undefined ? undefined : named(values[0]) };
  const y = values[0];
  switch (short(cls)) {
    case 'CategorySetDataCollector':
    case 'PivotCategorySetCollector': return { categoryColumn: label, valueColumn: textArray(values), ...series };
    case 'PieDataSetCollector': return { seriesColumn: label, valueColumn: y };
    case 'ValueDataSetCollector': return { valueColumn: y };
    case 'XYSeriesCollector': return { XValueColumn: x, YValueColumn: y, ...one };
    case 'TimeSeriesCollector': return { timeValueColumn: r.time ?? f.dates[0], valueColumn: y, timePeriod: `${PERIOD}Day`, ...one };
    case 'IntervalXYSeriesCollector': return { XMinValueColumn: x, XMaxValueColumn: r.xEnd ?? others.filter((n) => n !== x)[0] ?? y, YMinValueColumn: y, YMaxValueColumn: y, ...one };
    // the engine keeps one bubble for each series name, so each row is a series
    case 'XYZSeriesCollector': return { XValueColumn: x, YValueColumn: y, ZValueColumn: r.z ?? others.filter((n) => n !== x)[0] ?? x, ...(r.series ?? label ? { seriesColumn: r.series ?? label } : one) };
    default: return {};
  }
}

/**
 * What a type needs besides its data to show something. The engine's bubbles have no size, and their legend names every
 * row. Its bars over plain XY data have no width unless they are stacked (one series looks the same either way).
 */
function completed(d: ChartDraft): ChartDraft {
  const properties = { ...d.chart.properties };
  if (short(d.chart.class) === 'BubbleChartExpression') {
    if (!Number(properties.maxBubbleSize)) properties.maxBubbleSize = '30.0';
    properties.showLegend ??= 'false';
  }
  if (short(d.chart.class) === 'XYBarChartExpression' && d.primary && short(d.primary.class) === 'XYSeriesCollector') properties.stacked = 'true';
  // bars and areas are compared by their length: from zero, unless the author says otherwise
  if (/^(Bar|BarLine|Area)ChartExpression$/.test(short(d.chart.class))) properties.rangeIncludesZero ??= 'true';
  return { ...d, chart: { ...d.chart, properties } };
}

/** The collector a type starts with: the first that fits, but time data only when the report has dates. */
function firstCollector(fits: ExpressionInfo[], f: ChartFields): ExpressionInfo | undefined {
  return fits.find((x) => short(x.class) !== 'TimeSeriesCollector' || f.dates.length > 0) ?? fits[0];
}

/** Another collector for a chart's data: what both have stays, and the fields it needs are filled in where they are empty. */
export function changeData(part: ChartPart | null, cls: string, md: DesignerMetadata | undefined, fields: ChartFields): ChartPart {
  if (part?.class === cls) return part;
  const kept = changeType(part, cls, md);
  const properties = { ...kept.properties };
  const needed = fieldsFor(cls, rolesOf(part), fields);
  for (const [name, v] of Object.entries(needed)) if (v && !properties[name]) properties[name] = v;
  // one column can't be both the categories and the series: a pie's slices become the categories
  if (needed.seriesName && properties.seriesColumn === properties.categoryColumn) delete properties.seriesColumn;
  return { class: cls, properties };
}

/** A chart type's data when it has none yet. */
function newData(chart: string, md: DesignerMetadata | undefined, fields: ChartFields): ChartPart | null {
  const type = firstCollector(collectorTypes(md, chart), fields);
  return type ? changeData(null, type.class, md, fields) : null;
}

/** The second plot's data: the next number after the first plot's. */
function newSecond(chart: string, first: ChartPart | null, md: DesignerMetadata | undefined, fields: ChartFields): ChartPart | null {
  const used = rolesOf(first).values;
  const rest = fields.numbers.filter((n) => !used.includes(n));
  return newData(chart, md, { ...fields, numbers: rest.length ? rest : fields.numbers });
}

/** RD-8.2: a new chart of a type, reading the report's columns so that it draws something at once. */
export function newChart(cls: string, md: DesignerMetadata | undefined, fields: ChartFields): ChartDraft {
  const primary = newData(cls, md, fields);
  return completed({ chart: { class: cls, properties: {} }, primary, secondary: infoOf(md, cls)?.secondData ? newSecond(cls, primary, md, fields) : null });
}

/** The type a chart from the palette starts as (the engine's own choice), or the first one offered. */
export function firstType(md: DesignerMetadata | undefined): string | null {
  const types = chartTypes(md);
  return (types.find((x) => short(x.class) === 'BarChartExpression') ?? types[0])?.class ?? null;
}

/** An element with a chart's parts. */
export function withChart(el: DesignerElement, d: ChartDraft): DesignerElement {
  const data = Object.fromEntries((['primary', 'secondary'] as const).flatMap((s) => (d[s] ? [[`${s}-dataset-expression`, { $expression: d[s] } as unknown as DocValue]] : [])));
  return {
    ...el,
    attributes: { ...el.attributes, ...(Object.keys(data).length ? { [CHARTING]: { ...el.attributes[CHARTING], ...data } } : {}) },
    attributeExpressions: { ...el.attributeExpressions, [CORE]: { ...el.attributeExpressions[CORE], value: d.chart } },
  };
}

/** Another chart type, with collectors that give it its data. */
export function changeChart(d: ChartDraft, cls: string, md: DesignerMetadata | undefined, fields: ChartFields): ChartDraft {
  if (d.chart.class === cls) return d;
  const fits = collectorTypes(md, cls);
  const data = (part: ChartPart) => (fits.length && !fits.some((x) => x.class === part.class) ? changeData(part, firstCollector(fits, fields)!.class, md, fields) : part);
  const primary = d.primary ? data(d.primary) : newData(cls, md, fields);
  const secondary = !infoOf(md, cls)?.secondData ? null : d.secondary ? data(d.secondary) : newSecond(cls, primary, md, fields);
  return completed({ chart: changeType(d.chart, cls, md), primary, secondary });
}

/** Another collector for one of the chart's plots. */
export function changeCollector(d: ChartDraft, side: Side, cls: string | null, md: DesignerMetadata | undefined, fields: ChartFields): ChartDraft {
  return completed({ ...d, [side]: cls ? changeData(d[side], cls, md, fields) : null });
}

/** What a change of type leaves behind, or leaves to do, that the author may miss. */
export function leftBehind(from: ChartDraft, to: ChartDraft): string[] {
  if (from.chart.class === to.chart.class) return [];
  const out: string[] = [];
  const p = from.chart.properties ?? {};
  if (p.postProcessingScript) out.push(tx('charts.left.script'));
  const map = (p.expressionMap as { $map?: Record<string, unknown> } | undefined)?.$map ?? {};
  if (Object.keys(map).length) out.push(tx('charts.left.formulas', { names: Object.keys(map).join(', ') }));
  if (from.primary && to.primary && from.primary.class !== to.primary.class) out.push(tx('charts.left.data'));
  if (from.secondary && !to.secondary) out.push(tx('charts.left.second'));
  return out;
}

/** The same content, whatever the order of the properties (one cleared and set again moves to the end). */
const sorted = (v: unknown): unknown => (Array.isArray(v) ? v.map(sorted) : v && typeof v === 'object'
  ? Object.fromEntries(Object.entries(v).sort(([a], [b]) => (a < b ? -1 : 1)).map(([k, x]) => [k, sorted(x)])) : v);
const same = (a: unknown, b: unknown) => JSON.stringify(sorted(a ?? null)) === JSON.stringify(sorted(b ?? null));

const label = (el: DesignerElement) => (el.name && !el.name.startsWith('anonymous') ? tx('charts.theChartNamed', { name: el.name }) : tx('charts.theChart'));

/** The fields a chart reads, for a paste into a report that may not have them. */
export function chartUses(el: DesignerElement): string[] {
  const d = el.type === CHART ? chartOf(el) : null;
  if (!d) return [];
  const read = (part: ChartPart | null) => Object.entries(part?.properties ?? {}).filter(([k]) => /Column$/.test(k)).flatMap(([, v]) => listOf(v));
  const title = d.chart.properties?.titleField;
  return [...new Set([...read(d.primary), ...read(d.secondary), ...(typeof title === 'string' && title ? [title] : [])])];
}

/**
 * RD-8.2: a chart as it can be pasted. A copy is a new chart, so what only its own report may keep is left out, and
 * said: its script, formulas the web can't set (RD-8.4 keeps the others), and a background image that is a file of another report. (The
 * server refuses these in a new chart, whoever sends them.)
 */
export function pasteableChart(el: DesignerElement, sameReport: boolean): { el: DesignerElement; notes: string[] } {
  const chart = el.attributeExpressions[CORE]?.value as ChartPart | undefined;
  if (el.type !== CHART || !chart?.properties) return { el, notes: [] };
  const { postProcessingScript: script, postProcessingLanguage: _language, expressionMap: map, ...properties } = chart.properties;
  const notes: string[] = [];
  if (script) notes.push(tx('charts.pasted.script', { chart: label(el) }));
  // RD-8.4: formulas that may be set on the web come along; others are left out, and said
  const entries = Object.entries((map as FormulaMap | undefined)?.$map ?? {});
  const kept = entries.filter(([k, v]) => keptFormula(k, v));
  const dropped = entries.filter(([k, v]) => !keptFormula(k, v)).map(([k]) => k);
  if (kept.length) properties.expressionMap = { class: 'java.util.LinkedHashMap', $map: Object.fromEntries(kept) };
  if (dropped.length) notes.push(tx('charts.pasted.formulas', { chart: label(el), names: dropped.join(', ') }));
  const image = properties.backgroundImage;
  if (image !== undefined && !sameReport && !(typeof image === 'string' && /^https?:\/\//i.test(image))) {
    delete properties.backgroundImage;
    notes.push(tx('charts.pasted.image', { chart: label(el) }));
  }
  return { el: { ...el, attributeExpressions: { ...el.attributeExpressions, [CORE]: { ...el.attributeExpressions[CORE], value: { ...chart, properties } } } }, notes };
}

/** RD-8.4: the one expression type a chart property is worked out by. */
export const FORMULA_CLASS = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
const FORMULA_DEFAULTS = { active: 'true', dependencyLevel: '0', preserve: 'false' };
type FormulaMap = { class?: string; $map?: Record<string, { $expression?: ChartPart } | null> };
const PLAIN = new Set(['java.lang.String', 'java.lang.Boolean', 'boolean', 'java.lang.Integer', 'int', 'java.lang.Double', 'double', 'java.lang.Float', 'float',
  'java.lang.Long', 'long', 'java.lang.Short', 'short', 'java.lang.Number', 'java.math.BigDecimal', 'java.awt.Color', 'java.awt.Font']);

/** A name no formula may work out: the chart's own plumbing, a script, a formula's text, an image. */
const neverComputed = (name: string) => {
  const n = name.toLowerCase();
  return NOT_SHOWN.has(name) || name === 'name' || n.endsWith('formula') || n.endsWith('script') || n.includes('image');
};

/**
 * RD-8.4: whether a formula may work out this chart property: a plain value (text, a number, yes/no, a colour or font),
 * never a script, an image or other file the server fetches, or a formula's own text. The server checks the same.
 */
export function formulaAllowed(p: ExpressionPropertyInfo): boolean {
  if (neverComputed(p.name)) return false;
  if (p.role && ['formula', 'resource'].includes(p.role.toLowerCase())) return false;
  return !!p.type && PLAIN.has(p.type);
}

/** RD-8.4: the chart's properties worked out by formulas, with their formulas' text. */
export function chartFormulas(chart: ChartPart): Record<string, string> {
  const map = (chart.properties?.expressionMap as FormulaMap | undefined)?.$map ?? {};
  return Object.fromEntries(Object.entries(map).flatMap(([k, v]) => {
    const f = v?.$expression?.properties?.formula;
    return v?.$expression ? [[k, typeof f === 'string' ? f : '']] : [];
  }));
}

/** RD-8.4: the chart with a property's formula set (text) or removed (undefined); other formulas stay as they are. */
export function withChartFormula(chart: ChartPart, property: string, formula: string | undefined): ChartPart {
  const was = chart.properties?.expressionMap as FormulaMap | undefined;
  const map = { ...(was?.$map ?? {}) };
  if (formula === undefined || formula.trim() === '') delete map[property];
  else {
    // the engine's own values, as the document gives them, so a save changes only the formula
    const was = map[property]?.$expression;
    const kept = was?.class === FORMULA_CLASS ? was.properties : FORMULA_DEFAULTS;
    map[property] = { $expression: { class: FORMULA_CLASS, properties: { ...kept, formula } } };
  }
  const properties = { ...(chart.properties ?? {}) };
  if (Object.keys(map).length || was) properties.expressionMap = { class: was?.class ?? 'java.util.LinkedHashMap', $map: map };
  return { ...chart, properties };
}

/** A formula a paste keeps: a formula expression on a property that may have one (the server checks the rest). */
const keptFormula = (name: string, v: { $expression?: ChartPart } | null | undefined) =>
  v?.$expression?.class === FORMULA_CLASS && typeof v.$expression.properties?.formula === 'string' && !neverComputed(name);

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
const PERIOD = 'org.jfree.data.time.';
/** The time periods a time series can count in; the value is the engine's class, the label is shown in the user's language. */
export const PERIODS: { readonly label: string; value: string }[] = (['Millisecond', 'Second', 'Minute', 'Hour', 'Day', 'Week', 'Month', 'Quarter', 'Year'] as const)
  .map((name) => ({ get label() { return tx(`charts.periods.${name}`); }, value: `${PERIOD}${name}` }));
