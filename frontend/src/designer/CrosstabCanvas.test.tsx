/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { CORE } from './canvasStyle';
import { CrosstabCanvas } from './CrosstabCanvas';
import { WIZARD, XT, crosstabParts, fixedInCrosstab, partsOutdated } from './crosstab';
import type { DesignerDocument, DesignerElement, DocValue } from './designerApi';
import { History, OpError } from './ops';
import { SavedIds } from './savedIds';
import { pathTo, viewOf } from './subreports';

let n = 0;
const el = (type: string, children?: DesignerElement[], attributes: Record<string, Record<string, DocValue>> = {}, more: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id: `${type}-${n++}`, type, attributes, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...more });
const title = (f: string, text = f) => el('label', undefined, { [CORE]: { value: text }, [WIZARD]: { 'label-for': f } });
const value = (f: string) => el('number-field', undefined, { [CORE]: { field: f } });
const cell = (xt: Record<string, string> = {}) => el('crosstab-cell', [value('V')], { [XT]: xt });

/** As the server gives one with a row, a column and totals on both. */
function crosstab(): DesignerElement {
  n = 0;
  const cells = el('crosstab-cell-body', [el('details-header', [title('V', 'Value')]), cell(), cell({ 'column-field': 'YEAR' }), cell({ 'row-field': 'AREA' }), cell({ 'row-field': 'AREA', 'column-field': 'YEAR' })]);
  const column = el('crosstab-column-group', [el('crosstab-title-header', [title('YEAR')]), el('crosstab-header', [value('YEAR')]), el('crosstab-summary-header', [title('YEAR', 'All years')]), cells], { [CORE]: { field: 'YEAR' } });
  const row = el('crosstab-row-group', [el('crosstab-title-header', [title('AREA', 'Area')]), el('crosstab-header', [value('AREA')]), el('crosstab-summary-header', [title('AREA', 'All areas')]), el('crosstab-column-group-body', [column])], { [CORE]: { field: 'AREA' } });
  return el('crosstab-report', [el('page-header', []), el('crosstab', [el('group-header', []), el('crosstab-row-group-body', [row]), el('group-footer', [])])], {}, {
    id: 'x', query: 'q',
    crosstab: { rows: [{ field: 'AREA', title: 'Area', totals: true }], columns: [{ field: 'YEAR', title: 'YEAR', totals: true }], others: [], measures: [{ field: 'V' }] },
  });
}
const doc = (x: DesignerElement): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, parameters: [], bundle: [], opaqueValues: 0,
  report: el('master-report', [el('report-header', [], {}, { id: 'h', subreports: [x] })], {}, { id: 'r' }) }) as DesignerDocument;
const at = (x: DesignerElement, type: string, i = 0): DesignerElement => {
  const all: DesignerElement[] = [];
  const walk = (e: DesignerElement) => { if (e.type === type) all.push(e); e.children?.forEach(walk); };
  walk(x);
  return all[i];
};

describe('a crosstab in its own tab', () => {
  let root: ReturnType<typeof createRoot>;
  const render = (node: ReactNode) => act(async () => root.render(node));
  const cells = () => [...document.querySelectorAll<HTMLElement>('td[aria-label]')];
  const cellOf = (name: string) => cells().find((c) => c.getAttribute('aria-label') === name)!;
  beforeEach(() => {
    const host = document.createElement('div');
    document.body.appendChild(host);
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    document.body.innerHTML = '';
  });

  it('shows each header and cell once, by its fields', async () => {
    const x = crosstab();
    let selected: string[] = [];
    await render(<CrosstabCanvas report={x} zoom={1} selection={[]} onSelect={(ids) => { selected = ids; }} onEdit={() => {}} />);
    expect(cells().map((c) => c.getAttribute('aria-label'))).toEqual(['Title of YEAR', 'YEAR', 'Total of YEAR', 'Title of AREA', 'Measure titles',
      'Measure titles, total of YEAR', 'AREA', 'Values', 'Values, total of YEAR', 'Total of AREA', 'Total of AREA: values', 'Total of AREA and YEAR']);
    expect(cellOf('Total of AREA').textContent).toBe('All areas');
    await act(async () => cellOf('Total of AREA and YEAR').querySelector('button')!.click());
    expect(selected).toEqual([crosstabParts(x)!.cell('AREA', 'YEAR')!.children![0].id]);
    await act(async () => cellOf('Values').click());
    expect(selected).toEqual([crosstabParts(x)!.cell(null, null)!.id]);
    expect(partsOutdated(x)).toBe(false);
  });

  it('says what a save has to make first', async () => {
    const x = crosstab();
    x.crosstab!.rows.push({ field: 'PLACE', totals: false });
    await render(<CrosstabCanvas report={x} zoom={1} selection={[]} onSelect={() => {}} onEdit={() => {}} />);
    expect(document.querySelector('[role=status]')!.textContent).toMatch(/Save the report/);
    await render(<CrosstabCanvas report={{ ...x, id: 'new:1', children: [] }} zoom={1} selection={[]} onSelect={() => {}} onEdit={() => {}} />);
    expect(document.body.textContent).toMatch(/Save the report first/);
  });

  it('opens as a view of the document', () => {
    const d = doc(crosstab());
    expect(viewOf(d, 'x').report.id).toBe('x');
    expect(pathTo(d, 'x').map((e) => e.id)).toEqual(['x']);
  });
});

describe('edits of headers and cells', () => {
  it('change how they look, not what they are', () => {
    const d = doc(crosstab());
    const x = d.report.children![0].subreports![0];
    const v = at(x, 'number-field', 2);
    const h = new History(d);
    h.do({ kind: 'style', id: v.id, name: 'paint', value: '#ff0000' });
    for (const op of [{ kind: 'delete', id: v.id }, { kind: 'retype', id: v.id, type: 'label' }, { kind: 'insert', parent: at(x, 'details-header').id, index: 0, element: el('label') },
      { kind: 'move', id: v.id, parent: 'h', index: 0 }] as const) {
      expect(() => h.do(op)).toThrow(/Edit crosstab/);
    }
    expect(h.do({ kind: 'delete', id: 'x' }).report.children![0].subreports).toBeUndefined();
    const label = at(x, 'label');
    expect(fixedInCrosstab([v], CORE, 'field')).toBeTruthy();
    expect(fixedInCrosstab([label], CORE, 'value')).toBeTruthy();
    expect(fixedInCrosstab([el('label')], CORE, 'value')).toBeUndefined();
    expect(fixedInCrosstab([v], CORE, 'format-string')).toBeUndefined();
  });

  /** The saved file: the same parts with other ids. */
  const saved = (d: DesignerDocument) => {
    const s = structuredClone(d);
    const walk = (e: DesignerElement) => { e.id = `s-${e.id}`; e.children?.forEach(walk); e.subreports?.forEach(walk); };
    walk(s.report);
    return s;
  };

  it('are undone after a save, and an edit made while it ran stays', () => {
    const h = new History(doc(crosstab()));
    const v = at(h.doc.report.children![0].subreports![0], 'number-field', 2).id;
    h.do({ kind: 'style', id: v, name: 'paint', value: '#ff0000' });
    const sent = h.doc;
    h.do({ kind: 'style', id: v, name: 'font-bold', value: 'true' });
    h.saved('2', 2);
    h.renumber(SavedIds.between(sent, saved(sent))!);
    const now = () => at(h.doc.report.children![0].subreports![0], 'number-field', 2);
    expect([now().id, now().styles]).toEqual([`s-${v}`, { paint: '#ff0000', 'font-bold': 'true' }]);
    h.undo();
    h.undo();
    expect(now().styles).toEqual({});
    h.redo();
    expect(now().styles).toEqual({ paint: '#ff0000' });
  });

  it("of a part that a save made anew can't be undone, and the rest can", () => {
    const h = new History(doc(crosstab()));
    h.do({ kind: 'rename', id: 'h', name: 'top' });
    h.do({ kind: 'style', id: at(h.doc.report.children![0].subreports![0], 'number-field', 2).id, name: 'paint', value: '#ff0000' });
    const sent = h.doc;
    const s = saved(sent);
    const body = at(s.report.children![0].subreports![0], 'crosstab-cell-body');
    body.children = body.children!.slice(0, 2);
    h.saved('2', 2);
    h.renumber(SavedIds.between(sent, s)!);
    expect(() => h.undo()).toThrow(OpError);
    expect(h.undo().report.children![0].name).toBeUndefined();
  });
});
