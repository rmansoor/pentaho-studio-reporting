import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { History } from './ops';
import { SavedIds } from './savedIds';

const el = (id: string, type: string, children?: DesignerElement[], more: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...more });
const doc = (report: DesignerElement): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, report, parameters: [], bundle: [] } as unknown as DesignerDocument);

/** What the server does on a save: the same document, with each id its place. */
function reread(d: DesignerDocument): DesignerDocument {
  const at = (e: DesignerElement, id: string): DesignerElement => ({
    ...structuredClone(e), id,
    ...(e.children ? { children: e.children.map((c, i) => at(c, `${id}.${i}`)) } : {}),
    ...(e.subreports ? { subreports: e.subreports.map((c, i) => at(c, `${id}.s${i}`)) } : {}),
    ...(e.expressions ? { expressions: e.expressions.map((x, i) => ({ ...x, id: `f${i}` })) } : {}),
    ...(e.dataSources ? { dataSources: e.dataSources.map((x, i) => ({ ...x, id: `d${i}` })) } : {}),
  });
  return { ...d, report: at(d.report, 'r') };
}

function save(h: History, sent = h.doc) {
  const ids = SavedIds.between(sent, reread(sent))!;
  h.renumber(ids);
  h.saved('2', 2);
  return ids;
}

const start = () => new History(doc(el('r', 'master-report', [
  el('r.0', 'report-header', [el('r.0.0', 'label', undefined, { name: 'A' }), el('r.0.1', 'rectangle', undefined, { name: 'B' }), el('r.0.2', 'label', undefined, { name: 'C' })]),
  el('r.1', 'report-footer', []),
], { expressions: [{ id: 'f0', class: 'x', name: 'one' }, { id: 'f1', class: 'x', name: 'two' }], dataSources: [{ id: 'd0' }, { id: 'd1' }] as DesignerElement['dataSources'] })));
const band = (h: History, i = 0) => h.doc.report.children![i].children!.map((e) => `${e.id}=${e.name}`);

describe('ids after a save', () => {
  it('follow the elements to their new places', () => {
    const h = start();
    h.do({ kind: 'delete', id: 'r.0.0' });
    const ids = save(h);
    expect(band(h)).toEqual(['r.0.0=B', 'r.0.1=C']);
    expect(ids.id('r.0.2')).toBe('r.0.1');
    h.do({ kind: 'rename', id: 'r.0.1', name: 'C2' });
    expect(band(h)).toEqual(['r.0.0=B', 'r.0.1=C2']);
  });

  it('undo across a save names the same elements, and adds a deleted one as new', () => {
    const h = start();
    h.do({ kind: 'rename', id: 'r.0.2', name: 'C2' });
    h.do({ kind: 'rename', id: 'r.0.0', name: 'A2' });
    h.do({ kind: 'delete', id: 'r.0.0' });
    save(h);
    h.undo();
    const back = h.doc.report.children![0].children!;
    expect(back.map((e) => e.name)).toEqual(['A2', 'B', 'C2']);
    expect(back[0].id).toMatch(/^new:/);
    h.undo();
    h.undo();
    expect(h.doc.report.children![0].children!.map((e) => e.name)).toEqual(['A', 'B', 'C']);
    h.redo();
    h.redo();
    h.redo();
    expect(band(h)).toEqual(['r.0.0=B', 'r.0.1=C2']);
    expect(h.dirty).toBe(false);
  });

  it('saved new elements get their place; those added during the save stay new', () => {
    const h = start();
    h.do({ kind: 'insert', parent: 'r.0', index: 0, element: el('new:1', 'label', undefined, { name: 'N' }) });
    const sent = h.doc;
    h.do({ kind: 'insert', parent: 'r.1', index: 0, element: el('new:2', 'label', undefined, { name: 'M' }) });
    save(h, sent);
    expect(band(h)).toEqual(['r.0.0=N', 'r.0.1=A', 'r.0.2=B', 'r.0.3=C']);
    expect(band(h, 1)).toEqual(['new:2=M']);
  });

  it('moves between bands, functions and data sources too', () => {
    const h = start();
    h.do({ kind: 'move', id: 'r.0.0', parent: 'r.1', index: 0 });
    h.do({ kind: 'functions', expressions: [{ id: 'f1', class: 'x', name: 'two' }] });
    h.do({ kind: 'data', id: 'r', dataSources: [{ id: 'd1' }] as never, query: null });
    save(h);
    expect(band(h, 1)).toEqual(['r.1.0=A']);
    expect(h.doc.report.expressions!.map((x) => `${x.id}=${x.name}`)).toEqual(['f0=two']);
    expect(h.doc.report.dataSources!.map((x) => x.id)).toEqual(['d0']);
    h.undo();
    h.undo();
    expect(h.doc.report.expressions!.map((x) => x.name)).toEqual(['one', 'two']);
    expect(h.doc.report.expressions![1].id).toBe('f0');
    h.undo();
    expect(band(h)).toEqual(['r.0.0=A', 'r.0.0=B', 'r.0.1=C'].map((x, i) => (i ? x : `${ids(h)}=A`)));
  });

  it('gives up when the saved file has another shape', () => {
    const h = start();
    expect(SavedIds.between(h.doc, doc(el('r', 'master-report', [])))).toBeNull();
  });
});

const ids = (h: History) => h.doc.report.children![0].children![0].id;
