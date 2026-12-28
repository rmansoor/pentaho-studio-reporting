/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { apply } from './ops';
import { CORE, fromUnit, pageOf, pageOp, pageReason, paperName, propertyOps, propertyReason, toUnit } from './reportSettings';

const report = (page?: unknown): DesignerElement => ({
  id: 'r', type: 'master-report', attributes: page ? { [CORE]: { 'page-definition': page as { [k: string]: unknown } } } : {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [],
});
const letter = { $page: { class: 'org.pentaho.reporting.engine.classic.core.SimplePageDefinition', pages: [{ width: 612, height: 792, imageableX: 72, imageableY: 36, imageableWidth: 468, imageableHeight: 720, orientation: 'portrait' }] } };
const doc = (r: DesignerElement): DesignerDocument => ({ version: 1, report: r, parameters: [], bundle: [], opaqueValues: 0, path: '/a.prpt', fileVersion: null, lastModified: 0, properties: { title: 'Old' } });

describe('report settings', () => {
  it('reads the page setup as paper and margins', () => {
    expect(pageOf(report(letter))).toEqual({ width: 612, height: 792, left: 72, top: 36, right: 72, bottom: 36, orientation: 'portrait' });
    expect(paperName({ width: 612, height: 792 })).toBe('Letter');
    expect(paperName({ width: 600, height: 800 })).toBe('Custom');
    const two = { $page: { pages: [letter.$page.pages[0], letter.$page.pages[0]] } };
    expect(pageOf(report(two))).toBeNull();
  });

  it('writes a page setup back as the engine keeps it, keeping its class, undoably', () => {
    const r = report(letter);
    const op = pageOp(r, { width: 595, height: 842, left: 36, top: 36, right: 36, bottom: 36, orientation: 'landscape' });
    const { doc: next, inverse } = apply(doc(r), op);
    const v = next.report.attributes[CORE]['page-definition'] as unknown as typeof letter;
    expect(v.$page.class).toBe(letter.$page.class);
    expect(v.$page.pages[0]).toEqual({ width: 595, height: 842, imageableX: 36, imageableY: 36, imageableWidth: 523, imageableHeight: 770, orientation: 'landscape' });
    expect(apply(next, inverse).doc.report.attributes[CORE]['page-definition']).toEqual(letter);
  });

  it('refuses page sizes and margins outside the bounds', () => {
    const ok = { width: 612, height: 792, left: 72, top: 72, right: 72, bottom: 72, orientation: 'portrait' as const };
    expect(pageReason(ok)).toBeNull();
    for (const bad of [{ width: 0 }, { width: -612 }, { height: 20 }, { width: 100_000 }, { left: -1 }, { top: Number.NaN }, { left: 300, right: 300 }, { top: 400, bottom: 380 }]) {
      expect(pageReason({ ...ok, ...bad }), JSON.stringify(bad)).not.toBeNull();
    }
  });

  it('converts units', () => {
    expect(toUnit(72, 'in')).toBe(1);
    expect(toUnit(72, 'mm')).toBe(25.4);
    expect(fromUnit(25.4, 'mm')).toBeCloseTo(72);
  });

  it('turns property edits into undoable operations; empty clears', () => {
    const d = doc(report());
    const ops = propertyOps(d, { title: '', author: 'Finance', htmlEncoding: 'UTF-8' });
    expect(ops).toEqual([{ kind: 'property', name: 'title', value: undefined }, { kind: 'property', name: 'author', value: 'Finance' }, { kind: 'property', name: 'htmlEncoding', value: 'UTF-8' }]);
    const { doc: next, inverse } = apply(d, { kind: 'batch', ops });
    expect(next.properties).toEqual({ author: 'Finance', htmlEncoding: 'UTF-8' });
    expect(apply(next, inverse).doc.properties).toEqual({ title: 'Old' });
    expect(propertyOps(d, { title: 'Old' })).toEqual([]);
  });

  it('checks encodings and lengths', () => {
    expect(propertyReason('htmlEncoding', 'x-evil')).not.toBeNull();
    expect(propertyReason('csvEncoding', 'UTF-16')).toBeNull();
    expect(propertyReason('title', 't'.repeat(501))).not.toBeNull();
    expect(propertyReason('description', 'd'.repeat(5000))).toBeNull();
  });
});
