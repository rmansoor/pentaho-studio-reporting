/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FormulaCheck } from '@studio/common/report/FormulaPanel';
import type { DesignerElement, DesignerMetadata, DocValue } from './designerApi';
import { designerTexts as tx } from '../i18n/designer';

/**
 * RD-12.3 (CWBA-273): the inspections panel. It lists what will go wrong when the report runs, or what is likely a
 * mistake: fields the report doesn't have, formulas that can't run, elements on top of each other, deprecated element
 * types, settings and functions, and images or other files the report doesn't hold. Each finding names an element, which the
 * panel selects. Only the report open in the tab is inspected; a sub-report is inspected in its own tab.
 */
export type InspectionKind = 'field' | 'formula' | 'overlap' | 'deprecated' | 'resource';

export interface Inspection {
  /** The element it is about (the report itself for its functions). */
  id: string;
  kind: InspectionKind;
  message: string;
}

/** Each kind's heading, in the user's language when read (CWBA-54). */
export const KIND_LABEL: Record<InspectionKind, string> = Object.defineProperties({} as Record<InspectionKind, string>,
  Object.fromEntries((['field', 'formula', 'overlap', 'deprecated', 'resource'] as const).map((k) => [k, { enumerable: true, get: () => tx(`checks.kind.${k}`) }])));

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
/**
 * Where the engine notes the file a report (or sub-report) was read from (content.xml…): written by the engine, not
 * chosen by the author, and not a file of the bundle's list (CWBA-1275: a new blank report showed content.xml missing).
 */
const STRUCTURE = new Set([`${CORE}|source`, `${CORE}|content-base`]);
/** Element types that hold a report of their own; their contents are inspected in their own tab. */
const OWN_REPORT = new Set(['sub-report', 'toc', 'index']);

/** Where a formula is: on an element (a style or attribute expression, or an attribute holding one) or a function. */
export interface FormulaUse {
  id: string;
  /** What it computes, for the message: "the style font-size", "the function Total". */
  what: string;
  formula: string;
}

/** The elements of the open report, without what belongs to a report inside it or to a read-only part. */
function elements(report: DesignerElement): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (e: DesignerElement, top: boolean) => {
    if (e.readOnly || e.crosstab) return;
    out.push(e);
    if (!top && OWN_REPORT.has(e.type)) return;
    [...(e.children ?? []), ...(e.subreports ?? [])].forEach((c) => walk(c, false));
  };
  walk(report, true);
  return out;
}

const label = (e: DesignerElement) => (e.name && !e.name.startsWith('anonymous') ? `${e.type} ${e.name}` : e.type);

/** Every formula of the open report, with where it is. */
export function formulasIn(report: DesignerElement): FormulaUse[] {
  const out: FormulaUse[] = [];
  const add = (id: string, what: string, f: unknown) => {
    if (typeof f === 'string' && f.trim()) out.push({ id, what, formula: f });
  };
  for (const e of elements(report)) {
    for (const [name, x] of Object.entries(e.styleExpressions ?? {})) add(e.id, tx('checks.style', { name }), formulaOf(x));
    for (const attrs of Object.values(e.attributeExpressions ?? {})) {
      for (const [name, x] of Object.entries(attrs ?? {})) add(e.id, tx('checks.attribute', { name }), formulaOf(x));
    }
    // a formula kept as an attribute's value (a table of contents' title-formula, an index's data-formula)
    for (const [name, v] of Object.entries(e.attributes?.[CORE] ?? {})) if (name.endsWith('formula')) add(e.id, tx('checks.attribute', { name }), v);
  }
  for (const f of report.expressions ?? []) add(report.id, tx('checks.function', { name: f.name ?? f.class }), formulaOf(f));
  return out;
}

/** An expression's type. */
function classOf(x: unknown): string | undefined {
  return typeof x === 'object' && x && 'class' in x ? String((x as { class: unknown }).class) : undefined;
}

/** An expression's formula, when it has one. */
function formulaOf(x: unknown): unknown {
  return typeof x === 'object' && x && 'properties' in x ? (x as { properties?: Record<string, unknown> }).properties?.formula : undefined;
}

export interface InspectInput {
  report: DesignerElement;
  /** The report's fields (query columns, functions, parameters); null when they couldn't be listed. */
  fields: Set<string> | null;
  /** The check of each formula, by its text; a formula not checked yet is left out. */
  checks: Map<string, FormulaCheck>;
  /** Elements drawn over another in the same band. */
  overlaps: Set<string>;
  md: DesignerMetadata | undefined;
  /** The report's files; null when unknown. */
  files: Set<string> | null;
}

/** A name the report has: one of its fields, a system value, or a function added since the last save. */
function known(input: InspectInput, extra: Set<string>, name: string): boolean {
  return name.startsWith('env::') || extra.has(name) || !!input.fields?.has(name);
}

export function inspect(input: InspectInput): Inspection[] {
  const out: Inspection[] = [];
  const { report } = input;
  const els = elements(report);
  const extra = new Set((report.expressions ?? []).map((f) => f.name).filter((n): n is string => !!n));

  // fields an element shows, or a group groups by
  if (input.fields) {
    for (const e of els) {
      const f = e.attributes?.[CORE]?.field;
      if (typeof f === 'string' && f && !known(input, extra, f)) out.push({ id: e.id, kind: 'field', message: tx('checks.shows', { element: label(e), field: f }) });
      for (const g of e.type === 'relational-group' ? e.fields ?? [] : []) {
        if (!known(input, extra, g)) out.push({ id: e.id, kind: 'field', message: e.name ? tx('checks.namedGroupBy', { name: e.name, field: g }) : tx('checks.groupBy', { field: g }) });
      }
    }
  }

  // formulas: those that can't run, and fields they read that the report doesn't have
  const seen = new Set<string>();
  for (const use of formulasIn(report)) {
    const c = input.checks.get(use.formula);
    if (!c) continue;
    const where = use.id === report.id ? use.what : `${label(els.find((e) => e.id === use.id) ?? report)}: ${use.what}`;
    if (!c.ok) {
      out.push({ id: use.id, kind: 'formula', message: tx('checks.formulaError', { where, message: c.error?.message ?? tx('checks.unreadable') }) });
      continue;
    }
    if (!input.fields) continue;
    for (const r of c.references ?? []) {
      const key = `${use.id}|${use.what}|${r}`;
      if (!seen.has(key) && !known(input, extra, r)) {
        seen.add(key);
        out.push({ id: use.id, kind: 'field', message: tx('checks.reads', { where, field: r }) });
      }
    }
  }

  // elements on top of each other
  for (const e of els) if (input.overlaps.has(e.id)) out.push({ id: e.id, kind: 'overlap', message: tx('checks.overlapping', { element: label(e) }) });

  // deprecated element types, attributes and styles in use
  if (input.md) {
    const expressionTypes = new Map((input.md.expressions ?? []).map((x) => [x.class, x]));
    const deprecatedExpression = (cls: string | undefined) => {
      const x = cls ? expressionTypes.get(cls) : undefined;
      return x?.deprecated ? x.label || x.class.slice(x.class.lastIndexOf('.') + 1) : null;
    };
    const types = new Map(input.md.elements.map((t) => [t.name, t]));
    const styles = new Map((input.md.styles ?? []).map((s) => [s.name, s]));
    for (const e of els) {
      const t = types.get(e.type);
      if (t?.deprecated) out.push({ id: e.id, kind: 'deprecated', message: tx('checks.deprecatedType', { element: label(e) }) });
      const attrs = new Map((t?.attributes ?? []).map((a) => [`${a.namespace}|${a.name}`, a]));
      for (const [ns, values] of Object.entries(e.attributes ?? {})) {
        for (const [name, v] of Object.entries(values ?? {})) {
          if (v !== null && v !== undefined && attrs.get(`${ns}|${name}`)?.deprecated) out.push({ id: e.id, kind: 'deprecated', message: tx('checks.deprecatedAttribute', { element: label(e), name }) });
        }
      }
      for (const [name, v] of Object.entries(e.styles ?? {})) {
        if (v !== null && v !== undefined && styles.get(name)?.deprecated) out.push({ id: e.id, kind: 'deprecated', message: tx('checks.deprecatedStyle', { element: label(e), name }) });
      }
      // an expression computing a style or attribute with a deprecated type
      const exprs = [...Object.entries(e.styleExpressions ?? {}), ...Object.values(e.attributeExpressions ?? {}).flatMap((a) => Object.entries(a ?? {}))];
      for (const [name, x] of exprs) {
        const t = deprecatedExpression(classOf(x));
        if (t) out.push({ id: e.id, kind: 'deprecated', message: tx('checks.deprecatedComputed', { element: label(e), name, type: t }) });
      }
    }
    // the report's functions
    for (const f of report.expressions ?? []) {
      const t = deprecatedExpression(f.class);
      if (t) out.push({ id: report.id, kind: 'deprecated', message: tx(/^[aeiou]/i.test(t) ? 'checks.deprecatedFunctionAn' : 'checks.deprecatedFunctionA', { name: f.name ?? t, type: t }) });
    }
  }

  // files the report refers to but doesn't hold
  if (input.files) {
    for (const e of els) {
      for (const [ns, values] of Object.entries(e.attributes ?? {})) {
        for (const [name, v] of Object.entries(values ?? {})) {
          const path = resourceOf(v);
          if (path && !STRUCTURE.has(`${ns}|${name}`) && !input.files.has(path)) out.push({ id: e.id, kind: 'resource', message: tx('checks.missingFile', { element: label(e), path }) });
        }
      }
    }
  }
  return out;
}

/** A reference to a file of the report, as the document writes it; a web address or repository path is no such file. */
function resourceOf(v: DocValue | undefined): string | null {
  if (typeof v !== 'object' || !v || !('$resource' in v)) return null;
  const p = String((v as { $resource: unknown }).$resource ?? '');
  return p.replace(/^\/+/, '') || null;
}
