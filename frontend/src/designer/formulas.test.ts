/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { formulaOp, formulasOf } from './formulas';
import { History } from './ops';

const FX = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (): DesignerElement => ({
  id: 'x', type: 'text-field', attributes: {}, styles: {},
  styleExpressions: { 'text-color': { class: FX, properties: { formula: '=IF([A] < 0; "#ff0000"; "#000000")', dependencyLevel: '0' } }, visible: { class: 'other.Expr', properties: { field: 'A' } } },
  attributeExpressions: { [CORE]: { value: { class: FX, name: 'v', properties: { formula: '=[NAME]' } } } },
});

describe("an element's formulas", () => {
  it('lists the style and attribute expressions that have a formula', () => {
    expect(formulasOf(el()).map((f) => [f.label, f.formula])).toEqual([
      ['core:value', '=[NAME]'],
      ['style text-color', '=IF([A] < 0; "#ff0000"; "#000000")'],
    ]);
  });

  it('a new formula keeps the rest of the expression, in one undo step', () => {
    const x = el();
    const doc: DesignerDocument = { version: 1, path: '/x', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [{ id: 'r.0', type: 'report-header', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [x] }] } };
    const h = new History(doc);
    const [, color] = formulasOf(x);
    h.do(formulaOp(x, color, '=IF([A] < 0; "#cc0000"; "#000000")'));
    const after = h.doc.report.children![0].children![0];
    expect(after.styleExpressions['text-color']).toEqual({ class: FX, properties: { formula: '=IF([A] < 0; "#cc0000"; "#000000")', dependencyLevel: '0' } });
    const [value] = formulasOf(after);
    h.do(formulaOp(after, value, '=UPPER([NAME])'));
    expect((h.doc.report.children![0].children![0].attributeExpressions[CORE].value as { name: string; properties: { formula: string } })).toMatchObject({ name: 'v', properties: { formula: '=UPPER([NAME])' } });
    h.undo();
    h.undo();
    expect(h.dirty).toBe(false);
  });
});

describe('a formula on any property (RD-2.3)', () => {
  it('is found on a property, set on several elements in one undo step, and removed', async () => {
    const { expressionOf, setFormulaOps, FORMULA_EXPRESSION } = await import('./formulas');
    const a = el();
    const b: DesignerElement = { ...el(), id: 'y', styleExpressions: {}, attributeExpressions: {} };
    expect(expressionOf(a, 'style', 'text-color')).toEqual({ formula: '=IF([A] < 0; "#ff0000"; "#000000")', className: FX });
    expect(expressionOf(a, 'style', 'visible')).toEqual({ className: 'other.Expr' });
    expect(expressionOf(b, 'style', 'paint')).toBeNull();
    const doc: DesignerDocument = { version: 1, path: '/x', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [{ id: 'r.0', type: 'report-header', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [a, b] }] } };
    const h = new History(doc);
    h.do({ kind: 'batch', ops: setFormulaOps([a, b], 'style', 'text-color', undefined, '=[A] > 0') });
    const [a2, b2] = h.doc.report.children![0].children!;
    expect(a2.styleExpressions['text-color']).toEqual({ class: FX, properties: { formula: '=[A] > 0', dependencyLevel: '0' } }); // other settings kept
    expect(b2.styleExpressions['text-color']).toEqual({ class: FORMULA_EXPRESSION, properties: { formula: '=[A] > 0' } });
    h.do({ kind: 'batch', ops: setFormulaOps([a2, b2], 'style', 'text-color', undefined, undefined) });
    expect(h.doc.report.children![0].children!.map((e) => e.styleExpressions['text-color'])).toEqual([undefined, undefined]);
    h.do({ kind: 'batch', ops: setFormulaOps([h.doc.report.children![0].children![1]], 'attribute', 'value', CORE, '="Total " & [A]') });
    expect(h.doc.report.children![0].children![1].attributeExpressions[CORE].value).toEqual({ class: FORMULA_EXPRESSION, properties: { formula: '="Total " & [A]' } });
    h.undo(); h.undo(); h.undo();
    expect(h.dirty).toBe(false);
  });
});
