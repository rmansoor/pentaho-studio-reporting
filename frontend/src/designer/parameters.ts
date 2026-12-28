/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { CONTROL_LABEL } from '@studio/common/report/ParameterFields';
import type { ReportParameter } from './designerApi';
import { elementsTexts as t } from '../i18n/elements';

/**
 * The parameter editor's model (RD-4.1, CWBA-251): plain and list parameters, their types, display types and core
 * attributes, checked as the server checks them (ParameterSources); the server converts every default value to the
 * parameter's type and keeps attributes the editor doesn't offer.
 */
export const CORE = 'http://reporting.pentaho.org/namespaces/engine/parameter-attributes/core';
export const PLAIN = 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter';
export const LIST = 'org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter';

/** The value types the editor offers: the class sent to the server, and the key of its name (t(`parameters.types.${key}`)). */
export const VALUE_TYPES = [
  ['java.lang.String', 'text'], ['java.lang.Integer', 'integer'], ['java.lang.Long', 'long'], ['java.lang.Short', 'short'],
  ['java.lang.Double', 'double'], ['java.lang.Float', 'float'], ['java.math.BigDecimal', 'bigDecimal'], ['java.lang.Number', 'number'],
  ['java.lang.Boolean', 'boolean'], ['java.util.Date', 'date'], ['java.sql.Date', 'sqlDate'], ['java.sql.Timestamp', 'timestamp'], ['java.lang.Object', 'any'],
] as const;
/** The engine's names for the controls, in the words both report editors use. */
export const RENDER_TYPES: [string, string][] = ([
  ['dropdown', 'dropdown'], ['list', 'list'], ['radio', 'radio'], ['checkbox', 'checkbox'], ['togglebutton', 'buttons'], ['textbox', 'text'], ['datepicker', 'date'], ['multi-line', 'textarea'],
] as const).map(([type, control]) => [type, CONTROL_LABEL[control]]);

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

/** The default values themselves: one for a single-value parameter, any number for a multi-value one. */
export function defaultValues(p: ReportParameter): (string | null)[] {
  const d = p.defaultValue;
  if (d === null || d === undefined) return [];
  return typeof d === 'string' ? [d] : d.$array;
}

/** A value on a line of its own: a line break inside it and an empty value are shown as signs. */
const shown = (v: string | null) => (v === null || !v.trim() ? '(empty)' : v.replace(/\r\n|\r|\n/g, '\u23ce'));

/** The default values as the editor shows them: one per line for a multi-value parameter. */
export function defaultText(p: ReportParameter): string {
  if (typeof p.defaultValue === 'string') return p.defaultValue;
  return defaultValues(p).map(shown).join('\n');
}

/** A single default value as the document takes it. */
export const defaultFrom = (text: string): ReportParameter['defaultValue'] => (text.trim() ? text : null);

/**
 * Several default values from the editor's lines. A line that shows one of the values before the edit stays exactly that value
 * (with its spaces, line breaks or emptiness); any other line is a new value, without the spaces around it.
 */
export function defaultsFrom(text: string, before: (string | null)[]): ReportParameter['defaultValue'] {
  const left = [...before];
  const values: (string | null)[] = [];
  for (const line of text.split('\n')) {
    const i = left.findIndex((v) => shown(v) === line);
    if (i >= 0) values.push(...left.splice(i, 1));
    else if (line.trim()) values.push(line.trim());
  }
  return values.length ? { $array: values } : null;
}

// eslint-disable-next-line no-control-regex
const CONTROL = /[\u0000-\u001f\u007f]/;

/** Why the parameter list can't be applied (the first problem), or null. */
export function parametersReason(ps: ReportParameter[], queries: string[]): string | null {
  const names = ps.map((p) => p.name);
  for (const [i, p] of ps.entries()) {
    if (!p.name.trim() || p.name.length > 200 || CONTROL.test(p.name)) return t('parameters.reasons.name', { n: i + 1 });
    if (names.indexOf(p.name) !== i) return t('parameters.reasons.twice', { name: p.name });
    if (![PLAIN, LIST].includes(p.class)) continue; // kept as it is
    const { type, multi } = elementType(p.valueType);
    if (!VALUE_TYPES.some(([v]) => v === type)) return t('parameters.reasons.type', { name: p.name });
    if (p.class === LIST) {
      if (!p.query || !queries.includes(p.query)) return t('parameters.reasons.query', { name: p.name });
      if (!p.keyColumn?.trim()) return t('parameters.reasons.column', { name: p.name });
      if (!!p.multiSelect !== multi) return t('parameters.reasons.multi', { name: p.name });
    }
    const label = attr(p, 'label');
    if (label && (label.length > 500 || CONTROL.test(label))) return t('parameters.reasons.label', { name: p.name });
    for (const f of ['default-value-formula', 'post-processor-formula']) {
      if (/\b(SINGLEVALUEQUERY|MULTIVALUEQUERY)\s*\(/i.test(attr(p, f) ?? '')) return t('parameters.reasons.formula', { name: p.name });
    }
    const items = attr(p, 'parameter-visible-items');
    if (items && !(/^\d+$/.test(items) && +items >= 1 && +items <= 1000)) return t('parameters.reasons.items', { name: p.name });
  }
  return null;
}

export function newParameter(kind: 'plain' | 'list', taken: string[], query?: string): ReportParameter {
  let n = 1;
  while (taken.includes(`Parameter${n}`)) n++;
  const base: ReportParameter = { name: `Parameter${n}`, class: kind === 'plain' ? PLAIN : LIST, valueType: 'java.lang.String', mandatory: false, attributes: { [CORE]: { label: `Parameter ${n}`, 'parameter-render-type': kind === 'plain' ? 'textbox' : 'dropdown' } } };
  return kind === 'plain' ? base : { ...base, query: query ?? '', keyColumn: '', textColumn: '', multiSelect: false, strict: true };
}
