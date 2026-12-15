import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { strip } from './designerApi';
import { History } from './ops';
import { pathTo, subReportLabel, viewOf } from './subreports';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra });

/** A master report with an inline sub-report in its report header and a banded one in its report footer. */
function doc(): DesignerDocument {
  const bands = (p: string) => [el(`${p}.0`, 'page-header', []), el(`${p}.1`, 'report-header', [el(`${p}.1.0`, 'label', undefined, { name: 'title' })]),
    el(`${p}.2`, 'relational-group', [el(`${p}.2.0`, 'group-header', []), el(`${p}.2.1`, 'group-data-body', [el(`${p}.2.1.1`, 'itemband', [])]), el(`${p}.2.2`, 'group-footer', [])]),
    el(`${p}.3`, 'report-footer', []), el(`${p}.4`, 'page-footer', []), el(`${p}.5`, 'watermark', [])];
  const inline = el('r.1.0', 'sub-report', bands('r.1.0'), { name: 'Top products', query: 'top', expressions: [{ id: 'f0', class: 'x', name: 'Total' }] });
  const banded = el('r.3.s0', 'sub-report', bands('r.3.s0'), { query: 'regions' });
  const master = el('r', 'master-report', [el('r.0', 'page-header', []), el('r.1', 'report-header', [inline]), el('r.2', 'relational-group', []), el('r.3', 'report-footer', [], { subreports: [banded] }), el('r.4', 'page-footer', []), el('r.5', 'watermark', [])],
    { name: 'Sales Summary', expressions: [{ id: 'f0', class: 'x', name: 'GrandTotal' }] });
  return { version: 1, path: '/s.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: master };
}

describe('a sub-report in its own tab (RD-6.1)', () => {
  it('is a view of the document with the sub-report as its report', () => {
    const d = doc();
    const v = viewOf(d, 'r.1.0');
    expect(v.report.id).toBe('r.1.0');
    expect(v.focus).toBe('r.1.0');
    expect(v.whole).toBe(d);
    expect(viewOf(d, 'r.3.s0').report.query).toBe('regions');
    expect(viewOf(d, 'nope')).toBe(d);
    expect(viewOf(d, 'r.1')).toBe(d); // not a sub-report
    expect(pathTo(d, 'r.3.s0').map(subReportLabel)).toEqual(['Sub-report (regions)']);
    expect(subReportLabel(viewOf(d, 'r.1.0').report)).toBe('Top products');
  });

  it("edits made in the view go to the whole document's history, functions to the sub-report's own", () => {
    const h = new History(doc());
    h.do({ kind: 'rename', id: 'r.1.0.1.0', name: 'subtitle' });
    h.do({ kind: 'addFunction', expression: { class: 'x.ItemSumFunction', name: 'Units' }, report: 'r.1.0' });
    h.do({ kind: 'functions', expressions: [], report: 'r.3.s0' });
    const v = viewOf(h.doc, 'r.1.0');
    expect(v.report.children![1].children![0].name).toBe('subtitle');
    expect(v.report.expressions!.map((x) => x.name)).toEqual(['Total', 'Units']);
    expect(h.doc.report.expressions!.map((x) => x.name)).toEqual(['GrandTotal']); // the master's own are untouched
    h.undo();
    h.undo();
    expect(viewOf(h.doc, 'r.1.0').report.expressions!.map((x) => x.name)).toEqual(['Total']);
  });

  it("is never sent as the view: the server gets the whole document", () => {
    const d = doc();
    const v = viewOf(d, 'r.1.0');
    expect(strip(v.whole!)).toBe(d);
    expect('focus' in strip(v)).toBe(false);
  });
});
