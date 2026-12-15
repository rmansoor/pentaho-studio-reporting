import type { CompiledRules, DesignerElement } from './designerApi';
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
  for (const [name, value] of Object.entries(c.styleExpressions)) ops.push({ kind: 'styleExpression', id: el.id, name, value });
  for (const [ns, list] of Object.entries(c.attributeExpressions)) {
    for (const [name, value] of Object.entries(list)) ops.push({ kind: 'attributeExpression', id: el.id, ns, name, value });
  }
  const have = new Set(((report as unknown as { expressions?: { name?: string }[] }).expressions ?? []).map((x) => x.name));
  // RD-6.1: in a sub-report's tab, its own functions
  for (const f of c.functions) if (!have.has(f.name)) ops.push({ kind: 'addFunction', expression: f, ...(report.type === 'sub-report' ? { report: report.id } : {}) });
  return ops;
}
