import { describe, expect, it } from 'vitest';
import type { CompiledRules, DesignerDocument, DesignerElement } from './designerApi';
import { applyOps, scopes } from './conditional';
import { History, OpError, apply } from './ops';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra });
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const FX = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
const f = (formula: string) => ({ class: FX, properties: { formula } });

function doc(): DesignerDocument {
  const amount = el('x', 'number-field', undefined, { attributes: { [CORE]: { field: 'AMOUNT' } } });
  return {
    version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
    report: el('r', 'master-report', [
      el('g1', 'relational-group', [el('g2', 'relational-group', [el('b', 'group-data-body', [el('i', 'itemband', [amount])])], { name: 'byLine', fields: ['LINE'] })], { name: '', fields: ['REGION'] }),
    ], { expressions: [{ class: 'Other', name: 'existing' }] } as Partial<DesignerElement>),
  };
}

describe('conditional formatting scopes', () => {
  it('are the whole report and the named groups around the element, with their fields', () => {
    expect(scopes(doc().report, 'x')).toEqual([
      { group: null, label: 'The whole report', fields: [] },
      { group: 'byLine', label: 'Each LINE group', fields: ['REGION', 'LINE'] },
    ]);
  });
});

describe('applying compiled rules', () => {
  const compiled: CompiledRules = {
    styleExpressions: { paint: f('=IF([AMOUNT]<0;"#c62828";NA())'), 'background-color': f('=...') },
    attributeExpressions: { [CORE]: { 'format-string': f('=IF(...)') } },
    functions: [
      { class: 'TotalItemMinFunction', name: 'studio_cf_min_AMOUNT', properties: { field: 'AMOUNT' } },
      { class: 'TotalItemMaxFunction', name: 'studio_cf_max_AMOUNT', properties: { field: 'AMOUNT' } },
    ],
  };

  it('is one undo step: the formulas on the element and the functions at the end of the report', () => {
    const d = doc();
    const x = d.report.children![0].children![0].children![0].children![0].children![0];
    const h = new History(d);
    h.do({ kind: 'batch', ops: applyOps(d.report, x, compiled) });
    const fx = h.doc.report.children![0].children![0].children![0].children![0].children![0];
    expect(Object.keys(fx.styleExpressions)).toEqual(['paint', 'background-color']);
    expect(fx.attributeExpressions[CORE]['format-string']).toEqual(f('=IF(...)'));
    expect((h.doc.report as unknown as { expressions: { name: string }[] }).expressions.map((e) => e.name)).toEqual(['existing', 'studio_cf_min_AMOUNT', 'studio_cf_max_AMOUNT']);
    // applying again doesn't add the functions twice
    expect(applyOps(h.doc.report, fx, compiled).filter((o) => o.kind === 'addFunction')).toEqual([]);
    h.undo();
    expect(h.dirty).toBe(false);
    expect((h.doc.report as unknown as { expressions: { name: string }[] }).expressions.map((e) => e.name)).toEqual(['existing']);
  });

  it('refuses a function name the report already has', () => {
    expect(() => apply(doc(), { kind: 'addFunction', expression: { class: 'X', name: 'existing' } })).toThrow(OpError);
  });
});
