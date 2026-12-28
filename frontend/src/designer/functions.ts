/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerMetadata, ExpressionInfo, ExpressionPropertyInfo, ReportFunction } from './designerApi';
import { newId } from './ops';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * RD-5.2 (CWBA-255): the function editor's model. The engine's metadata says which expression types there are and
 * what each one's properties are; the editor shows each property with an editor for its role and type.
 */

/** The types offered for a new function: the engine's visible ones, grouped, those that run code marked. */
export function offered(md: DesignerMetadata | undefined): ExpressionInfo[] {
  return (md?.expressions ?? [])
    .filter((x) => !x.hidden && !x.deprecated)
    .sort((a, b) => (a.group ?? '').localeCompare(b.group ?? '') || a.label.localeCompare(b.label));
}

export function infoOf(md: DesignerMetadata | undefined, cls: string): ExpressionInfo | undefined {
  return md?.expressions?.find((x) => x.class === cls);
}

export type PropertyEditor = 'field' | 'fields' | 'texts' | 'colors' | 'color' | 'font' | 'period' | 'group' | 'formula' | 'boolean' | 'choice' | 'number' | 'text' | 'readonly';

const NUMBERS = new Set(['java.lang.Integer', 'int', 'java.lang.Long', 'long', 'java.lang.Double', 'double', 'java.lang.Float', 'float', 'java.math.BigDecimal', 'java.lang.Number', 'java.lang.Short', 'short']);
const TEXT_ARRAY = '[Ljava.lang.String;';

/** How a property is edited, from its role, type and current value. */
export function editorOf(p: ExpressionPropertyInfo, value: unknown): PropertyEditor {
  if (value !== undefined && value !== null && typeof value !== 'string' && !isTextArray(value)) return 'readonly';
  // a list of fields to read (the column functions call theirs "field"), colours, or other texts such as series names
  if (p.type === TEXT_ARRAY) return p.format === 'color' ? 'colors' : p.role === 'Field' || p.name === 'field' ? 'fields' : 'texts';
  if (p.format) return p.format;
  if (p.type === 'java.lang.Class' && /TimePeriod$/i.test(p.name)) return 'period';
  if (p.role === 'Formula') return 'formula';
  if (p.role === 'Group') return 'group';
  if (p.role === 'Field' && p.type === 'java.lang.String') return 'field';
  if (p.type === 'java.lang.Boolean' || p.type === 'boolean') return 'boolean';
  if (p.values?.length) return 'choice';
  if (p.type && NUMBERS.has(p.type)) return 'number';
  if (p.type === 'java.lang.String' || p.type === 'java.lang.Object' || p.type === 'java.lang.Class') return 'text';
  return typeof value === 'string' ? 'text' : 'readonly';
}

function isTextArray(v: unknown): v is { $array: unknown[]; of?: string } {
  return !!v && typeof v === 'object' && Array.isArray((v as { $array?: unknown }).$array) && (v as { $array: unknown[] }).$array.every((x) => typeof x === 'string');
}

/** The properties the editor shows: the visible ones, expert ones on request; never the name (edited apart). */
export function propertyRows(info: ExpressionInfo | undefined, showExpert: boolean): ExpressionPropertyInfo[] {
  return (info?.properties ?? [])
    .filter((p) => p.name !== 'name' && p.name !== 'dependencyLevel' && !p.hidden && !p.deprecated && !p.computed && (showExpert || !p.expert))
    .sort((a, b) => Number(b.mandatory) - Number(a.mandatory) || a.label.localeCompare(b.label));
}

/** A list property's values as text items: from the engine's text (a,"b, c") or a list. `places` keeps empty items, where an item's place counts. */
export function listOf(v: unknown, places = false): string[] {
  if (isTextArray(v)) return v.$array as string[];
  if (typeof v !== 'string' || !v) return [];
  return [...v.matchAll(/(?:^|,)(?:"((?:[^"]|"")*)"|([^,]*))/g)].map((m) => (m[1] !== undefined ? m[1].replace(/""/g, '"') : m[2])).filter((x) => places || x !== '');
}

export function withProperty(f: ReportFunction, name: string, value: unknown): ReportFunction {
  const properties = { ...(f.properties ?? {}) };
  if (value === undefined || value === '' || (isTextArray(value) && value.$array.length === 0)) delete properties[name];
  else properties[name] = value;
  return { ...f, properties };
}

/** Items as the engine writes a list: separated by commas, quoted where an item has a comma, a quote or a line break. */
export function textArray(items: string[]): string {
  return items.map((x) => (/[",\n]/.test(x) ? `"${x.replace(/"/g, '""')}"` : x)).join(',');
}

/** A new function of a type, named after it and unique among the names taken. */
export function newFunction(info: ExpressionInfo, taken: string[]): ReportFunction {
  const base = info.label.replace(/[^A-Za-z0-9]+/g, ' ').trim().split(' ').slice(0, 3).join('') || 'Function';
  let n = 1;
  while (taken.includes(`${base}${n}`)) n++;
  return { id: newId(), class: info.class, name: `${base}${n}`, properties: {} };
}

/** Whether a function can be edited here: not a type that runs code, and every value one the web can express. */
export function lockedReason(f: ReportFunction, info: ExpressionInfo | undefined): string | null {
  if (!info) return t('functions.notOffered', { type: f.class.split('.').pop() });
  if (info.restricted) return info.restrictedReason ?? t('functions.runsCodeReason');
  if (f.properties && '$opaque' in f.properties) return t('functions.opaque');
  return null;
}

/** What's wrong with the list, or null: every function named, no name twice, mandatory values set. */
export function functionsReason(list: ReportFunction[], md: DesignerMetadata | undefined): string | null {
  const seen = new Set<string>();
  for (const f of list) {
    const name = (f.name ?? '').trim();
    if (!name) return t('functions.needsName');
    if (seen.has(name)) return t('functions.twice', { name });
    seen.add(name);
    const info = infoOf(md, f.class);
    if (lockedReason(f, info)) continue;
    for (const p of propertyRows(info, true)) {
      const v = f.properties?.[p.name];
      if (p.mandatory && (v === undefined || v === '' || (isTextArray(v) && v.$array.length === 0))) return t('functions.needs', { name, label: p.label });
    }
  }
  return null;
}
