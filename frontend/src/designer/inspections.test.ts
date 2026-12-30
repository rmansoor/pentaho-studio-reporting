/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { FormulaCheck } from '@studio/common/report/FormulaPanel';
import type { DesignerElement, DesignerMetadata } from './designerApi';
import { formulasIn, inspect, type InspectInput } from './inspections';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const FORMULA = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
const el = (id: string, type: string, extra: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...extra });

/** A report with a field, a group, a label with a style formula, an image and a sub-report. */
function report(): DesignerElement {
  const field = el('r.1.0', 'text-field', { attributes: { [CORE]: { field: 'PRODUCTLINE' } }, styles: { x: '0', y: '0', 'min-width': '100', 'min-height': '20' } });
  const title = el('r.1.1', 'label', { name: 'title', attributes: { [CORE]: { value: 'Products' } }, styleExpressions: { 'font-size': { class: FORMULA, properties: { formula: '=IF([QTY] > 1; 12; 10)' } } } });
  const image = el('r.1.2', 'content', { attributes: { [CORE]: { value: { $resource: 'resources/logo.png' } } } });
  const sub = el('r.1.3', 'sub-report', { attributes: { [CORE]: { source: { $resource: 'subreport/content.xml' } } }, children: [el('r.1.3.0', 'report-header', { children: [el('r.1.3.0.0', 'text-field', { attributes: { [CORE]: { field: 'ONLY_IN_SUB' } } })] })] });
  const group = el('r.2', 'relational-group', { name: 'byLine', fields: ['PRODUCTLINE'], children: [] });
  return el('r', 'master-report', {
    children: [el('r.0', 'page-header', { children: [] }), el('r.1', 'report-header', { children: [field, title, image, sub] }), group],
    expressions: [{ id: 'f0', class: FORMULA, name: 'Total', properties: { formula: '=SUM([QTY])' } }],
  });
}

const md: DesignerMetadata = {
  locale: 'en',
  elements: [
    { name: 'label', label: 'Label', hidden: false, container: false, attributes: [{ namespace: CORE, name: 'value' }, { namespace: CORE, name: 'old-thing', deprecated: true }] },
    { name: 'legacy-element', label: 'Legacy', hidden: false, container: false, deprecated: true },
  ],
  styles: [{ name: 'font-size', label: 'font-size' }, { name: 'old-style', label: 'old-style', deprecated: true }],
  expressions: [{ class: FORMULA, label: 'Formula', deprecated: false }, { class: 'org.example.OldSum', label: 'Old sum', deprecated: true }],
} as unknown as DesignerMetadata;

const ok = (refs: string[]): FormulaCheck => ({ ok: true, references: refs, functions: [] });

function input(r: DesignerElement, over: Partial<InspectInput> = {}): InspectInput {
  return {
    report: r,
    fields: new Set(['PRODUCTLINE', 'QTY']),
    checks: new Map([['=IF([QTY] > 1; 12; 10)', ok(['QTY'])], ['=SUM([QTY])', ok(['QTY'])]]),
    overlaps: new Set(),
    md,
    files: new Set(['resources/logo.png']),
    ...over,
  };
}

const kinds = (i: InspectInput) => inspect(i).map((x) => `${x.kind}:${x.id}`);

describe('inspections (RD-12.3)', () => {
  it('a sound report has none; a sub-report is inspected in its own tab', () => {
    expect(inspect(input(report()))).toEqual([]);
  });

  it('finds the formulas of styles, attributes and functions', () => {
    expect(formulasIn(report()).map((f) => [f.id, f.what])).toEqual([['r.1.1', 'the style font-size'], ['r', 'the function Total']]);
  });

  it('a missing field fires on an element, a group and a formula, and clears when the report has it', () => {
    const r = report();
    const i = input(r, { fields: new Set(['QTY']) });
    expect(kinds(i)).toEqual(['field:r.1.0', 'field:r.2']);
    expect(inspect(i)[0].message).toBe("text-field shows PRODUCTLINE, which the report doesn't have");
    expect(inspect(i)[1].message).toBe("The group byLine is by PRODUCTLINE, which the report doesn't have");
    const noQty = input(r, { fields: new Set(['PRODUCTLINE']) });
    expect(kinds(noQty)).toEqual(['field:r.1.1', 'field:r']);
    expect(inspect(noQty)[0].message).toBe("label title: the style font-size reads QTY, which the report doesn't have");
    // a function added since the last save, and system values, are known
    r.expressions!.push({ class: FORMULA, name: 'QTY', properties: { formula: '=1' } });
    expect(kinds(input(r, { fields: new Set(['PRODUCTLINE']) }))).toEqual([]);
    (r.children![1].children![0].attributes[CORE] as Record<string, string>).field = 'env::username';
    expect(kinds(input(r, { fields: new Set(['QTY']) }))).toEqual(['field:r.2']);
  });

  it("doesn't guess when the fields couldn't be listed", () => {
    expect(kinds(input(report(), { fields: null }))).toEqual([]);
  });

  it('an invalid formula fires with its error, and clears when it is fixed', () => {
    const r = report();
    const bad: FormulaCheck = { ok: false, error: { message: 'NOSUCH isn’t a formula function' } };
    const i = input(r, { checks: new Map([['=IF([QTY] > 1; 12; 10)', bad], ['=SUM([QTY])', ok(['QTY'])]]) });
    expect(inspect(i)).toEqual([{ id: 'r.1.1', kind: 'formula', message: 'label title: the style font-size: NOSUCH isn’t a formula function' }]);
    expect(inspect(input(r))).toEqual([]);
  });

  it('overlapping elements fire, and clear when moved apart', () => {
    expect(kinds(input(report(), { overlaps: new Set(['r.1.0', 'r.1.1']) }))).toEqual(['overlap:r.1.0', 'overlap:r.1.1']);
    expect(kinds(input(report(), { overlaps: new Set() }))).toEqual([]);
  });

  it('deprecated element types, attributes and styles fire while used', () => {
    const r = report();
    const title = r.children![1].children![1];
    title.attributes[CORE]['old-thing'] = 'x';
    title.styles['old-style'] = '1';
    r.children![1].children!.push(el('r.1.4', 'legacy-element'));
    expect(inspect(input(r)).map((x) => x.message)).toEqual([
      'label title: the attribute old-thing is deprecated',
      'label title: the style old-style is deprecated',
      'legacy-element: this element type is deprecated',
    ]);
    r.expressions!.push({ class: 'org.example.OldSum', name: 'Sum1' });
    title.styleExpressions.color = { class: 'org.example.OldSum', properties: {} };
    const all = inspect(input(r)).map((x) => x.message);
    expect(all).toHaveLength(5);
    expect(all).toContain('label title: color is computed by Old sum, which is deprecated');
    expect(all).toContain('The function Sum1 is an Old sum, which is deprecated');
    r.expressions!.pop();
    delete title.styleExpressions.color;
    delete title.attributes[CORE]['old-thing'];
    delete title.styles['old-style'];
    r.children![1].children!.pop();
    expect(inspect(input(r))).toEqual([]);
  });

  it("a file the report doesn't hold fires, and clears when it is added", () => {
    const i = input(report(), { files: new Set() });
    expect(inspect(i)).toEqual([{ id: 'r.1.2', kind: 'resource', message: "content uses resources/logo.png, which isn't one of the report's files" }]);
    expect(inspect(input(report(), { files: null }))).toEqual([]);
  });

  it('read-only parts and crosstabs are left out', () => {
    const r = report();
    r.children![1].children![0].readOnly = 'kept';
    expect(kinds(input(r, { fields: new Set(['QTY']) }))).toEqual(['field:r.2']);
  });

  it("doesn't count the report's own content.xml as a missing file (CWBA-1275)", () => {
    // as a new blank report reads: the engine notes where it was read from, and the bundle lists no files
    const report = el('r', 'master-report', { attributes: { [CORE]: { 'content-base': { $resource: 'content.xml' }, source: { $resource: 'content.xml' } } }, children: [] });
    expect(inspect({ report, fields: null, checks: new Map(), overlaps: new Set(), md: null, files: new Set() } as unknown as InspectInput).filter((i) => i.kind === 'resource')).toEqual([]);
    // a file an element really uses is still checked
    const logo = el('r.0', 'content', { attributes: { [CORE]: { value: { $resource: 'resources/logo.png' } } } });
    const withLogo = { ...report, children: [logo] };
    expect(inspect({ report: withLogo, fields: null, checks: new Map(), overlaps: new Set(), md: null, files: new Set() } as unknown as InspectInput).filter((i) => i.kind === 'resource')).toHaveLength(1);
  });
});
