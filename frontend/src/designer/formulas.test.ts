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
