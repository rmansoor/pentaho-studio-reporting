/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { DesignerDocument, PanelParameter } from './designerApi';
import { EDIT_PAUSE_MS, framed, newView, previewApi, revision } from './previewApi';
import { ReportPreview } from './ReportPreview';
import type { BundleFile } from './resources';

const document_ = (title: string): DesignerDocument => ({
  version: 1, report: { id: 'r', type: 'master-report', name: title, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} },
  parameters: [], bundle: [], opaqueValues: 0, path: '/p.prpt', fileVersion: '7', lastModified: 0,
});
const region = (over: Partial<PanelParameter>): PanelParameter => ({
  name: 'Region', label: 'Region', renderType: 'textbox', hidden: false, mandatory: true, multi: false, valueType: 'java.lang.String', layout: null, visibleItems: null, list: false, value: [], ...over,
});
type Call = Parameters<typeof previewApi.page>[0];

describe('report preview (RD-7.1)', () => {
  let root: ReturnType<typeof createRoot>;
  let el: HTMLElement;
  let client: QueryClient;
  let calls: Call[];
  const page = (c: Call) => ({ parameters: [], notes: [], html: `<html><head></head><body>${c.doc.report.name} p${c.page}</body></html>`, page: c.page, pages: 3 });
  let answer: (c: Call) => Awaited<ReturnType<typeof previewApi.page>>;
  const show = (doc: DesignerDocument) => act(async () => {
    root.render(<QueryClientProvider client={client}><ReportPreview doc={doc} full={false} onFull={() => {}} onClose={() => {}} /></QueryClientProvider>);
  });
  const frame = () => el.querySelector('iframe');
  const button = (label: string) => el.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)!;

  beforeEach(() => {
    calls = [];
    answer = page;
    client = new QueryClient();
    el = document.createElement('div');
    document.body.appendChild(el);
    root = createRoot(el);
    vi.spyOn(previewApi, 'page').mockImplementation(async (c) => { calls.push(c); return answer(c); });
  });
  afterEach(() => {
    act(() => root.unmount());
    el.remove();
    vi.restoreAllMocks();
  });

  it('shows the unsaved document and runs once after a burst of edits', async () => {
    await show(document_('First'));
    await vi.waitFor(() => expect(frame()?.getAttribute('srcdoc')).toContain('First p0'));
    for (const t of ['a', 'b', 'Edited']) await show(document_(t));
    expect(calls.length).toBe(1);
    await vi.waitFor(() => expect(frame()?.getAttribute('srcdoc')).toContain('Edited p0'), { timeout: EDIT_PAUSE_MS + 2000 });
    expect(calls.map((c) => c.doc.report.name)).toEqual(['First', 'Edited']);
    expect(new Set(calls.map((c) => c.view)).size).toBe(1);
  });

  it('shows the report in a language it has texts for (RD-10.3)', async () => {
    const resources: BundleFile[] = [
      { path: 'InventoryList.properties', mimeType: 'text/plain', size: 1, texts: { reportTitle: 'Detail Inventory Report' } },
      { path: 'InventoryList_de.properties', mimeType: 'text/plain', size: 1, texts: { reportTitle: 'Bestandsbericht' } },
      { path: 'InventoryList_fr.properties', mimeType: 'text/plain', size: 1, texts: {} },
    ];
    const doc = { ...document_('Inventory'), resources };
    await show(doc);
    await vi.waitFor(() => expect(calls.length).toBe(1));
    expect(calls[0].locale).toBe('');
    const pick = el.querySelector<HTMLSelectElement>('select[aria-label="Preview language"]')!;
    expect([...pick.options].map((o) => o.value)).toEqual(['', 'de', 'fr']);
    expect(pick.options[1].textContent).toBe('German (de)');
    await act(async () => {
      pick.value = 'de';
      pick.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await vi.waitFor(() => expect(calls.at(-1)?.locale).toBe('de'));
    await show(document_('No texts'));
    expect(el.querySelector('select[aria-label="Preview language"]')).toBeNull();
  });

  it('pages, and stays on the page the server shows when the report got shorter', async () => {
    await show(document_('R'));
    await vi.waitFor(() => expect(frame()?.title).toBe('Preview, page 1 of 3'));
    expect(button('Previous page').disabled).toBe(true);
    await act(async () => button('Last page').click());
    await vi.waitFor(() => expect(frame()?.title).toBe('Preview, page 3 of 3'));
    expect(button('Next page').disabled).toBe(true);
    answer = (c) => ({ ...page(c), page: 1, pages: 2 });
    await act(async () => button('Run again').click());
    await vi.waitFor(() => expect(frame()?.title).toBe('Preview, page 2 of 2'));
    await act(async () => button('Previous page').click());
    // running again reads every page again, not only the one shown
    await vi.waitFor(() => expect(frame()?.title).toBe('Preview, page 2 of 2'));
    expect(calls.map((c) => c.page)).toEqual([0, 2, 2, 0]);
  });

  it('asks for parameters and runs with the values given', async () => {
    answer = (c) => c.values.Region ? { ...page(c), parameters: [region({ value: [c.values.Region as string] })] }
      : { parameters: [region({ error: 'A value is required' })], notes: [] };
    await show(document_('R'));
    await vi.waitFor(() => expect(el.textContent).toContain('A value is required'));
    expect(frame()).toBeNull();
    expect(el.textContent).toContain('Give the marked parameters a valid value');
    const input = el.querySelector<HTMLInputElement>('input[aria-label="Region"]')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, 'EMEA');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })));
    await vi.waitFor(() => expect(frame()).not.toBeNull());
    expect(calls.at(-1)!.values).toEqual({ Region: 'EMEA' });
  });

  it("shows a refusal's message and no page", async () => {
    vi.mocked(previewApi.page).mockRejectedValue(new Error('r.1: writing report queries needs the Write Report Queries permission'));
    await show(document_('R'));
    await vi.waitFor(() => expect(el.textContent).toContain('Write Report Queries permission'));
    expect(frame()).toBeNull();
  });

  it('frames the page without scripts or outside content', async () => {
    const html = framed('<html><HEAD><title>$& x</title></HEAD><body><script>alert(1)</script>ok</body></html>', 1.5);
    expect(html).not.toContain('alert(1)');
    expect(html).toContain("default-src 'none'; img-src data:");
    expect(html.indexOf('Content-Security-Policy')).toBeLessThan(html.indexOf('<title>'));
    expect(html).toContain('<title>$& x</title>');
    expect(html).toContain('zoom:1.5');
    expect(framed('<p>x</p>', 1)).toContain('Content-Security-Policy');
    await show(document_('R'));
    await vi.waitFor(() => expect(frame()).not.toBeNull());
    expect(frame()!.getAttribute('sandbox')).toBe('');
  });

  it('numbers documents by object and names each view', () => {
    const a = document_('a');
    expect(revision(a)).toBe(revision(a));
    expect(revision(document_('a'))).not.toBe(revision(a));
    expect(newView('chart')).toMatch(/^chart-[a-z0-9]+$/);
  });
});
