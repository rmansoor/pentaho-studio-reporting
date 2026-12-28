/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement, DesignerMetadata, DocValue } from './designerApi';
import type { Op } from './ops';
import { propertiesTexts as tx } from '../i18n/properties';
import { styleLabel } from '../i18n/styleNames';

/**
 * The property sheet's model (RD-2.1, CWBA-239): the style keys and attributes of the selected elements' types, from
 * the engine's metadata, with a typed editor each; the selection's value (or that they differ); the value inherited
 * from the bands around; and the operations an edit makes on every selected element (one undo step).
 * The server converts every value to its declared type and refuses what doesn't convert.
 */

export interface StyleInfo {
  name: string;
  label: string;
  group?: string;
  groupOrder?: number;
  order?: number;
  description?: string;
  type?: string | null;
  inheritable?: boolean;
  hidden?: boolean;
  deprecated?: boolean;
  expert?: boolean;
  values?: string[];
  suggestions?: string[];
  wholeNumbers?: boolean;
  notSaved?: string;
}

export interface AttributeInfo extends StyleInfo {
  namespace: string;
  role?: string;
  computed?: boolean;
  restricted?: boolean;
  restrictedReason?: string;
}

export type EditorKind = 'boolean' | 'color' | 'number' | 'length' | 'choice' | 'text' | 'longtext' | 'readonly';

export interface Row {
  kind: 'style' | 'attribute';
  key: string;
  name: string;
  namespace?: string;
  info: StyleInfo | AttributeInfo;
  editor: EditorKind;
  /** Why it can't be changed here, when it can't. */
  readOnly?: string;
  /** RD-8.3: what it shows when only a formula can set it. */
  formulaOnly?: string;
  /** RD-10.3: what a suggestion stands for (a key's default text), shown next to it. */
  suggestionLabels?: Record<string, string>;
}

/**
 * RD-8.3: elements whose values are numbers, or lists of them. Like Report Designer, the sheet takes a formula for
 * them, not typed text (a pie sparkline doesn't draw text).
 */
const COMPUTED_VALUE = new Set(['bar-sparkline', 'line-sparkline', 'pie-sparkline', 'survey-scale']);

const NUMBER_TYPES = new Set(['java.lang.Float', 'java.lang.Double', 'java.lang.Integer', 'java.lang.Short', 'java.lang.Long', 'java.lang.Number', 'java.math.BigDecimal']);
/** Positions and sizes: points, or a percentage of the band (the engine stores a percentage as a negative number). */
export const LENGTHS = new Set(['x', 'y', 'width', 'height', 'min-width', 'min-height', 'max-width', 'max-height']);
const CONTENT_ROLES = new Set(['Content', 'Message']);
const INTERNAL_NS = /\/internal$/;
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

export function editorFor(info: StyleInfo | AttributeInfo, name: string): EditorKind {
  if (info.values?.length) return 'choice';
  const t = info.type ?? '';
  if (t === 'java.lang.Boolean') return 'boolean';
  if (t === 'java.awt.Color') return 'color';
  if (LENGTHS.has(name)) return 'length';
  if (NUMBER_TYPES.has(t)) return 'number';
  // RD-11.1: a table of contents' levels, field names separated by commas
  if (t === '[Ljava.lang.String;' && name === 'group-fields') return 'text';
  if (t === 'java.lang.String' || t === 'java.lang.Object') return 'role' in info && CONTENT_ROLES.has(info.role ?? '') ? 'longtext' : 'text';
  return 'readonly';
}

/** The rows for a selection: the keys every selected type has, in the metadata's groups and order. */
export function rows(md: DesignerMetadata & { styles?: StyleInfo[] }, selected: DesignerElement[], showExpert: boolean): { styles: Row[]; attributes: Row[] } {
  const types = [...new Set(selected.map((e) => e.type))];
  const meta = types.map((t) => md.elements.find((e) => e.name === t) as unknown as { styles?: string[]; attributes?: AttributeInfo[] } | undefined);
  // (entries without a label use their name)
  if (!selected.length || meta.some((m) => !m)) return { styles: [], attributes: [] };
  const styleInfo = new Map((md.styles ?? []).map((s) => [s.name, s]));
  const visible = (i: StyleInfo) => !i.hidden && !i.deprecated && (showExpert || !i.expert);
  const order = (a: Row, b: Row) => (a.info.groupOrder ?? 0) - (b.info.groupOrder ?? 0) || (a.info.group ?? '').localeCompare(b.info.group ?? '') || (a.info.order ?? 0) - (b.info.order ?? 0) || a.name.localeCompare(b.name);

  const common = <T,>(lists: T[][], key: (x: T) => string) => lists[0].filter((x) => lists.every((l) => l.some((y) => key(y) === key(x))));
  const styleNames = common(meta.map((m) => m!.styles ?? []), (s) => s);
  const styles: Row[] = styleNames.flatMap((n) => {
    const info = styleInfo.get(n);
    if (!info || !visible(info)) return [];
    const editor = editorFor(info, n);
    // CWBA-785 R2: a plain name ("Grow to fit content", not "dynamic-height"); the engine's name stays in the tooltip
    return [{ kind: 'style' as const, key: `s:${n}`, name: n, info: { ...info, label: styleLabel(n, info.label) }, editor, readOnly: info.notSaved ?? (editor === 'readonly' ? tx('parse.editedInDesigner') : undefined) }];
  }).sort(order);

  const attrs = common(meta.map((m) => m!.attributes ?? []), (a) => `${a.namespace}|${a.name}`);
  const attributes: Row[] = attrs.flatMap((a): Row[] => {
    if (a.computed && a.namespace === CORE && a.name === 'value' && types.every((t) => COMPUTED_VALUE.has(t))) {
      return [{ kind: 'attribute' as const, key: `a:${a.namespace}|${a.name}`, name: a.name, namespace: a.namespace, info: { ...a, label: a.label ?? a.name }, editor: 'readonly' as const, formulaOnly: tx('parse.formulaOnly') }];
    }
    if (!visible(a) || a.computed || INTERNAL_NS.test(a.namespace) || (a.namespace === CORE && (a.name === 'name' || a.name === 'element-type'))) return [];
    // RD-10.1: the stylesheet and its file are changed with Styles…
    if (a.namespace === CORE && (a.name === 'style-sheet' || a.name === 'style-sheet-reference')) return [];
    const info = { ...a, label: a.label ?? a.name };
    const editor = editorFor(info, a.name);
    return [{
      kind: 'attribute' as const, key: `a:${a.namespace}|${a.name}`, name: a.name, namespace: a.namespace, info, editor,
      readOnly: a.restricted ? a.restrictedReason : editor === 'readonly' ? tx('parse.editedInDesigner') : undefined,
    }];
  }).sort(order);
  return { styles, attributes };
}

export function valueOf(el: DesignerElement, row: Row): DocValue | undefined {
  return row.kind === 'style' ? el.styles[row.name] : el.attributes[row.namespace!]?.[row.name];
}

/** The selection's value: the same in all of them, or mixed. */
export function shared(selected: DesignerElement[], row: Row): { value: DocValue | undefined; mixed: boolean } {
  const vs = selected.map((e) => valueOf(e, row));
  const first = JSON.stringify(vs[0] ?? null);
  return { value: vs[0], mixed: vs.some((v) => JSON.stringify(v ?? null) !== first) };
}

/** The value an inheritable style takes from the nearest band (or the report) around the element that sets it. */
export function inherited(report: DesignerElement, id: string, name: string): { value: DocValue; from: DesignerElement } | null {
  const path: DesignerElement[] = [];
  const walk = (e: DesignerElement): boolean => {
    path.push(e);
    if (e.id === id) return true;
    for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) if (walk(c)) return true;
    path.pop();
    return false;
  };
  if (!walk(report)) return null;
  for (let i = path.length - 2; i >= 0; i--) {
    const v = path[i].styles[name];
    if (v !== undefined) return { value: v, from: path[i] };
  }
  return null;
}

/** A length as the property sheet shows it: points, or "50%" for the engine's -50. */
export function showLength(v: DocValue | undefined): string {
  if (typeof v !== 'string' || v === '') return '';
  const n = Number(v);
  return Number.isFinite(n) && n < 0 ? `${trim(-n)}%` : trim(n);
}

const trim = (n: number) => String(Math.round(n * 1000) / 1000);

/**
 * What an editor's text becomes in the document, or why it can't (the server checks again with the engine's
 * converters). Empty clears the element's own value (it then inherits, or takes the default).
 */
export function parse(row: Row, text: string): { value: string | undefined } | { error: string } {
  const t = text.trim();
  if (t === '') return { value: undefined };
  if (row.kind === 'style' && row.name === 'href-target') {
    const why = linkReason(t);
    if (why) return { error: why };
  }
  switch (row.editor) {
    case 'length': {
      const pct = t.endsWith('%');
      const n = Number(pct ? t.slice(0, -1) : t.replace(/pt$/, ''));
      if (!Number.isFinite(n) || n < 0) return { error: tx('parse.length') };
      if (pct && n > 100) return { error: tx('parse.percentMax') };
      return { value: pct ? String(-n) : String(n) };
    }
    case 'number': {
      const n = Number(t);
      if (!Number.isFinite(n)) return { error: tx('parse.number') };
      const whole = row.info.wholeNumbers || ['java.lang.Integer', 'java.lang.Short', 'java.lang.Long'].includes(row.info.type ?? '');
      if (whole && !Number.isInteger(n)) return { error: tx('parse.wholeNumber') };
      return { value: String(n) };
    }
    case 'color':
      return /^#[0-9a-fA-F]{6}$/.test(t) || /^[a-zA-Z]+$/.test(t) ? { value: t } : { error: tx('parse.colour') };
    case 'boolean':
      return t === 'true' || t === 'false' ? { value: t } : { error: tx('parse.boolean') };
    case 'choice':
      return row.info.values!.includes(t) ? { value: t } : { error: tx('parse.choice', { values: row.info.values!.join(', ') }) };
    default:
      return { value: text };
  }
}

/** The edit on every selected element that has the key (one undo step). */
export function setOps(selected: DesignerElement[], row: Row, value: string | undefined): Op[] {
  return selected
    .filter((e) => !e.readOnly && valueOf(e, row) !== value)
    .map((e): Op => (row.kind === 'style'
      ? { kind: 'style', id: e.id, name: row.name, value }
      : { kind: 'attribute', id: e.id, ns: row.namespace!, name: row.name, value }));
}

/** A colour value as #rrggbb for the colour picker (named colours the engine writes are mapped). */
export function hexOf(v: DocValue | undefined): string {
  if (typeof v !== 'string') return '#000000';
  if (/^#[0-9a-fA-F]{6}$/.test(v)) return v.toLowerCase();
  const named: Record<string, string> = { black: '#000000', white: '#ffffff', red: '#ff0000', green: '#00ff00', blue: '#0000ff', yellow: '#ffff00', gray: '#808080', grey: '#808080', lightgray: '#c0c0c0', darkgray: '#404040', orange: '#ffc800', pink: '#ffafaf', cyan: '#00ffff', magenta: '#ff00ff' };
  return named[v.toLowerCase()] ?? '#000000';
}

/**
 * Link targets (review of #49), as the server checks them (LinkTargets): http, https and mailto addresses, paths and
 * #anchors; never javascript:, vbscript:, data:, file: or other schemes, however they are written.
 */
export function linkReason(target: string): string | null {
  let s = target;
  for (let i = 0; i < 3 && s.includes('&'); i++) {
    const before = s;
    s = s.replace(/&#(?:[xX]([0-9a-fA-F]+)|([0-9]+));?/g, (_m, h: string | undefined, d: string | undefined) => {
      const cp = h ? parseInt(h, 16) : parseInt(d!, 10);
      return cp > 0 && cp <= 0x10ffff ? String.fromCodePoint(cp) : '';
    }).replace(/&amp;/gi, '&').replace(/&(colon|tab|newline|nbsp|lpar|rpar|sol|period|comma);?/gi, (_m, n: string) =>
      ({ colon: ':', tab: '\t', newline: '\n', lpar: '(', rpar: ')', sol: '/', period: '.', comma: ',' } as Record<string, string>)[n.toLowerCase()] ?? ' ');
    if (s === before) break;
  }
  // eslint-disable-next-line no-control-regex
  const plain = s.replace(/[\u0000-\u0020\u007f-\u009f\u00ad\u200b-\u200f\u2028\u2029\u2060-\u2064\ufeff\s]/g, '');
  const m = /^([a-zA-Z][a-zA-Z0-9+.-]*):/.exec(plain);
  if (!m || ['http', 'https', 'mailto'].includes(m[1].toLowerCase())) return null;
  return tx('parse.link', { scheme: m[1].toLowerCase() });
}
