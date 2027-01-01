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

  /** CWBA-1442: fields by the names people read, stored by their own; the report's columns before other values. */
  it('shows fields by their labels, keeps their names, and offers other values after the columns', async () => {
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ notes: [], fields: [
      { name: 'report.date', type: 'java.util.Date', source: 'parameter' },
      { name: 'LC_cr_PRODUCT_NAME', type: 'java.lang.String', source: 'table', label: 'Product Name' },
      { name: 'LC_cr_RATING', type: 'java.lang.Integer', source: 'table', label: 'Rating' },
      { name: 'env::locale', type: 'java.lang.String', source: 'environment', label: 'Locale' },
    ] });
    const pie = chartElement();
    const ns = 'http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0';
    const el = { ...pie, attributes: { [ns]: { ...pie.attributes[ns], 'primary-dataset-expression': { $expression: { class: P('collectors.PieDataSetCollector'),
      properties: { valueColumn: 'LC_cr_RATING', seriesColumn: 'LC_cr_PRODUCT_NAME' } } } } } };
    const d = doc({ children: [header('r.0', el)] });
    await open(d, d.report.children![0].children![0]);
    await vi.waitFor(() => expect(document.querySelector('[aria-label="Add to seriesColumn"] option[value="LC_cr_RATING"]')).not.toBeNull());

    // a one-field box: its value stays the name; the label is shown under it, the name in the tooltip
    expect(field<HTMLInputElement>('valueColumn').value).toBe('LC_cr_RATING');
    const caption = field<HTMLInputElement>('valueColumn').parentElement!.querySelector('span[title]')!;
    expect([caption.textContent, caption.getAttribute('title')]).toEqual(['Rating', 'Stored as LC_cr_RATING']);
    expect(document.querySelector('#chart-primary-valueColumn-list option[value="LC_cr_RATING"]')!.getAttribute('label')).toBe('Rating');

    // a list of fields: chips and choices by label, the report's columns first, other values in their own group
    const chip = field('seriesColumn').querySelector('li')!;
    expect([chip.textContent, chip.getAttribute('title')]).toEqual(['Product Name', 'Stored as LC_cr_PRODUCT_NAME']);
    const add = field<HTMLSelectElement>('Add to seriesColumn');
    expect([...add.querySelectorAll(':scope > option')].map((o) => o.textContent)).toEqual(['Add a field…', 'Rating']);
    const other = add.querySelector('optgroup')!;
    expect(other.label).toBe('Other values');
    expect([...other.querySelectorAll('option')].map((o) => [o.value, o.textContent])).toEqual([['report.date', 'report.date'], ['env::locale', 'Locale']]);

    // choosing Rating stores its name
    await type('Add to seriesColumn', 'LC_cr_RATING');
    expect([...field('seriesColumn').querySelectorAll('li')].map((x) => x.textContent)).toEqual(['Product Name', 'Rating']);
    await act(async () => button('Apply').click());
    expect(JSON.stringify(edits[0])).toContain('LC_cr_PRODUCT_NAME,LC_cr_RATING');
  });
});
