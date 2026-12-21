import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { strip } from './designerApi';
import { History } from './ops';
import { BANDED_IN, isUnsaved, mappingsReason, newSubReport, newSubReportName, parentReport, passesAll, pathTo, subReportLabel, viewOf } from './subreports';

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

describe('adding and removing sub-reports (RD-6.1 part 2)', () => {
  const band = (id: string, type: string, extra: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], ...extra });

  it('builds the skeleton the server lays onto the engine’s default parts, in order', () => {
    const s = newSubReport('Sub-report 1', true);
    const shape = (e: DesignerElement): unknown => [e.type, ...(e.children ?? []).map(shape)];
    expect(shape(s)).toEqual(['sub-report', ['page-header'], ['report-header'],
      ['relational-group', ['group-header'], ['group-data-body', ['details-header'], ['itemband'], ['no-data-band'], ['details-footer']], ['group-footer']],
      ['report-footer'], ['page-footer'], ['watermark']]);
    const ids: string[] = [];
    const walk = (e: DesignerElement) => { ids.push(e.id); (e.children ?? []).forEach(walk); };
    walk(s);
    expect(ids.every((i) => i.startsWith('new:'))).toBe(true);
    expect(new Set(ids).size).toBe(ids.length);
    expect(s.styles['min-width']).toBe('300.0');
    expect(newSubReport('B', false).styles).toEqual({});
    expect(isUnsaved(s.id)).toBe(true);
    expect(isUnsaved('r.i0')).toBe(false);
  });

  it('names a new one after those taken, inline or banded, at any depth', () => {
    const report = band('r', 'master-report', { children: [band('rh', 'report-header', {
      children: [band('a', 'sub-report', { name: 'Sub-report 1' })], subreports: [band('b', 'sub-report', { name: 'Sub-report 2' })] })] });
    expect(newSubReportName(report)).toBe('Sub-report 3');
  });

  it('adds and removes a band’s banded sub-reports as one undoable step', () => {
    const doc = { version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
      report: band('r', 'master-report', { children: [band('rf', 'report-footer')] }) } as unknown as DesignerDocument;
    const h = new History(doc);
    const sub = newSubReport('Banded', false);
    h.do({ kind: 'subreports', band: 'rf', subreports: [sub] });
    expect(h.doc.report.children![0].subreports!.map((s) => s.name)).toEqual(['Banded']);
    h.do({ kind: 'subreports', band: 'rf', subreports: [] });
    expect(h.doc.report.children![0].subreports).toBeUndefined();
    h.undo();
    expect(h.doc.report.children![0].subreports!.map((s) => s.id)).toEqual([sub.id]);
    h.undo();
    expect(h.doc.report.children![0].subreports).toBeUndefined();
  });

  it('offers banded sub-reports after the bands Report Designer allows', () => {
    expect(BANDED_IN.has('report-footer') && BANDED_IN.has('itemband') && BANDED_IN.has('group-header')).toBe(true);
    expect(BANDED_IN.has('page-header') || BANDED_IN.has('watermark')).toBe(false);
  });
});

describe("a sub-report's parameters (RD-6.2)", () => {
  it('change as one undoable step, of that sub-report only', () => {
    const h = new History(doc());
    h.do({ kind: 'mappings', id: 'r.1.0', inputMappings: [{ name: 'PRODUCTLINE', alias: 'LINE' }], exportMappings: [{ name: 'TOP', alias: 'Total' }] });
    expect(viewOf(h.doc, 'r.1.0').report.inputMappings).toEqual([{ name: 'PRODUCTLINE', alias: 'LINE' }]);
    expect(viewOf(h.doc, 'r.1.0').report.exportMappings).toEqual([{ name: 'TOP', alias: 'Total' }]);
    expect(viewOf(h.doc, 'r.3.s0').report.inputMappings).toBeUndefined();
    h.undo();
    expect(viewOf(h.doc, 'r.1.0').report.inputMappings).toEqual([]);
    expect(() => h.do({ kind: 'mappings', id: 'r', inputMappings: [], exportMappings: [] })).toThrow("isn't a sub-report");
  });

  it('come from the report around it, at any depth', () => {
    const d = doc();
    d.report.children![1].children![0].children![1].children!.push(el('r.1.0.1.1', 'sub-report', []));
    expect(parentReport(viewOf(d, 'r.1.0'))!.id).toBe('r');
    expect(parentReport(viewOf(d, 'r.1.0.1.1'))!.id).toBe('r.1.0');
    expect(parentReport(d)).toBeNull();
  });

  it('start as every field, as in Report Designer', () => {
    expect(passesAll(newSubReport('A', true).inputMappings)).toBe(true);
    expect(passesAll([{ name: 'A', alias: 'A' }])).toBe(false);
  });

  it('follow the rules of the server', () => {
    const m = (name: string, alias: string) => ({ name, alias });
    expect(mappingsReason([m('A', 'X'), m('A', 'Y')], true)).toBeNull();
    expect(mappingsReason([m('A', 'X'), m('B', 'X')], true)).toContain('set X');
    expect(mappingsReason([m('A', 'A'), m('A', 'A')], false)).toContain('set A');
    expect(mappingsReason([m('A', 'X')], false)).toContain("can't be renamed");
    expect(mappingsReason([m('*', '*')], false)).toContain('Choose the fields');
    expect(mappingsReason([m('A', 'X')], false, [m('A', 'X')])).toBeNull(); // already in the file
    expect(mappingsReason([m('A', '')], true)).toContain('needs a field');
    expect(mappingsReason([m('*', 'X')], true)).toContain('every field');
    expect(mappingsReason([m('A', 'env::username')], true)).toContain('system value');
    expect(mappingsReason([m('env::username', 'WHO')], true)).toBeNull();
    expect(mappingsReason([m('A', 'env::username')], true, [m('A', 'env::username')])).toBeNull(); // already in the file
  });
});
