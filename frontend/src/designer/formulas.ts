/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement } from './designerApi';
import type { Op } from './ops';
import { propertiesTexts as t } from '../i18n/properties';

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
    if (typeof f === 'string') out.push({ key: `s:${name}`, kind: 'style', name, label: t('sheet.styleProperty', { name }), formula: f, expression: x as Record<string, unknown> });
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

export const FORMULA_EXPRESSION = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';

/** A property's expression (RD-2.3): its formula when it has one, or the expression's type when it is another kind. */
export function expressionOf(el: DesignerElement, kind: 'style' | 'attribute', name: string, ns?: string): { formula?: string; className?: string } | null {
  const x = (kind === 'style' ? el.styleExpressions?.[name] : el.attributeExpressions?.[ns!]?.[name]) as Expr | undefined;
  if (!x) return null;
  const f = x.properties?.formula;
  return typeof f === 'string' ? { formula: f, className: x.class } : { className: x.class };
}

/** Sets (or, with undefined, removes) a formula on a property of each element; other expression settings are kept. */
export function setFormulaOps(els: DesignerElement[], kind: 'style' | 'attribute', name: string, ns: string | undefined, formula: string | undefined): Op[] {
  return els.map((el): Op => {
    const old = (kind === 'style' ? el.styleExpressions?.[name] : el.attributeExpressions?.[ns!]?.[name]) as Expr | undefined;
    const value = formula === undefined ? undefined
      : old && old.class === FORMULA_EXPRESSION ? { ...old, properties: { ...(old.properties ?? {}), formula } } : { class: FORMULA_EXPRESSION, properties: { formula } };
    return kind === 'style' ? { kind: 'styleExpression', id: el.id, name, value } : { kind: 'attributeExpression', id: el.id, ns: ns!, name, value };
  });
}
