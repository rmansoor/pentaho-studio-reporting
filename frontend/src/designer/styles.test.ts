/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerMetadata } from './designerApi';
import type { StyleInfo } from './properties';
import { withRules } from './canvasStyle';
import { History } from './ops';
import { upload, usersOf } from './resources';
import {
  allRules, classNames, moved, newStyleFile, ruledValue, selectorProblem, setStyle, styleRows, withRule, type StyleRule,
} from './styles';

const md = {
  locale: 'en', elements: [],
  styles: [
    { name: 'font-size', label: 'Font size', group: 'Text', type: 'java.lang.Integer' },
    { name: 'font-bold', label: 'Bold', group: 'Text', type: 'java.lang.Boolean' },
    { name: 'paint', label: 'Text colour', group: 'Text', type: 'java.awt.Color' },
    { name: 'gone', label: 'Old', deprecated: true, type: 'java.lang.String' },
  ] as StyleInfo[],
} as unknown as DesignerMetadata & { styles: StyleInfo[] };

const rules: StyleRule[] = [
  { id: '0', selectors: '.header1', styles: { 'font-size': '20', 'font-bold': 'true' } },
  { id: '1', selectors: 'report-header label.important, .note', styles: { paint: 'red' } },
];
const doc = (): DesignerDocument => ({
  version: 1, report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} },
  parameters: [], bundle: [], opaqueValues: 0, path: '/p.prpt', fileVersion: '1', lastModified: 0,
  resources: [{ path: 'brand.prptstyle', mimeType: 'text/xml', size: 10, rules: [{ id: '0', selectors: '.brand', styles: {} }] }],
  stylesheet: { rules, reference: 'brand.prptstyle' },
});

describe('stylesheet model (RD-10.1)', () => {
  it('checks a selector before the server reads it', () => {
    expect(selectorProblem('label')).toBeNull();
    expect(selectorProblem('text-field[field="CUSTOMERNAME"]')).toBeNull();
    expect(selectorProblem(' ')).toMatch(/needs a selector/);
    expect(selectorProblem('label[field="x"')).toMatch(/left open/);
    expect(selectorProblem('a,,b')).toMatch(/empty part/);
    expect(selectorProblem('x'.repeat(1001))).toMatch(/at most/);
  });

  it('lists the style classes the report and its style file name', () => {
    expect(classNames(allRules(doc()))).toEqual(['brand', 'header1', 'important', 'note']);
  });

  it('sets, converts and removes a rule style with the property editors', () => {
    const rows = styleRows(md);
    expect(rows.map((r) => r.name)).toEqual(['font-bold', 'font-size', 'paint']);
    const size = rows.find((r) => r.name === 'font-size')!;
    const r = setStyle(rules[0], size, '24');
    expect(r).toMatchObject({ styles: { 'font-size': '24', 'font-bold': 'true' } });
    expect(setStyle(rules[0], size, 'big')).toHaveProperty('error');
    expect(setStyle(rules[0], size, '')).toMatchObject({ styles: { 'font-bold': 'true' } });
    expect((setStyle(rules[0], size, '') as StyleRule).styles).not.toHaveProperty('font-size');
  });

  it('adds, removes and moves rules', () => {
    const added = withRule(rules, 2, { selectors: 'label', styles: {} });
    expect(added.map((r) => r.selectors)).toEqual(['.header1', 'report-header label.important, .note', 'label']);
    expect(withRule(added, 0, null).map((r) => r.id)).toEqual(['1', undefined]);
    expect(moved(rules, 1, -1).map((r) => r.id)).toEqual(['1', '0']);
    expect(moved(rules, 0, -1)).toBe(rules);
  });

  it('makes a new style file with a name the server takes', () => {
    expect(newStyleFile([], 'Corporate look')).toMatchObject({ path: 'Corporate_look.prptstyle', rules: [] });
    expect(newStyleFile(doc().resources!, 'brand')).toHaveProperty('error');
    expect(newStyleFile([], ' ')).toHaveProperty('error');
  });

  it('uploads a style file as one, and keeps a used one from being deleted', async () => {
    expect(await upload(new File(['<style-definition/>'], 'Brand.prptstyle'), 'Brand.prptstyle')).toMatchObject({ path: 'Brand.prptstyle', mimeType: 'text/xml' });
    expect(await upload(new File(['x'], 'x.png', { type: 'image/png' }), 'x.png', 'brand.prptstyle')).toHaveProperty('error');
    const d = doc();
    expect(usersOf(d, d.resources![0], d.resources!)).toEqual(["The report's stylesheet"]);
  });

  it('is an undo step', () => {
    const h = new History(doc());
    h.do({ kind: 'stylesheet', stylesheet: { rules: [], reference: null } });
    expect(h.doc.stylesheet).toEqual({ rules: [], reference: null });
    h.undo();
    expect(h.doc.stylesheet?.rules).toHaveLength(2);
  });

  it('puts rule styles under an element own, for the canvas and the property sheet', () => {
    const ruled = { e1: { 'font-size': { value: '20', rule: '.header1' }, paint: { value: 'red', rule: '.note' } } };
    const el = { id: 'e1', type: 'label', attributes: {}, styles: { paint: 'blue' }, attributeExpressions: {}, styleExpressions: {} };
    expect(withRules(el, ruled).styles).toEqual({ 'font-size': '20', paint: 'blue' });
    expect(withRules({ ...el, id: 'e2' }, ruled)).toEqual({ ...el, id: 'e2' });
    expect(ruledValue(ruled, 'e1', 'font-size')).toEqual({ value: '20', rule: '.header1' });
    expect(ruledValue(undefined, 'e1', 'font-size')).toBeNull();
  });
});

describe('undo after a save (RD-10.1)', () => {
  it("gives an older state's rules the places the save gave them", async () => {
    const { SavedIds } = await import('./savedIds');
    const sent = doc();
    // the save kept both rules; a third one, added before, is saved at place 2
    sent.stylesheet = { ...sent.stylesheet!, rules: [...rules, { selectors: 'label', styles: {} }] };
    const saved = structuredClone(sent);
    saved.stylesheet!.rules = saved.stylesheet!.rules.map((r, i) => ({ ...r, id: String(i) }));
    const ids = SavedIds.between(sent, saved)!;
    // an older state had rule 1 first and a rule 5 that was removed before the save
    const older = { kind: 'stylesheet' as const, stylesheet: { reference: null, rules: [rules[1], { id: '5', selectors: '.x', styles: {} }, rules[0]] } };
    const mapped = ids.op(older);
    expect(mapped.kind === 'stylesheet' && mapped.stylesheet.rules.map((r) => r.id)).toEqual(['1', undefined, '0']);
  });
});
