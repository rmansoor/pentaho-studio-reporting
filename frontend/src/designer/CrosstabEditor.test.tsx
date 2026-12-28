/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SUM } from './crosstab';
import { CrosstabEditor } from './CrosstabEditor';
import { fieldsApi, type DesignerDocument, type DesignerElement, type DesignerMetadata } from './designerApi';
import { apply, type Op } from './ops';
import { previewApi } from './previewApi';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ children, footer }: { children: ReactNode; footer?: ReactNode }) => <div role="dialog">{children}{footer}</div>,
}));

type Call = Parameters<typeof previewApi.page>[0];
const base = { attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} };
const md = { locale: 'en', elements: [], aggregations: [{ class: SUM, label: 'Sum' }, { class: 'x.Max', label: 'Maximum' }] } as DesignerMetadata;
const doc = (subreports?: DesignerElement[]): DesignerDocument => ({
  version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { ...base, id: 'r', type: 'master-report', query: 'Main', dataSources: [{ id: 'd0', class: 'x', label: 'x', queries: ['Other', 'Main'], editable: true }],
    children: [{ ...base, id: 'r.0', type: 'report-header', children: [], ...(subreports ? { subreports } : {}) }] },
});

describe('the crosstab dialog (RD-9.1)', () => {
  let root: ReturnType<typeof createRoot>;
  let calls: Call[];
  let edits: Op[];
  let closed: (string | undefined)[];
  const open = (d: DesignerDocument, el: DesignerElement | null) => act(async () => {
    root.render(<QueryClientProvider client={new QueryClient()}><CrosstabEditor doc={d} el={el} band={el ? null : d.report.children![0]} md={md} edit={(o) => { edits.push(o); }} onClose={(a) => { closed.push(a); }} /></QueryClientProvider>);
  });
  const field = <T extends HTMLElement>(name: string) => document.querySelector<T>(`[aria-label="${name}"]`)!;
  const click = (name: string) => act(async () => field(name).click());
  const button = (text: string) => [...document.querySelectorAll('button')].find((b) => b.textContent === text)!;
  const type = (name: string, value: string) => act(async () => {
    const e = field<HTMLInputElement | HTMLSelectElement>(name);
    Object.getOwnPropertyDescriptor(e instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype, 'value')!.set!.call(e, value);
    e.dispatchEvent(new Event(e instanceof HTMLSelectElement ? 'change' : 'input', { bubbles: true }));
  });

  beforeEach(() => {
    calls = [];
    edits = [];
    closed = [];
    const host = document.createElement('div');
    document.body.appendChild(host);
    root = createRoot(host);
    vi.spyOn(previewApi, 'page').mockImplementation(async (c) => { calls.push(c); return { parameters: [], notes: [], html: '<html><head></head><body>page</body></html>', page: 0, pages: 1 }; });
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [
      { name: 'AREA', type: 'java.lang.String', source: 'table' }, { name: 'YEAR', type: 'java.lang.Integer', source: 'table' }, { name: 'SALES', type: 'java.lang.Double', source: 'table' }, { name: 'RUNNING', type: 'x', source: 'expression' },
    ], notes: [] });
  });
  afterEach(() => {
    act(() => root.unmount());
    document.body.innerHTML = '';
    vi.restoreAllMocks();
  });

  it('builds a new crosstab from fields, previews it and adds it as one edit', async () => {
    const d = doc();
    await open(d, null);
    await vi.waitFor(() => expect(field('Add AREA to the rows')).not.toBeNull());
    expect(field('Add RUNNING to the rows')).toBeNull();
    expect(field<HTMLSelectElement>('Query').value).toBe('Main');
    expect(button('Add crosstab').disabled).toBe(true);
    await click('Add AREA to the rows');
    await click('Add YEAR to the columns');
    expect(document.body.textContent).toContain('Add a measure');
    await click('Add SALES to the measures');
    await type('Title of AREA', 'Area');
    await click('Totals for YEAR');
    await type('Format of SALES', '0');
    await vi.waitFor(() => expect(calls.at(-1)?.doc.report.children![0].subreports?.[0].crosstab?.measures[0].format).toBe('0'), { timeout: 3000 });
    expect(calls.at(-1)!.view).toMatch(/^crosstab-/);
    expect(edits).toEqual([]);
    await act(async () => button('Add crosstab').click());
    expect(edits).toHaveLength(1);
    const made = apply(d, edits[0]).doc.report.children![0].subreports![0];
    expect(closed).toEqual([made.id]);
    expect(made.query).toBe('Main');
    expect(made.crosstab).toEqual({
      rows: [{ field: 'AREA', title: 'Area', totals: true, totalsTitle: 'Total', kind: 'text' }], columns: [{ field: 'YEAR', title: 'YEAR', totals: false, totalsTitle: 'Total', kind: 'number' }],
      others: [], measures: [{ field: 'SALES', title: 'SALES', aggregation: SUM, kind: 'number', format: '0' }],
    });
  });

  it('changes one that is there, and does nothing when nothing changed', async () => {
    const x: DesignerElement = { ...base, id: 'r.0.s0', type: 'crosstab-report', query: 'Main', crosstab: {
      rows: [{ field: 'AREA', title: 'AREA', totals: false }, { field: 'GONE', title: 'GONE', totals: false }], columns: [{ field: 'YEAR', title: 'YEAR', totals: false }], others: [], measures: [{ field: 'SALES', aggregation: 'x.Old' }],
    } };
    const d = doc([x]);
    await open(d, x);
    await act(async () => button('Apply').click());
    expect([edits.length, closed.length]).toEqual([0, 1]);
    await vi.waitFor(() => expect(document.body.textContent).toContain('The query has no GONE'));
    expect(field<HTMLSelectElement>('Aggregation of SALES').value).toBe('x.Old');
    await click('Remove GONE');
    await click('Add AREA to the columns');
    expect(document.body.textContent).toContain('Add a row field');
    await click('Add YEAR to the rows');
    await type('Aggregation of SALES', 'x.Max');
    await act(async () => button('Apply').click());
    const now = apply(d, edits[0]).doc.report.children![0].subreports![0];
    expect([now.id, now.crosstab!.rows.map((r) => r.field), now.crosstab!.columns.map((r) => r.field), now.crosstab!.measures[0].aggregation]).toEqual(['r.0.s0', ['YEAR'], ['AREA'], 'x.Max']);
  });

  it('takes typed names when the fields can\'t be read', async () => {
    vi.spyOn(fieldsApi, 'get').mockRejectedValue(new Error('no connection'));
    await open(doc(), null);
    await vi.waitFor(() => expect(document.body.textContent).toContain('no connection'));
    await type('Field name', 'ANY');
    await click('Add ANY to the rows');
    expect(field('Title of ANY')).not.toBeNull();
  });
});
