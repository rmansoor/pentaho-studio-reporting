import type { ReportParameter } from './designerApi';

/**
 * The parameter editor's model (RD-4.1, CWBA-251): plain and list parameters, their types, display types and core
 * attributes, checked as the server checks them (ParameterSources); the server converts every default value to the
 * parameter's type and keeps attributes the editor doesn't offer.
 */
export const CORE = 'http://reporting.pentaho.org/namespaces/engine/parameter-attributes/core';
export const PLAIN = 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter';
export const LIST = 'org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter';

export const VALUE_TYPES: [string, string][] = [
  ['java.lang.String', 'Text'], ['java.lang.Integer', 'Whole number'], ['java.lang.Long', 'Long whole number'], ['java.lang.Short', 'Short whole number'],
  ['java.lang.Double', 'Decimal'], ['java.lang.Float', 'Float'], ['java.math.BigDecimal', 'Exact decimal'], ['java.lang.Number', 'Number'],
  ['java.lang.Boolean', 'True/false'], ['java.util.Date', 'Date'], ['java.sql.Date', 'Date (SQL)'], ['java.sql.Timestamp', 'Timestamp'], ['java.lang.Object', 'Any'],
];
export const RENDER_TYPES: [string, string][] = [
  ['dropdown', 'Drop down'], ['list', 'Single/multi list'], ['radio', 'Radio buttons'], ['checkbox', 'Check boxes'], ['togglebutton', 'Toggle buttons'],
  ['textbox', 'Text box'], ['datepicker', 'Date picker'], ['multi-line', 'Multi-line text'],
];

/** The element type of a value type ([Ljava.lang.String; → java.lang.String), and whether it is an array. */
export function elementType(valueType: string | null | undefined): { type: string; multi: boolean } {
  const v = valueType ?? 'java.lang.String';
  const m = /^\[L(.+);$/.exec(v);
  return m ? { type: m[1], multi: true } : { type: v, multi: false };
}
export const arrayType = (type: string) => `[L${type};`;

export const attr = (p: ReportParameter, name: string): string | null => p.attributes?.[CORE]?.[name] ?? null;

/** A copy with a core attribute set (null removes it). */
export function withAttr(p: ReportParameter, name: string, value: string | null | undefined): ReportParameter {
  const core = { ...(p.attributes?.[CORE] ?? {}) };
  if (value === null || value === undefined || value === '') delete core[name];
  else core[name] = value;
  return { ...p, attributes: { ...(p.attributes ?? {}), [CORE]: core } };
}

/** The default values as the editor shows them: one per line for a multi-value parameter. */
export function defaultText(p: ReportParameter): string {
  const d = p.defaultValue;
  if (d === null || d === undefined) return '';
  if (typeof d === 'string') return d;
  return d.$array.map((x) => x ?? '').join('\n');
}

/** The default value the document takes from the editor's text. */
export function defaultFrom(text: string, multi: boolean): ReportParameter['defaultValue'] {
  if (!text.trim()) return null;
  return multi ? { $array: text.split('\n').map((s) => s.trim()).filter(Boolean) } : text;
}

// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f]/;

/** Why the parameter list can't be applied (the first problem), or null. */
export function parametersReason(ps: ReportParameter[], queries: string[]): string | null {
  const names = ps.map((p) => p.name);
  for (const [i, p] of ps.entries()) {
    if (!p.name.trim() || p.name.length > 200 || CONTROL.test(p.name)) return `Parameter ${i + 1} needs a name`;
    if (names.indexOf(p.name) !== i) return `Two parameters are named ${p.name}`;
    if (![PLAIN, LIST].includes(p.class)) continue; // kept as it is
    const { type, multi } = elementType(p.valueType);
    if (!VALUE_TYPES.some(([v]) => v === type)) return `${p.name}: choose a value type`;
    if (p.class === LIST) {
      if (!p.query || !queries.includes(p.query)) return `${p.name}: choose the query its values come from`;
      if (!p.keyColumn?.trim()) return `${p.name}: choose the value column`;
      if (!!p.multiSelect !== multi) return `${p.name}: a multi-value parameter takes several values`;
    }
    const label = attr(p, 'label');
    if (label && (label.length > 500 || CONTROL.test(label))) return `${p.name}: the label is at most 500 characters on one line`;
    for (const f of ['default-value-formula', 'post-processor-formula']) {
      if (/\b(SINGLEVALUEQUERY|MULTIVALUEQUERY)\s*\(/i.test(attr(p, f) ?? '')) return `${p.name}: formulas can't run data source queries (SINGLEVALUEQUERY, MULTIVALUEQUERY)`;
    }
    const items = attr(p, 'parameter-visible-items');
    if (items && !(/^\d+$/.test(items) && +items >= 1 && +items <= 1000)) return `${p.name}: visible items is a number from 1 to 1000`;
  }
  return null;
}

export function newParameter(kind: 'plain' | 'list', taken: string[], query?: string): ReportParameter {
  let n = 1;
  while (taken.includes(`Parameter${n}`)) n++;
  const base: ReportParameter = { name: `Parameter${n}`, class: kind === 'plain' ? PLAIN : LIST, valueType: 'java.lang.String', mandatory: false, attributes: { [CORE]: { label: `Parameter ${n}`, 'parameter-render-type': kind === 'plain' ? 'textbox' : 'dropdown' } } };
  return kind === 'plain' ? base : { ...base, query: query ?? '', keyColumn: '', textColumn: '', multiSelect: false, strict: true };
}
