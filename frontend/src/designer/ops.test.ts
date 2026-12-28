/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { History, OpError, apply, newElement, type Op } from './ops';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (id: string, type: string, children?: DesignerElement[]): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}),
});

function doc(): DesignerDocument {
  return {
    version: 1,
    report: el('r', 'master-report', [
      el('r.0', 'page-header', [el('r.0.0', 'label'), el('r.0.1', 'text-field')]),
      el('r.1', 'report-header', [el('r.1.0', 'label'), el('r.1.1', 'band', [el('r.1.1.0', 'number-field')])]),
      el('r.2', 'relational-group', [el('r.2.0', 'group-header', [el('r.2.0.0', 'label')]), el('r.2.1', 'group-data-body', [el('r.2.1.0', 'itemband', [el('r.2.1.0.0', 'text-field'), el('r.2.1.0.1', 'number-field')])])]),
      el('r.3', 'page-footer', []),
    ]),
    parameters: [], bundle: [], opaqueValues: 0, path: '/x.prpt', fileVersion: '1', lastModified: 1,
  };
}

/** A small deterministic random generator, so a failure can be replayed. */
function rng(seed: number) {
  let s = seed;
  return () => ((s = (s * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff);
}

function all(e: DesignerElement, out: DesignerElement[] = []): DesignerElement[] {
  out.push(e);
  (e.children ?? []).forEach((c) => all(c, out));
  return out;
}

describe('designer edit operations and undo (RD-0.5)', () => {
  it('100 random operations undo to the original and redo to the same result', () => {
    const start = doc();
    const h = new History(start);
    const r = rng(42);
    const pick = <T,>(xs: T[]) => xs[Math.floor(r() * xs.length)];
    let applied = 0;
    for (let i = 0; applied < 100 && i < 1000; i++) {
      const els = all(h.doc.report);
      const bandsNow = els.filter((e) => ['page-header', 'report-header', 'group-header', 'itemband', 'page-footer', 'band'].includes(e.type));
      const leaves = els.filter((e) => !['master-report', 'relational-group', 'group-data-body', 'page-header', 'report-header', 'group-header', 'itemband', 'page-footer'].includes(e.type));
      const kind = Math.floor(r() * 7);
      let op: Op;
      if (kind === 0) op = { kind: 'attribute', id: pick(els).id, ns: CORE, name: pick(['value', 'field']), value: r() < 0.2 ? undefined : `v${i}` };
      else if (kind === 1) op = { kind: 'style', id: pick(els).id, name: pick(['font-size', 'x', 'paint']), value: r() < 0.2 ? undefined : String(i) };
      else if (kind === 2) op = { kind: 'rename', id: pick(els).id, name: r() < 0.2 ? undefined : `n${i}` };
      else if (kind === 3) op = { kind: 'insert', parent: pick(bandsNow).id, index: Math.floor(r() * 4), element: newElement(pick(['label', 'text-field', 'band'])) };
      else if (kind === 4 && leaves.length) op = { kind: 'delete', id: pick(leaves).id };
      else if (kind === 5 && leaves.length) op = { kind: 'move', id: pick(leaves).id, parent: pick(bandsNow).id, index: Math.floor(r() * 4) };
      else op = { kind: 'styleExpression', id: pick(els).id, name: 'visible', value: r() < 0.3 ? undefined : { class: 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression', properties: { formula: `=${i}>0` } } };
      try {
        h.do(op);
        applied++;
      } catch (e) {
        if (!(e instanceof OpError)) throw e; // e.g. a move into its own band: refused, nothing changes
      }
    }
    expect(applied).toBe(100);
    const end = structuredClone(h.doc);
    for (let i = 0; i < 100; i++) h.undo();
    expect(h.doc).toEqual(start);
    expect(h.canUndo).toBe(false);
    for (let i = 0; i < 100; i++) h.redo();
    expect(h.doc).toEqual(end);
  });

  it('never changes the document it was given', () => {
    const d = doc();
    const copy = structuredClone(d);
    apply(d, { kind: 'style', id: 'r.0.0', name: 'font-size', value: '20' });
    apply(d, { kind: 'delete', id: 'r.0.0' });
    expect(d).toEqual(copy);
  });

  it('refuses edits to the fixed structure', () => {
    const d = doc();
    expect(() => apply(d, { kind: 'delete', id: 'r.1' })).toThrow(OpError);
    expect(() => apply(d, { kind: 'move', id: 'r.2.0', parent: 'r.0', index: 0 })).toThrow(OpError);
    expect(() => apply(d, { kind: 'insert', parent: 'r.2', index: 0, element: newElement('label') })).toThrow(OpError);
    expect(() => apply(d, { kind: 'move', id: 'r.1.1', parent: 'r.1.1', index: 0 })).toThrow(OpError);
    expect(() => apply(d, { kind: 'style', id: 'nope', name: 'x', value: '1' })).toThrow(OpError);
  });

  it('a batch undoes as one step', () => {
    const h = new History(doc());
    h.do({ kind: 'batch', ops: [{ kind: 'style', id: 'r.0.0', name: 'x', value: '10' }, { kind: 'style', id: 'r.0.1', name: 'x', value: '10' }] });
    h.undo();
    expect(h.doc).toEqual(doc());
  });

  it('tracks unsaved changes across save, undo and redo', () => {
    const h = new History(doc());
    expect(h.dirty).toBe(false);
    h.do({ kind: 'rename', id: 'r.0.0', name: 'a' });
    expect(h.dirty).toBe(true);
    h.saved('2', 2);
    expect(h.dirty).toBe(false);
    expect(h.doc.fileVersion).toBe('2');
    h.undo();
    expect(h.dirty).toBe(true);
    h.redo();
    expect(h.dirty).toBe(false);
    h.undo();
    h.do({ kind: 'rename', id: 'r.0.0', name: 'b' }); // the saved state is now unreachable
    h.undo();
    expect(h.dirty).toBe(true);
  });

  it('refuses edits inside read-only parts but moves or deletes them whole (RD-0.6)', () => {
    const d = doc();
    const toc = el('r.1.2', 'toc', [el('r.1.2.0', 'label')]);
    toc.readOnly = 'Editing table of contents (RD-11) comes in a later release';
    d.report.children![1].children!.push(toc);
    expect(() => apply(d, { kind: 'style', id: 'r.1.2', name: 'x', value: '1' })).toThrow(OpError);
    expect(() => apply(d, { kind: 'rename', id: 'r.1.2.0', name: 'inside' })).toThrow(OpError);
    expect(() => apply(d, { kind: 'delete', id: 'r.1.2.0' })).toThrow(OpError);
    expect(() => apply(d, { kind: 'insert', parent: 'r.1', index: 0, element: { ...newElement('toc'), readOnly: 'x' } })).toThrow(OpError);
    const moved = apply(d, { kind: 'move', id: 'r.1.2', parent: 'r.0', index: 0 }).doc;
    expect(moved.report.children![0].children![0].id).toBe('r.1.2');
    expect(apply(d, { kind: 'delete', id: 'r.1.2' }).doc.report.children![1].children!.length).toBe(2);
  });
});

describe('Quick changes in the undo history (CWBA-383)', () => {
  const named = (id: string, name: string): DesignerDocument => ({ path: '/a.prpt', fileVersion: '1', lastModified: 1, report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [{ id, type: 'label', name, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} }] } }) as unknown as DesignerDocument;
  const name = (h: History) => h.doc.report.children![0].name;
  const rename = (id: string, to: string): Op => ({ kind: 'rename', id, name: to }) as Op;

  it('one history over both modes and a save; an edit from before the first Quick change gets the new id', () => {
    const h = new History(named('r.0', 'a'));
    h.do(rename('r.0', 'b'));
    h.quick(named('q:x', 'c'), { doc: named('q:x', 'b'), ids: { op: (o) => ({ ...o, id: 'q:x' }) as Op } });
    h.do(rename('q:x', 'd'));
    h.saved('2', 2);
    expect(h.dirty).toBe(false);
    const seen = [];
    while (h.canUndo) { h.undo(); seen.push(name(h)); }
    expect(seen).toEqual(['c', 'b', 'a']);
    expect([h.doc.fileVersion, h.doc.report.children![0].id, h.dirty]).toEqual(['2', 'q:x', true]);
    while (h.canRedo) h.redo();
    expect([name(h), h.dirty, h.doc.fileVersion]).toEqual(['d', false, '2']);
  });

  it('drops older steps that can’t be named any more', () => {
    const h = new History(named('r.0', 'a'));
    h.do(rename('r.0', 'b'));
    h.quick(named('q:x', 'c'), { doc: named('q:x', 'b'), ids: null });
    h.undo();
    expect([name(h), h.canUndo, h.dirty]).toEqual(['b', false, true]);
  });
});
