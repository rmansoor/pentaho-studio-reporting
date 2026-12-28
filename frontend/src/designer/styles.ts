/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerMetadata, DocValue } from './designerApi';
import { editorFor, parse, type Row, type StyleInfo } from './properties';
import { isStyleFile, STYLE_FILE, cleanName, type BundleFile } from './resources';
import { propertiesTexts as tx } from '../i18n/properties';

/**
 * The report's stylesheet (RD-10.1, CWBA-267), as Report Designer's style definition editor: rules that give every
 * element a selector matches the rule's styles. A selector names an element type (label), a style class (.header1, an
 * element's style-class attribute), an attribute (text-field[field="NAME"]) or the bands around (report-header label);
 * several are separated by commas. The report has its own rules and can also use a style file (.prptstyle) it holds.
 * The server reads selectors with the engine's parser and refuses what it can't read (StyleSheets).
 */
export interface StyleRule {
  /** The rule's position as stored; a new rule has none. */
  id?: string;
  selectors: string;
  styles: Record<string, DocValue>;
  /** Why the rule can't be edited here, when it can't. */
  readOnly?: string;
}

export interface StyleSheet {
  rules: StyleRule[];
  /** The style file the report also uses, or null. */
  reference: string | null;
  /** The reference names something outside the report: kept as it is, not loaded by the web designer. */
  referenceKept?: boolean;
  /** Several files, which only Report Designer changes. */
  referenceFixed?: boolean;
}

/** {element id: {style key: {value, rule}}}: the styles each element gets from the rules, with the winning rule. */
export type Ruled = Record<string, Record<string, { value: DocValue; rule: string }>>;

export const EMPTY: StyleSheet = { rules: [], reference: null };
export const MAX_RULES = 500;
export const MAX_SELECTOR = 1000;

export const sheetOf = (doc: DesignerDocument): StyleSheet => (doc.whole ?? doc).stylesheet ?? EMPTY;
export const styleFiles = (doc: DesignerDocument): BundleFile[] => ((doc.whole ?? doc).resources ?? []).filter(isStyleFile);

/** What a selector is missing, before the server reads it: empty, too long, or brackets and quotes left open. */
export function selectorProblem(text: string): string | null {
  const t = text.trim();
  if (!t) return tx('styles.needsSelector');
  if (t.length > MAX_SELECTOR) return tx('styles.selectorMax', { max: MAX_SELECTOR });
  let depth = 0;
  let quote: string | null = null;
  for (const c of t) {
    if (quote) {
      if (c === quote) quote = null;
    } else if (c === '"' || c === "'") quote = c;
    else if (c === '[' || c === '(') depth++;
    else if (c === ']' || c === ')') depth--;
    if (depth < 0) break;
  }
  if (quote || depth !== 0) return tx('styles.leftOpen');
  if (t.split(',').some((p) => !p.trim())) return tx('styles.emptyPart');
  return null;
}

/** The style classes the rules name (.header1 gives header1), for an element's style-class picker. */
export function classNames(sheets: StyleRule[][]): string[] {
  const out = new Set<string>();
  for (const rules of sheets) for (const r of rules) for (const m of r.selectors.matchAll(/\.([A-Za-z_][\w-]*)/g)) out.add(m[1]);
  return [...out].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
}

/** Every rule the report uses: its own, then its style file's. */
export function allRules(doc: DesignerDocument): StyleRule[][] {
  const sheet = sheetOf(doc);
  const file = styleFiles(doc).find((f) => f.path === sheet.reference);
  return [sheet.rules, file?.rules ?? []];
}

/** The style keys a rule can set, in the metadata's groups and order, each with its editor. */
export function styleRows(md: DesignerMetadata & { styles?: StyleInfo[] }): Row[] {
  return (md.styles ?? [])
    .filter((i) => !i.hidden && !i.deprecated && !i.notSaved)
    .map((info) => ({ kind: 'style' as const, key: `s:${info.name}`, name: info.name, info, editor: editorFor(info, info.name) }))
    .filter((r) => r.editor !== 'readonly')
    .sort((a, b) => (a.info.groupOrder ?? 0) - (b.info.groupOrder ?? 0) || (a.info.group ?? '').localeCompare(b.info.group ?? '')
      || (a.info.order ?? 0) - (b.info.order ?? 0) || a.name.localeCompare(b.name));
}

/** A rule's style set from an editor's text (empty removes it), or why the text isn't a value. */
export function setStyle(rule: StyleRule, row: Row, text: string): StyleRule | { error: string } {
  const r = parse(row, text);
  if ('error' in r) return { error: tx('common.labelError', { label: row.info.label, error: r.error }) };
  const styles = { ...rule.styles };
  if (r.value === undefined) delete styles[row.name];
  else styles[row.name] = r.value;
  return { ...rule, styles };
}

/** The rules with one changed, added (at the end) or removed; moved up or down by one. */
export function withRule(rules: StyleRule[], index: number, rule: StyleRule | null): StyleRule[] {
  if (index >= rules.length) return rule ? [...rules, rule] : rules;
  return rule ? rules.map((r, i) => (i === index ? rule : r)) : rules.filter((_, i) => i !== index);
}

export function moved(rules: StyleRule[], index: number, by: -1 | 1): StyleRule[] {
  const to = index + by;
  if (to < 0 || to >= rules.length) return rules;
  const out = [...rules];
  [out[index], out[to]] = [out[to], out[index]];
  return out;
}

/** A new, empty style file the report holds, or why the name can't be one. */
export function newStyleFile(files: BundleFile[], name: string): BundleFile | { error: string } {
  const n = name.trim();
  if (!n) return { error: tx('styles.nameFile') };
  const path = cleanName(n.toLowerCase().endsWith(STYLE_FILE) ? n : n + STYLE_FILE);
  if (files.some((f) => f.path === path)) return { error: tx('styles.fileExists', { path }) };
  return { path, mimeType: 'text/xml', size: -1, rules: [] };
}

/** The value a rule gives an element for a style the element doesn't set, with the rule's selector; null when none does. */
export function ruledValue(ruled: Ruled | undefined, id: string, name: string): { value: DocValue; rule: string } | null {
  return ruled?.[id]?.[name] ?? null;
}
