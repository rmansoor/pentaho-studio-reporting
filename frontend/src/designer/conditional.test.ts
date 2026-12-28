/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { CompiledRules, ConditionalRule, DesignerDocument, DesignerElement } from './designerApi';
import compiledFixture from './conditional.compiled.json';
import { RULES_ATTR, RULES_NS, appliedRules, applyOps, scopes } from './conditional';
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

/** The formulas as ConditionalFormats.compile writes them. */
describe('rules read back from their formulas (CWBA-431)', () => {
  const R = 'IF([studio_cf_max_AMOUNT]=[studio_cf_min_AMOUNT];0.5;([AMOUNT]-[studio_cf_min_AMOUNT])/([studio_cf_max_AMOUNT]-[studio_cf_min_AMOUNT]))';
  const when = (c: string) => `AND(ISNUMBER([AMOUNT]);${c})`;
  const SCALE = `IF(ISNUMBER([AMOUNT]);IF(${R}<1/5;"#fde0dc";IF(${R}<2/5;"#f8e1d7";IF(${R}<3/5;"#f2e3d3";IF(${R}<4/5;"#ede4ce";"#c8e6c9"))));"")`;
  const ARROW_COLOUR = `IF(ISNUMBER([AMOUNT]);IF(${R}>=2/3;"#2e7d32";IF(${R}<=1/3;"#c62828";"#b26a00"));NA())`;
  const ARROWS = f(`=IF(NOT(ISNUMBER([AMOUNT]));"#,##0";IF(ISEXPORTTYPE("pageable/pdf");IF(${R}>=2/3;"^ #,##0";"v #,##0");IF(${R}>=2/3;"▲ #,##0";"▼ #,##0")))`);
  const field = (styles: Record<string, string>, format?: typeof ARROWS) => el('x', 'number-field', undefined, {
    attributes: { [CORE]: { field: 'AMOUNT' } }, styleExpressions: Object.fromEntries(Object.entries(styles).map(([k, v]) => [k, f(`=${v}`)])), attributeExpressions: format ? { [CORE]: { 'format-string': format } } : {},
  });
  const report = (group?: string) => el('r', 'master-report', [], { expressions: [{ class: 'Min', name: 'studio_cf_min_AMOUNT', properties: { field: 'AMOUNT', ...(group ? { group } : {}) } }] });

  it('gives the rules in their order, with each rule\'s styles together', () => {
    const x = field({
      paint: `IF(${when('[AMOUNT]<-1.5')};"#c62828";IF(${when('AND([AMOUNT]>=10;[AMOUNT]<=20)')};"#00aa00";${ARROW_COLOUR}))`,
      'background-color': `IF(${when('[AMOUNT]<>7')};"#ffffff";${SCALE})`,
      'font-bold': `IF(${when('AND([AMOUNT]>=10;[AMOUNT]<=20)')};TRUE();NA())`,
    }, ARROWS);
    const r = appliedRules(report('byLine'), x);
    expect(r.unread).toEqual([]);
    expect(r.group).toBe('byLine');
    expect(r.rules).toHaveLength(5);
    expect(r.rules).toContainEqual({ kind: 'value', op: 'NEQ', values: [7], style: { background: '#ffffff' } });
    expect(r.rules).toContainEqual({ kind: 'value', op: 'BETWEEN', values: [10, 20], style: { color: '#00aa00', bold: true } });
    const order = r.rules.filter((v) => v.kind === 'value' && v.style.color).map((v) => v.kind === 'value' && v.op);
    expect(order).toEqual(['LT', 'BETWEEN']);
    expect(r.rules.slice(-2)).toEqual([{ kind: 'scale', scale: { low: '#fde0dc', high: '#c8e6c9' } }, { kind: 'icons', icons: 'arrows' }]);
  });

  it('a field without rules has none, and what can\'t be read is named', () => {
    expect(appliedRules(report(), field({}))).toEqual({ rules: [], unread: [] });
    const rank = `IF(${when('[AMOUNT]>=IF([LINE]="a";5;IF([LINE]="b";7;NA()))')};TRUE();NA())`;
    expect(appliedRules(report(), field({ 'font-bold': rank, paint: 'IF([X]>1;"red";"blue")' })).unread).toEqual(['paint', 'font-bold']);
  });

  it('new rules clear what the earlier ones set, the arrows too, but not a formula written by hand', () => {
    const x = field({ paint: ARROW_COLOUR, 'background-color': SCALE, 'font-bold': '[X]>1' }, ARROWS);
    const ops = applyOps(report(), x, { styleExpressions: { paint: f('=1') }, attributeExpressions: {}, functions: [] } as unknown as CompiledRules);
    expect(ops).toEqual([
      { kind: 'styleExpression', id: 'x', name: 'background-color', value: undefined },
      { kind: 'attributeExpression', id: 'x', ns: CORE, name: 'format-string', value: undefined },
      { kind: 'styleExpression', id: 'x', name: 'paint', value: f('=1') },
    ]);
    // and they are gone from the document: an empty one would be refused when the report is saved
    const d = doc();
    const at = (n: DesignerElement): DesignerElement | undefined => (n.id === 'x' ? n : n.children?.map(at).find(Boolean));
    Object.assign(at(d.report)!, { styleExpressions: x.styleExpressions, attributeExpressions: x.attributeExpressions });
    const after = at(apply(d, { kind: 'batch', ops }).doc.report)!;
    expect(Object.keys(after.styleExpressions).sort()).toEqual(['font-bold', 'paint']);
    expect(after.attributeExpressions).toEqual({});
  });
});

/**
 * CWBA-431: every kind of rule, compiled by the server (ConditionalReadBackTest writes conditional.compiled.json) and
 * applied with the rules it was made from, reads back to those rules and their group; applying again changes nothing.
 */
describe('rules compiled by the server read back to the same rules', () => {
  type Case = { request: { rules: ConditionalRule[]; group?: string; groupFields?: string[] }; compiled: CompiledRules };
  const cases = compiledFixture as unknown as Case[];
  const described = (c: Case) => ({ rules: c.request.rules, group: c.request.group ?? null });
  const placed = (c: Case) => {
    const d = doc();
    const x = d.report.children![0].children![0].children![0].children![0].children![0];
    const h = new History(d);
    h.do({ kind: 'batch', ops: applyOps(d.report, x, c.compiled, described(c)) });
    return { h, x: () => h.doc.report.children![0].children![0].children![0].children![0].children![0] };
  };
  const key = (r: ConditionalRule) => JSON.stringify(r, Object.keys(r).sort());
  const norm = (r: ConditionalRule): ConditionalRule => (r.kind === 'value' ? { ...r, values: r.values.map(Number) } : r);

  it.each(cases.map((c, i) => [i, c] as const))('case %i', (_, c) => {
    const { h, x } = placed(c);
    const back = appliedRules(h.doc.report, x());
    expect(back.unread).toEqual([]);
    expect(back.rules.map(key).sort()).toEqual(c.request.rules.map(norm).map(key).sort());
    expect(back.group ?? null).toEqual(c.request.group ?? null);
    // rules that set the same style keep their order: it decides which one wins
    for (const s of ['color', 'background', 'bold', 'italic'] as const) {
      const order = (rs: ConditionalRule[]) => rs.filter((r) => 'style' in r && r.style[s] !== undefined).map(key);
      expect(order(back.rules)).toEqual(order(c.request.rules.map(norm)));
    }
    // Apply again (the dialog compiles the same rules to the same formulas): nothing is dropped or added twice
    const before = JSON.stringify(h.doc);
    const again = applyOps(h.doc.report, x(), c.compiled, described(c));
    expect(again.filter((o) => o.kind === 'addFunction' || o.kind === 'attribute')).toEqual([]);
    h.do({ kind: 'batch', ops: again });
    expect(JSON.stringify(h.doc)).toBe(before);
    // the formulas are exactly as compiled: one of each, the rank cut-offs included
    for (const [name, e] of Object.entries(c.compiled.styleExpressions)) expect(formulaText(x().styleExpressions[name])).toBe(e.properties.formula);
    expect(Object.keys(x().styleExpressions).sort()).toEqual(Object.keys(c.compiled.styleExpressions).sort());
  });

  it('an older file, without the rules beside the formulas, still opens: what the formulas say is read from them', () => {
    const c = cases[0];
    const { h, x } = placed(c);
    const old = { ...x(), attributes: { [CORE]: x().attributes[CORE] } };
    const back = appliedRules(h.doc.report, old);
    // the value rules, the scale and the arrows come back; the top/bottom rule's formula reads as its cut-off
    expect(back.rules.filter((r) => r.kind !== 'value').map((r) => r.kind)).toEqual(['scale', 'icons']);
    expect(back.rules.some((r) => r.kind === 'value' && r.op === 'LT' && r.values[0] === 0)).toBe(true);
    // per group, the cut-offs can't be read: they stay as formulas, as before
    const grouped = cases.find((k) => k.request.group)!;
    const g = placed(grouped);
    expect(appliedRules(g.h.doc.report, { ...g.x(), attributes: { [CORE]: g.x().attributes[CORE] } }).unread).toContain('paint');
  });

  it('a formula changed elsewhere (in Report Designer) makes the kept rules stale: the formulas are read instead', () => {
    const { h, x } = placed(cases[1]);
    const changed = { ...x(), styleExpressions: { ...x().styleExpressions, paint: f('=IF(AND(ISNUMBER([AMOUNT]);[AMOUNT]>5);"#000000";NA())') } };
    const back = appliedRules(h.doc.report, changed);
    expect(back.rules).toContainEqual({ kind: 'value', op: 'GT', values: [5], style: { color: '#000000' } });
    expect(back.rules.some((r) => r.kind === 'rank')).toBe(false);
    expect(typeof x().attributes[RULES_NS]?.[RULES_ATTR]).toBe('string');
  });

  it('covers every kind of rule, a group and the reported case (Top 3 after the first rule)', () => {
    const kinds = new Set(cases.flatMap((c) => c.request.rules.map((r) => r.kind)));
    expect([...kinds].sort()).toEqual(['icons', 'rank', 'scale', 'value']);
    expect(cases.some((c) => c.request.group)).toBe(true);
    expect(cases.some((c) => c.request.rules.length === 2 && c.request.rules[1].kind === 'rank' && (c.request.rules[1] as { rank: { n: number } }).rank.n === 3)).toBe(true);
  });
});

const formulaText = (e: unknown) => String((e as { properties?: { formula?: unknown } }).properties?.formula ?? '');
