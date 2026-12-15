import type { DesignerElement } from './designerApi';
import { FORMULA_EXPRESSION } from './formulas';
import type { Op } from './ops';

/**
 * RD-7.3 (CWBA-261): an element's link, as Report Designer keeps it: the href-target style (a fixed address) or a
 * formula computing it, often DRILLDOWN() to a report on this server; href-title (the tooltip) and href-html-window (the
 * window it opens in). The server checks every link (LinkTargets): an address must be http(s), mailto:, a server path
 * or #anchor; a drill-down must open a report or Studio content the author can open.
 */
export type LinkKind = 'none' | 'url' | 'report' | 'formula';

export interface LinkParam {
  name: string;
  /** A formula expression: a field ([REGION]), text ("East") or anything else. */
  value: string;
}

export interface LinkSpec {
  kind: LinkKind;
  url: string;
  /** Report: the target's repository path. */
  path: string;
  params: LinkParam[];
  formula: string;
  /** The tooltip. */
  title: string;
  /** "" (the same window), _blank, _parent, _top or a window name. */
  window: string;
}

const TARGET = 'href-target';
const TITLE = 'href-title';
const WINDOW = 'href-html-window';
/** The drill-down profile the editor writes: a link into this server's repository viewer (/api/repos/<path>/viewer). */
export const PROFILE = 'local-sugar';
/** Target types a drill-down can open (the server's rule too). */
export const DRILL_TYPES = ['prpt', 'xtable', 'xboard', 'xview'];

const text = (v: unknown) => (typeof v === 'string' ? v : '');

/** A text literal in a formula: in double quotes, a quote doubled. */
export const quote = (s: string) => `"${s.replace(/"/g, '""')}"`;

/** Splits at a separator outside quotes, brackets, braces and parentheses. */
function splitTop(s: string, sep: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let inQuote = false;
  let start = 0;
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (c === '"') inQuote = !inQuote;
    else if (!inQuote && '([{'.includes(c)) depth++;
    else if (!inQuote && ')]}'.includes(c)) depth--;
    else if (!inQuote && depth === 0 && c === sep) {
      out.push(s.slice(start, i).trim());
      start = i + 1;
    }
  }
  out.push(s.slice(start).trim());
  return out.filter((x) => x !== '');
}

const unquote = (s: string) => (/^".*"$/s.test(s) ? s.slice(1, -1).replace(/""/g, '"') : null);

/** A DRILLDOWN(profile; path; {name; value | ...}) formula's parts, or null when it isn't one. */
export function parseDrilldown(formula: string): { profile: string; path: string | null; params: LinkParam[] } | null {
  const body = formula.trim().replace(/^=/, '').trim();
  const m = /^DRILLDOWN\s*\(([\s\S]*)\)$/i.exec(body);
  if (!m) return null;
  const args = splitTop(m[1], ';');
  const profile = unquote(args[0] ?? '');
  if (!profile) return null;
  let path = args[1] && !/^NA\(\)$/i.test(args[1]) ? unquote(args[1]) : null;
  const params: LinkParam[] = [];
  const table = /^\{([\s\S]*)\}$/.exec(args[2] ?? '');
  const legacy: Record<string, string> = {};
  for (const row of table ? splitTop(table[1], '|') : []) {
    const [n, v] = splitTop(row, ';');
    const name = unquote(n ?? '');
    if (name === null || v === undefined) continue;
    if (name === '::pentaho-path' && unquote(v) !== null) path = unquote(v);
    else if (['solution', 'path', 'name'].includes(name) && unquote(v) !== null) legacy[name] = unquote(v)!;
    else params.push({ name, value: v });
  }
  if (!path && legacy.name) path = '/' + [legacy.solution, legacy.path, legacy.name].filter(Boolean).join('/');
  return { profile, path, params };
}

/** The formula the editor writes for a drill-down to a repository path with parameters. */
export function drilldownFormula(path: string, params: LinkParam[]): string {
  const rows = [`${quote('::pentaho-path')}; ${quote(path)}`, ...params.filter((p) => p.name.trim()).map((p) => `${quote(p.name.trim())}; ${p.value.trim() || '""'}`)];
  return `=DRILLDOWN(${quote(PROFILE)}; NA(); {${rows.join(' | ')}})`;
}

/** The element's link as the editor shows it. */
export function linkOf(el: DesignerElement): LinkSpec {
  const spec: LinkSpec = { kind: 'none', url: '', path: '', params: [], formula: '', title: text(el.styles[TITLE]), window: text(el.styles[WINDOW]) };
  const expr = el.styleExpressions?.[TARGET] as { properties?: { formula?: unknown } } | undefined;
  const formula = text(expr?.properties?.formula);
  if (formula) {
    const d = parseDrilldown(formula);
    if (d && d.path && d.profile !== 'generic-url') return { ...spec, kind: 'report', path: d.path, params: d.params, formula };
    return { ...spec, kind: 'formula', formula };
  }
  const url = text(el.styles[TARGET]);
  return url ? { ...spec, kind: 'url', url } : spec;
}

/** Why the link can't be saved as it is, or null (the server checks again). */
export function linkReason(spec: LinkSpec): string | null {
  if (spec.kind === 'url' && !/^(https?:\/\/|mailto:|\/|#|\?)/i.test(spec.url.trim())) return 'A link is a web address (https://…), a mailto: address, a path on the server or a #anchor.';
  if (spec.kind === 'report') {
    if (!spec.path.startsWith('/')) return 'Choose the report or Studio content to open.';
    const ext = spec.path.split('.').pop()?.toLowerCase() ?? '';
    if (!DRILL_TYPES.includes(ext)) return `A drill-down opens a report (.prpt) or Studio content (.xtable, .xboard, .xview).`;
    if (spec.params.some((p) => p.name.trim() && !p.value.trim())) return 'Give each parameter a value: a field such as [REGION], or text in quotes.';
  }
  if (spec.kind === 'formula' && !spec.formula.trim()) return 'Write the formula, or choose another kind of link.';
  return null;
}

/** The operations that give the element this link (one undo step when batched). */
export function linkOps(el: DesignerElement, spec: LinkSpec): Op[] {
  const ops: Op[] = [];
  const style = (name: string, value: string | undefined) => {
    if ((text(el.styles[name]) || undefined) !== value) ops.push({ kind: 'style', id: el.id, name, value });
  };
  // a drill-down whose target and parameters didn't change keeps its formula as written (Report Designer's older
  // solution/path/name form, its tab settings), so changing only the tooltip doesn't rewrite it
  const was = linkOf(el);
  const same = was.kind === 'report' && spec.kind === 'report' && was.path === spec.path && JSON.stringify(was.params) === JSON.stringify(spec.params);
  const formula = spec.kind === 'report' ? (same ? was.formula : drilldownFormula(spec.path, spec.params)) : spec.kind === 'formula' ? spec.formula.trim() : undefined;
  const old = el.styleExpressions?.[TARGET] as { class?: string; properties?: Record<string, unknown> } | undefined;
  if (formula === undefined) {
    if (old) ops.push({ kind: 'styleExpression', id: el.id, name: TARGET, value: undefined });
  } else if (text(old?.properties?.formula) !== formula) {
    const value = old && old.class === FORMULA_EXPRESSION ? { ...old, properties: { ...(old.properties ?? {}), formula } } : { class: FORMULA_EXPRESSION, properties: { formula } };
    ops.push({ kind: 'styleExpression', id: el.id, name: TARGET, value });
  }
  style(TARGET, spec.kind === 'url' ? spec.url.trim() : undefined);
  style(TITLE, spec.kind === 'none' ? undefined : spec.title.trim() || undefined);
  style(WINDOW, spec.kind === 'none' ? undefined : spec.window || undefined);
  return ops;
}
