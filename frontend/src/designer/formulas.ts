import type { DesignerElement } from './designerApi';
import type { Op } from './ops';

/**
 * An element's formulas (RD-2.2): its style and attribute expressions that have a formula (FormulaExpression and the
 * like), and the edit that changes one. The server checks the formula again when the report is saved.
 */
export interface FormulaRef {
  key: string;
  kind: 'style' | 'attribute';
  namespace?: string;
  name: string;
  label: string;
  formula: string;
  expression: Record<string, unknown>;
}

type Expr = { class?: string; name?: string; properties?: Record<string, unknown> };

export function formulasOf(el: DesignerElement): FormulaRef[] {
  const out: FormulaRef[] = [];
  for (const [name, x] of Object.entries(el.styleExpressions ?? {})) {
    const f = (x as Expr)?.properties?.formula;
    if (typeof f === 'string') out.push({ key: `s:${name}`, kind: 'style', name, label: `style ${name}`, formula: f, expression: x as Record<string, unknown> });
  }
  for (const [ns, list] of Object.entries(el.attributeExpressions ?? {})) {
    for (const [name, x] of Object.entries(list)) {
      const f = (x as Expr)?.properties?.formula;
      if (typeof f === 'string') out.push({ key: `a:${ns}|${name}`, kind: 'attribute', namespace: ns, name, label: `${ns.split('/').pop()}:${name}`, formula: f, expression: x as Record<string, unknown> });
    }
  }
  return out.sort((a, b) => a.label.localeCompare(b.label));
}

export function formulaOp(el: DesignerElement, ref: FormulaRef, formula: string): Op {
  const props = { ...((ref.expression as Expr).properties ?? {}), formula };
  const value = { ...ref.expression, properties: props };
  return ref.kind === 'style'
    ? { kind: 'styleExpression', id: el.id, name: ref.name, value }
    : { kind: 'attributeExpression', id: el.id, ns: ref.namespace!, name: ref.name, value };
}
