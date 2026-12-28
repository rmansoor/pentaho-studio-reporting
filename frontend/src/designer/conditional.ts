/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { CompiledRules, ConditionalRule, DesignerElement, RuleStyle } from './designerApi';
import type { Op } from './ops';
import { pathTo } from './structure';
import { isSubReport } from './subreports';
import { propertiesTexts as t } from '../i18n/properties';

/** Conditional formatting in the designer (RD-2.5): the groups a rule can be evaluated per, and applying compiled rules. */
export interface ScopeOption { group: string | null; label: string; fields: string[] }

/**
 * Whole report, or one of the named groups around the element (their fields, outermost first), as the engine's
 * per-group totals take a group name.
 */
export function scopes(report: DesignerElement, id: string): ScopeOption[] {
  const out: ScopeOption[] = [{ group: null, label: t('conditional.wholeReport'), fields: [] }];
  const fields: string[] = [];
  for (const e of pathTo(report, id)) {
    if (e.type === 'relational-group') {
      fields.push(...(e.fields ?? []));
      if (e.name) out.push({ group: e.name, label: t('conditional.eachGroup', { fields: (e.fields ?? []).join(', ') || e.name }), fields: [...fields] });
    }
  }
  return out;
}

/**
 * The rules an element's formulas were compiled from (CWBA-431), kept beside them in a studio attribute: a compiled
 * top/bottom rule holds only today's cut-offs, so its formula can't say what the rule was. The formula stays as compiled.
 */
export const RULES_NS = 'http://studio.pentaho.org/namespaces/conditional-formatting/1.0';
export const RULES_ATTR = 'rules';
interface Described { v: 1; rules: ConditionalRule[]; group: string | null; formulas: string[]; stamp: string }

/** A short check over the formulas the rules wrote: edited elsewhere (Report Designer, by hand), the description is stale. */
function stamp(formulas: [string, string][]): string {
  let h = 0x811c9dc5;
  for (const ch of formulas.map(([k, v]) => `${k}=${v}`).join('\n')) h = Math.imul(h ^ ch.charCodeAt(0), 0x01000193) >>> 0;
  return h.toString(16).padStart(8, '0');
}

/** The formulas on the element, by the names the rules use: styles, and format-string for the arrows. */
function formulasOn(el: DesignerElement, names: string[]): [string, string][] {
  return names.map((n) => [n, formulaOf(n === 'format-string' ? el.attributeExpressions[CORE]?.['format-string'] : el.styleExpressions[n])]);
}

function described(el: DesignerElement): Described | null {
  const text = el.attributes[RULES_NS]?.[RULES_ATTR];
  if (typeof text !== 'string') return null;
  try {
    const d = JSON.parse(text) as Described;
    if (d?.v !== 1 || !Array.isArray(d.rules) || !Array.isArray(d.formulas)) return null;
    return stamp(formulasOn(el, d.formulas)) === d.stamp ? d : null;
  } catch {
    return null;
  }
}

/**
 * The operations that put compiled rules on an element: its style and attribute formulas, the report's new functions,
 * and the rules they were compiled from (`rules`, with the group they were compiled for).
 */
export function applyOps(report: DesignerElement, el: DesignerElement, c: CompiledRules, rules?: { rules: ConditionalRule[]; group: string | null }): Op[] {
  const ops: Op[] = [];
  // CWBA-431: what earlier rules set and these don't; a formula the dialog couldn't show as rules stays
  const { unread } = appliedRules(report, el);
  for (const name of Object.keys(el.styleExpressions)) {
    if (!c.styleExpressions[name] && STYLES.has(name) && !unread.includes(name)) ops.push({ kind: 'styleExpression', id: el.id, name, value: undefined });
  }
  if (!c.attributeExpressions[CORE]?.['format-string'] && arrows(formulaOf(el.attributeExpressions[CORE]?.['format-string']), fieldOf(el))) {
    ops.push({ kind: 'attributeExpression', id: el.id, ns: CORE, name: 'format-string', value: undefined });
  }
  for (const [name, value] of Object.entries(c.styleExpressions)) ops.push({ kind: 'styleExpression', id: el.id, name, value });
  for (const [ns, list] of Object.entries(c.attributeExpressions)) {
    for (const [name, value] of Object.entries(list)) ops.push({ kind: 'attributeExpression', id: el.id, ns, name, value });
  }
  if (rules) {
    const formulas: [string, string][] = [
      ...Object.entries(c.styleExpressions).map(([k, v]) => [k, v.properties.formula] as [string, string]),
      ...(c.attributeExpressions[CORE]?.['format-string'] ? [['format-string', c.attributeExpressions[CORE]['format-string'].properties.formula] as [string, string]] : []),
    ];
    const d: Described = { v: 1, rules: rules.rules, group: rules.group, formulas: formulas.map(([k]) => k), stamp: stamp(formulas) };
    const value = rules.rules.length ? JSON.stringify(d) : undefined;
    if (value !== el.attributes[RULES_NS]?.[RULES_ATTR]) ops.push({ kind: 'attribute', id: el.id, ns: RULES_NS, name: RULES_ATTR, value });
  }
  const have = new Set(((report as unknown as { expressions?: { name?: string }[] }).expressions ?? []).map((x) => x.name));
  // RD-6.1: in a sub-report's tab, its own functions
  for (const f of c.functions) if (!have.has(f.name)) ops.push({ kind: 'addFunction', expression: f, ...(isSubReport(report) ? { report: report.id } : {}) });
  return ops;
}

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
/** The styles that rules set, as the engine names them. */
const STYLES = new Map<string, keyof RuleStyle>([['paint', 'color'], ['background-color', 'background'], ['font-bold', 'bold'], ['font-italic', 'italic']]);

const formulaOf = (x: unknown) => String((x as { properties?: { formula?: unknown } } | null | undefined)?.properties?.formula ?? '');
const fieldOf = (el: DesignerElement) => String(el.attributes[CORE]?.field ?? '');
const arrows = (formula: string, field: string) => formula.startsWith(`=IF(NOT(ISNUMBER([${field}]));`) && formula.includes('[studio_cf_');

/** IF(a;b;c) as [a, b, c], or null: split at its own semicolons, not those inside texts or other calls. */
function ifParts(text: string): string[] | null {
  if (!text.startsWith('IF(')) return null;
  const parts: string[] = [];
  let depth = 0;
  let from = 3;
  let quoted = false;
  let field = false;
  for (let i = 3; i < text.length; i++) {
    const ch = text[i];
    if (quoted) { if (ch === '"') quoted = false; continue; }
    if (field) { if (ch === ']') field = false; continue; }
    if (ch === '"') quoted = true;
    else if (ch === '[') field = true;
    else if (ch === '(') depth++;
    else if (ch === ')' && depth > 0) depth--;
    else if (ch === ')' || (ch === ';' && depth === 0)) {
      parts.push(text.slice(from, i));
      from = i + 1;
      if (ch === ')') return parts.length === 3 && i === text.length - 1 ? parts : null;
    }
  }
  return null;
}

const COMPARE: Record<string, Extract<ConditionalRule, { kind: 'value' }>['op']> = { '>': 'GT', '>=': 'GTE', '<': 'LT', '<=': 'LTE', '=': 'EQ', '<>': 'NEQ' };
const NUMBER = '(-?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?)';

/** A value rule's comparison, or null (a top/bottom rule per group has its groups' cut-offs, not the number it was made with). */
function comparison(cond: string, field: string): { op: Extract<ConditionalRule, { kind: 'value' }>['op']; values: number[] } | null {
  const f = `[${field}]`;
  const start = `AND(ISNUMBER(${f});`;
  if (!cond.startsWith(start) || !cond.endsWith(')')) return null;
  const cmp = cond.slice(start.length, -1).split(f).join('#');
  const one = cmp.match(new RegExp(`^#(>=|<=|<>|>|<|=)${NUMBER}$`));
  if (one) return { op: COMPARE[one[1]], values: [Number(one[2])] };
  const two = cmp.match(new RegExp(`^AND\\(#>=${NUMBER};#<=${NUMBER}\\)$`));
  return two ? { op: 'BETWEEN', values: [Number(two[1]), Number(two[2])] } : null;
}

/** What a field's rules were, read from the formulas that they were compiled to (CWBA-431). */
export interface AppliedRules {
  rules: ConditionalRule[];
  /** The group the scale and the arrows compare within (null: the whole report); undefined when no rule says. */
  group?: string | null;
  /** Formulas that applying replaces and that aren't shown as rules: top/bottom per group, or written by hand. */
  unread: string[];
}

export function appliedRules(report: DesignerElement, el: DesignerElement): AppliedRules {
  // the rules as they were applied, while their formulas are unchanged; else read from the formulas (older files)
  const d = described(el);
  if (d) {
    const others = [...STYLES.keys()].filter((n) => !d.formulas.includes(n) && formulaOf(el.styleExpressions[n]));
    return { rules: d.rules, unread: others, group: d.group };
  }
  const field = fieldOf(el);
  const rules: { cond: string; rule: Extract<ConditionalRule, { kind: 'value' }> }[] = [];
  const extra: ConditionalRule[] = [];
  const unread: string[] = [];
  for (const [name, key] of STYLES) {
    const formula = formulaOf(el.styleExpressions[name]);
    if (!formula) continue;
    let rest = formula.replace(/^=/, '');
    let at = 0; // each style keeps its own order of rules
    let ok = true;
    while (rest !== 'NA()') {
      const p = ifParts(rest);
      if (!p) { ok = false; break; }
      const [cond, value, next] = p;
      if (cond === `ISNUMBER([${field}])`) { // the colour of the arrows, or a colour scale: both are last
        if (!value.includes('[studio_cf_')) { ok = false; break; }
        const colours = [...value.matchAll(/"(#[0-9a-f]{6})"/g)].map((x) => x[1]);
        if (name === 'background-color' && colours.length > 1) extra.unshift({ kind: 'scale', scale: { low: colours[0], high: colours[colours.length - 1] } });
        else if (name !== 'paint') ok = false;
        break;
      }
      const c = comparison(cond, field);
      const style = key === 'bold' || key === 'italic' ? value === 'TRUE()' || null : value.match(/^"(#[0-9a-f]{6})"$/)?.[1];
      if (!c || !style) { ok = false; break; }
      let i = rules.findIndex((x, k) => k >= at && x.cond === cond && x.rule.style[key] === undefined);
      if (i < 0) rules.splice(i = at, 0, { cond, rule: { kind: 'value', ...c, style: {} } });
      rules[i].rule.style = { ...rules[i].rule.style, [key]: style };
      at = i + 1;
      rest = next;
    }
    if (!ok) unread.push(name);
  }
  if (arrows(formulaOf(el.attributeExpressions[CORE]?.['format-string']), field)) extra.push({ kind: 'icons', icons: 'arrows' });
  else if (formulaOf(el.attributeExpressions[CORE]?.['format-string'])) unread.push('format-string');
  const min = (report.expressions ?? []).find((x) => x.name === `studio_cf_min_${field.replace(/[^A-Za-z0-9_]/g, '_')}`);
  return { rules: [...rules.map((r) => r.rule), ...extra], unread, ...(extra.length && min ? { group: typeof min.properties?.group === 'string' && min.properties.group ? min.properties.group : null } : {}) };
}
