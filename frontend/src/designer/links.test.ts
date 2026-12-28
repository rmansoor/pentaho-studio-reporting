/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerElement } from './designerApi';
import { drilldownFormula, linkOf, linkOps, linkReason, parseDrilldown } from './links';
import { History } from './ops';

const el = (extra: Partial<DesignerElement> = {}): DesignerElement => ({ id: 'e', type: 'text-field', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...extra });
const formula = (f: string) => ({ 'href-target': { class: 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression', properties: { formula: f } } });

/** The exact text the dialog writes for this drill-down (DrilldownLinksTest checks the server accepts it). */
export const WRITTEN = '=DRILLDOWN("local-sugar"; NA(); {"::pentaho-path"; "/public/Steel%20Wheels/Reports/Inventory.prpt" | "line"; [PRODUCTLINE] | "note"; "it""s"})';
/** And for Studio content, as Quick reports' links are written (DrillLinks). */
export const WRITTEN_STUDIO = '=DRILLDOWN("generic-url"; ENV("pentahoBaseURL") & "api/repos/:home:suzy:My%20Orders.xtable/xtable.view"; {"Region"; [REGION]})';

describe('links (RD-7.3)', () => {
  it('writes a drill-down the server accepts, and reads it back', () => {
    const f = drilldownFormula('/public/Steel Wheels/Reports/Inventory.prpt', [{ name: 'line', value: '[PRODUCTLINE]' }, { name: 'note', value: '"it""s"' }, { name: ' ', value: '' }]);
    expect(f).toBe(WRITTEN);
    const s = drilldownFormula('/home/suzy/My Orders.xtable', [{ name: 'Region', value: '[REGION]' }]);
    expect(s).toBe(WRITTEN_STUDIO);
    expect(parseDrilldown(s)).toEqual({ profile: 'generic-url', path: '/home/suzy/My Orders.xtable', params: [{ name: 'Region', value: '[REGION]' }] });
    expect(parseDrilldown(f)).toEqual({ profile: 'local-sugar', path: '/public/Steel Wheels/Reports/Inventory.prpt', params: [{ name: 'line', value: '[PRODUCTLINE]' }, { name: 'note', value: '"it""s"' }] });
  });

  it("reads Report Designer's older drill-downs (the Steel Wheels samples)", () => {
    const d = parseDrilldown('=DRILLDOWN("local-prpt"; NA(); {"::TabName"; [PRODUCTNAME] | "::TabActive"; TRUE() | "solution"; "steel-wheels" | "path"; "reports" | "name"; "Inventory.prpt" | "line"; [PRODUCTLINE]})');
    expect(d?.path).toBe('/steel-wheels/reports/Inventory.prpt');
    expect(d?.params.map((p) => p.name)).toEqual(['::TabName', '::TabActive', 'line']);
    expect(parseDrilldown('="https://x/?id=" & [ID]')).toBeNull();
  });

  it('shows what an element links to', () => {
    expect(linkOf(el()).kind).toBe('none');
    expect(linkOf(el({ styles: { 'href-target': 'https://example.com', 'href-title': 'More', 'href-html-window': '_blank' } }))).toMatchObject({ kind: 'url', url: 'https://example.com', title: 'More', window: '_blank' });
    expect(linkOf(el({ styleExpressions: formula(WRITTEN) }))).toMatchObject({ kind: 'report', path: '/public/Steel Wheels/Reports/Inventory.prpt' });
    expect(linkOf(el({ styleExpressions: formula('="https://x/?id=" & [ID]') })).kind).toBe('formula');
  });

  it('changes a link in one undo step, keeping an older drill-down as written when only the tooltip changes', () => {
    const legacy = '=DRILLDOWN("local-prpt"; NA(); {"solution"; "steel-wheels" | "path"; "reports" | "name"; "Inventory.prpt"})';
    const e = el({ styleExpressions: formula(legacy) });
    const ops = linkOps(e, { ...linkOf(e), title: 'Open the inventory' });
    expect(ops).toEqual([{ kind: 'style', id: 'e', name: 'href-title', value: 'Open the inventory' }]);

    const doc = { version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
      report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [el({ styles: { 'href-target': 'https://old' } })] } };
    const h = new History(doc);
    const target = h.doc.report.children![0];
    h.do({ kind: 'batch', ops: linkOps(target, { ...linkOf(target), kind: 'report', path: '/home/suzy/Orders.xtable', params: [{ name: 'Region', value: '[REGION]' }] }) });
    const after = h.doc.report.children![0];
    expect(after.styles['href-target']).toBeUndefined();
    expect(linkOf(after)).toMatchObject({ kind: 'report', path: '/home/suzy/Orders.xtable' });
    h.undo();
    expect(h.doc.report.children![0].styles['href-target']).toBe('https://old');
    // no link: everything goes
    expect(linkOps(after, { ...linkOf(after), kind: 'none' }).map((o) => o.kind)).toEqual(['styleExpression']);
  });

  it('says what is missing', () => {
    const base = linkOf(el());
    expect(linkReason({ ...base, kind: 'url', url: 'javascript:alert(1)' })).toMatch(/web address/);
    expect(linkReason({ ...base, kind: 'report', path: '' })).toMatch(/Choose/);
    expect(linkReason({ ...base, kind: 'report', path: '/a/run.xaction' })).toMatch(/\.prpt/);
    expect(linkReason({ ...base, kind: 'report', path: '/a/b.prpt', params: [{ name: 'X', value: '' }] })).toMatch(/value/);
    expect(linkReason({ ...base, kind: 'report', path: '/a/b.prpt' })).toBeNull();
  });
});
