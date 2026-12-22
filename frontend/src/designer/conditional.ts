import type { CompiledRules, ConditionalRule, DesignerElement, RuleStyle } from './designerApi';
import type { Op } from './ops';
import { pathTo } from './structure';

/** Conditional formatting in the designer (RD-2.5): the groups a rule can be evaluated per, and applying compiled rules. */
export interface ScopeOption { group: string | null; label: string; fields: string[] }

/**
 * Whole report, or one of the named groups around the element (their fields, outermost first), as the engine's
 * per-group totals take a group name.
 */
export function scopes(report: DesignerElement, id: string): ScopeOption[] {
  const out: ScopeOption[] = [{ group: null, label: 'The whole report', fields: [] }];
  const fields: string[] = [];
  for (const e of pathTo(report, id)) {
    if (e.type === 'relational-group') {
      fields.push(...(e.fields ?? []));
      if (e.name) out.push({ group: e.name, label: `Each ${(e.fields ?? []).join(', ') || e.name} group`, fields: [...fields] });
    }
  }
  return out;
}

/** The operations that put compiled rules on an element: its style and attribute formulas, and the report's new functions. */
export function applyOps(report: DesignerElement, el: DesignerElement, c: CompiledRules): Op[] {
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
  const have = new Set(((report as unknown as { expressions?: { name?: string }[] }).expressions ?? []).map((x) => x.name));
  // RD-6.1: in a sub-report's tab, its own functions
  for (const f of c.functions) if (!have.has(f.name)) ops.push({ kind: 'addFunction', expression: f, ...(report.type === 'sub-report' ? { report: report.id } : {}) });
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

/** A top/bottom rule's own term (ConditionalFormats.rankCondition): direction, count or percentage, and its group. */
const RANK = new RegExp(`;ISTEXT\\("studio-rank:(top|bottom):${NUMBER}(%?)(?:@((?:[^"]|"")*))?"\\)\\)$`);

/** A top/bottom rule and its group (null: the whole report), or null. */
function rankRule(cond: string, field: string): { rank: Extract<ConditionalRule, { kind: 'rank' }>['rank']; group: string | null } | null {
  const m = cond.match(RANK);
  if (!m) return null;
  const top = m[1] === 'top';
  const f = `[${field}]`;
  const head = cond.slice(0, m.index);
  if (head !== 'AND(FALSE()' && !head.startsWith(`AND(ISNUMBER(${f});${f}${top ? '>=' : '<='}`)) return null;
  return { rank: { dir: top ? 'top' : 'bottom', n: Number(m[2]), percent: m[3] === '%' }, group: m[4] === undefined ? null : m[4].replace(/""/g, '"') };
}

/** What a field's rules were, read from the formulas that they were compiled to (CWBA-431). */
export interface AppliedRules {
  rules: ConditionalRule[];
  /** The group the scale and the arrows compare within (null: the whole report); undefined when no rule says. */
  group?: string | null;
  /** Formulas that applying replaces and that aren't shown as rules: written by hand, or by a version before CWBA-431. */
  unread: string[];
}

export function appliedRules(report: DesignerElement, el: DesignerElement): AppliedRules {
  const field = fieldOf(el);
  const rules: { cond: string; rule: Extract<ConditionalRule, { kind: 'value' | 'rank' }> }[] = [];
  let rankGroup: string | null | undefined;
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
      const r = c ? null : rankRule(cond, field);
      const style = key === 'bold' || key === 'italic' ? value === 'TRUE()' || null : value.match(/^"(#[0-9a-f]{6})"$/)?.[1];
      if ((!c && !r) || !style) { ok = false; break; }
      if (r) rankGroup = r.group;
      let i = rules.findIndex((x, k) => k >= at && x.cond === cond && x.rule.style[key] === undefined);
      if (i < 0) rules.splice(i = at, 0, { cond, rule: c ? { kind: 'value', ...c, style: {} } : { kind: 'rank', rank: r!.rank, style: {} } });
      rules[i].rule.style = { ...rules[i].rule.style, [key]: style };
      at = i + 1;
      rest = next;
    }
    if (!ok) unread.push(name);
  }
  if (arrows(formulaOf(el.attributeExpressions[CORE]?.['format-string']), field)) extra.push({ kind: 'icons', icons: 'arrows' });
  else if (formulaOf(el.attributeExpressions[CORE]?.['format-string'])) unread.push('format-string');
  const min = (report.expressions ?? []).find((x) => x.name === `studio_cf_min_${field.replace(/[^A-Za-z0-9_]/g, '_')}`);
  const group = extra.length && min ? (typeof min.properties?.group === 'string' && min.properties.group ? min.properties.group : null) : rankGroup;
  return { rules: [...rules.map((r) => r.rule), ...extra], unread, ...(group !== undefined ? { group } : {}) };
}
