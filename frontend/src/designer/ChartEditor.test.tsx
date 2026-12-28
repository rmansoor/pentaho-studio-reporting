/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ChartEditor } from './ChartEditor';
import { chartOf } from './charts';
import { chart as P, chartElement, md } from './charts.fixture';
import { fieldsApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { apply, type Op } from './ops';
import { previewApi } from './previewApi';
import { viewOf } from './subreports';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ children, footer }: { children: ReactNode; footer?: ReactNode }) => <div role="dialog">{children}{footer}</div>,
}));

type Call = Parameters<typeof previewApi.page>[0];
const base = { attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} };
const header = (id: string, el: DesignerElement): DesignerElement => ({ ...base, id, type: 'report-header', children: [{ ...el, id: `${id}.0` }] });
const doc = (report: Partial<DesignerElement>): DesignerDocument => ({
  version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: { ...base, id: 'r', type: 'master-report', query: 'Main', ...report },
});

describe('the chart dialog (RD-8.1)', () => {
  let root: ReturnType<typeof createRoot>;
  let calls: Call[];
  let edits: Op[];
  let closed: number;
  const open = (d: DesignerDocument, el: DesignerElement) => act(async () => {
    root.render(<QueryClientProvider client={new QueryClient()}><ChartEditor doc={d} el={el} md={md} edit={(o) => { edits.push(o); }} onClose={() => { closed++; }} /></QueryClientProvider>);
  });
  const field = <T extends HTMLElement>(name: string) => document.querySelector<T>(`[aria-label="${name}"]`)!;
  const button = (text: string) => [...document.querySelectorAll('button')].find((b) => b.textContent === text)!;
  const type = (name: string, value: string) => act(async () => {
    const e = field<HTMLInputElement | HTMLSelectElement>(name);
    Object.getOwnPropertyDescriptor(e instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype, 'value')!.set!.call(e, value);
    e.dispatchEvent(new Event(e instanceof HTMLSelectElement ? 'change' : 'input', { bubbles: true }));
  });

  beforeEach(() => {
    calls = [];
    edits = [];
    closed = 0;
    const host = document.createElement('div');
    document.body.appendChild(host);
    root = createRoot(host);
    vi.spyOn(previewApi, 'page').mockImplementation(async (c) => { calls.push(c); return { parameters: [], notes: [], html: '<html><head></head><body>page</body></html>', page: 0, pages: 1 }; });
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [{ name: 'Sales', type: 'java.lang.Integer', source: 'table' }], notes: [] });
  });
  afterEach(() => {
    act(() => root.unmount());
    document.body.innerHTML = '';
    vi.restoreAllMocks();
  });

  it('previews the dialog\'s changes in its own view and applies them as one edit', async () => {
    const d = doc({ children: [header('r.0', chartElement())] });
    await open(d, d.report.children![0].children![0]);
    await vi.waitFor(() => expect(document.querySelector('iframe')).not.toBeNull());
    expect(calls[0].view).toMatch(/^chart-/);
    expect(calls[0].doc).toBe(d);

    await type('valueColumn', 'Profit');
    await act(async () => button('Look').click());
    await type('titleText', 'Profit by product');
    expect(edits).toEqual([]);
    await vi.waitFor(() => expect(calls.length).toBe(2), { timeout: 3000 });
    const shown = chartOf(calls[1].doc.report.children![0].children![0])!;
    expect([shown.chart.properties!.titleText, shown.primary!.properties!.valueColumn]).toEqual(['Profit by product', 'Profit']);

    await act(async () => button('Apply').click());
    expect(edits).toHaveLength(1);
    expect(chartOf(apply(d, edits[0]).doc.report.children![0].children![0])).toEqual(shown);
    expect(closed).toBe(1);
  });

  it('changes the chart type and its data with it; Cancel leaves the report as it is', async () => {
    const d = doc({ children: [header('r.0', chartElement())] });
    await open(d, d.report.children![0].children![0]);
    await type('Chart type', P('BarLineChartExpression'));
    expect(field<HTMLSelectElement>('Data for the first plot').value).toBe(P('collectors.CategorySetDataCollector'));
    expect(field<HTMLSelectElement>('Data for the second plot').value).toBe(P('collectors.CategorySetDataCollector'));
    expect(document.querySelector('[aria-label="valueColumn"]')!.textContent).toContain('Sales');
    await type('Chart type', P('PieChartExpression'));
    await act(async () => button('Cancel').click());
    expect([edits.length, closed]).toEqual([0, 1]);
  });

  it('ticks an option that is on by default, and one click turns it off (CWBA-441)', async () => {
    const d = doc({ children: [header('r.0', chartElement())] });
    delete chartOf(d.report.children![0].children![0])!.chart.properties!.showLegend;
    await open(d, d.report.children![0].children![0]);
    await act(async () => button('Look').click());
    const box = () => [...document.querySelectorAll('label')].find((l) => l.textContent!.trim() === 'showLegend')!.querySelector('input')!;
    expect(box().checked).toBe(true);
    await act(async () => box().click());
    expect(box().checked).toBe(false);
    await act(async () => button('Apply').click());
    expect(chartOf(apply(d, edits[0]).doc.report.children![0].children![0])!.chart.properties!.showLegend).toBe('false');
  });

  it("shows the server's refusal before Apply", async () => {
    vi.mocked(previewApi.page).mockRejectedValue(new Error("r.0.0: chart: an image is a web address"));
    const d = doc({ children: [header('r.0', chartElement())] });
    await open(d, d.report.children![0].children![0]);
    await vi.waitFor(() => expect(document.body.textContent).toContain('an image is a web address'));
    expect(document.querySelector('iframe')).toBeNull();
  });

  it("edits a chart in a sub-report's tab: that sub-report's fields, the whole report's preview", async () => {
    const sub: DesignerElement = { ...base, id: 'r.0.s0', type: 'sub-report', query: 'Child', children: [header('r.0.s0.0', chartElement())] };
    const d = doc({ children: [{ ...base, id: 'r.0', type: 'report-header', children: [], subreports: [sub] }] });
    const view = viewOf(d, 'r.0.s0');
    const el = view.report.children![0].children![0];
    await open(view, el);
    await vi.waitFor(() => expect(calls.length).toBe(1));
    expect(fieldsApi.get).toHaveBeenCalledWith('/x.prpt', expect.anything(), 'Child', 'r.0.s0');
    expect(calls[0].doc.report.id).toBe('r');
    expect(calls[0].doc).not.toHaveProperty('focus');
    await type('valueColumn', 'Profit');
    await act(async () => button('Apply').click());
    const after = apply(d, edits[0]).doc.report.children![0].subreports![0].children![0].children![0];
    expect(chartOf(after)!.primary!.properties!.valueColumn).toBe('Profit');
  });
});
