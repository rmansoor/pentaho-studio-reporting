/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { changesData, described, editedHere, handEdit } from './dataChange';
import { apply } from './ops';
import type { DesignerDocument, DesignerElement } from './designerApi';

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });

describe('what changes a report’s data (CWBA-384)', () => {
  const sub = el('s', 'sub-report', { query: 'b', inputMappings: [] });
  const doc = { path: '/a.prpt', report: el('r', 'master-report', { query: 'a', dataSources: [], children: [el('h', 'report-header', { children: [el('l', 'label')], subreports: [sub] })] }) } as unknown as DesignerDocument;

  it('a query, a sub-report’s parameters, and adding or removing a sub-report, also inside a batch', () => {
    expect(changesData(doc, { kind: 'data', id: 'r', dataSources: [], query: 'c' })).toBe(true);
    expect(changesData(doc, { kind: 'mappings', id: 's', inputMappings: [{ name: 'x', alias: 'x' }], exportMappings: [] })).toBe(true);
    expect(changesData(doc, { kind: 'batch', ops: [{ kind: 'subreports', band: 'h', subreports: [] }] })).toBe(true);
  });

  it('not the layout, the same data again, or an edit that can’t be made', () => {
    expect(changesData(doc, { kind: 'rename', id: 'l', name: 'n' })).toBe(false);
    expect(changesData(doc, { kind: 'data', id: 'r', dataSources: [], query: 'a' })).toBe(false);
    expect(changesData(doc, { kind: 'data', id: 'gone', dataSources: [], query: 'c' })).toBe(false);
  });
});

describe('what is a hand edit of the layout (CWBA-383, 3a)', () => {
  const el = (id: string, type: string, children?: DesignerElement[]): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}) });
  const base = { path: '/a.prpt', report: el('r', 'master-report', [el('h', 'report-header', [el('a', 'label'), el('b', 'label')])]) } as unknown as DesignerDocument;
  const q = described(base, { mode: 'quick', hasSettings: true, reasons: [] });

  it('an element added, deleted or moved; not a look, a size or a name', () => {
    expect(editedHere(q)).toBe(false);
    expect(editedHere(apply(q, { kind: 'move', id: 'b', parent: 'h', index: 0 }).doc)).toBe(true);
    expect(editedHere(apply(q, { kind: 'delete', id: 'a' }).doc)).toBe(true);
    expect(editedHere(apply(q, { kind: 'style', id: 'a', name: 'font-size', value: '14' }).doc)).toBe(false);
    expect(editedHere(apply(q, { kind: 'rename', id: 'a', name: 'x' }).doc)).toBe(false);
    expect(handEdit(q, { kind: 'batch', ops: [{ kind: 'rename', id: 'a', name: 'x' }, { kind: 'move', id: 'b', parent: 'h', index: 0 }] })).toEqual({ code: 'moved', name: 'label' });
  });

  it('only for a layout Quick made, as the server last said', () => {
    const hand = described(base, { mode: 'designer', hasSettings: true, reasons: [] });
    expect(editedHere(apply(hand, { kind: 'delete', id: 'a' }).doc)).toBe(false);
  });
});
