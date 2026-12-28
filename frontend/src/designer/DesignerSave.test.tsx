/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null,
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string): DesignerDocument => ({ version: 1, path, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: path, children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'old' })] })] }) });

describe('after a save on a server that keeps no versions (CWBA-429)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  /** Waits for what the next line expects (the layout is asked for after a pause); it fails there when it never comes. */
  const until = async (ready: () => boolean) => { for (let i = 0; i < 200 && !ready(); i++) await settle(); };
  const box = { band: 'r.0', x: 0, y: 0, width: 50, height: 10 };
  const onCanvas = () => [...document.querySelectorAll('[data-element]')].map((e) => e.getAttribute('data-element'));

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {}; // jsdom has none
    vi.spyOn(metadataApi, 'get').mockResolvedValue({ ...md, elements: [{ name: 'label', label: 'Label', hidden: false, container: false, insertable: true, attributes: [], styles: [] }] });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.restoreAllMocks();
  });

  it('the canvas and the fields are read again', async () => {
    let file = doc('/a.prpt');
    const layout = (d: DesignerDocument) => ({ bands: { 'r.0': { y: 0, height: 100 } }, elements: Object.fromEntries(d.report.children![0].children!.map((e) => [e.id, box])), ms: 1 });
    vi.spyOn(designerApi, 'document').mockImplementation(async () => structuredClone(file));
    const stored = vi.spyOn(layoutApi, 'stored').mockImplementation(async () => layout(file));
    vi.spyOn(layoutApi, 'edited').mockImplementation(async (d) => layout(d));
    const fields = vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    vi.spyOn(designerApi, 'save').mockImplementation(async (d) => {
      file = structuredClone(d); // the same version as before, and each element's place as its id
      file.report.children![0].children!.forEach((e, i) => { e.id = `r.0.${i}`; });
      return { saved: true, fileVersion: '1', lastModified: 2 } as never;
    });
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => onCanvas().length === 1);
    expect(onCanvas()).toEqual(['r.0.0']);
    await act(async () => { document.querySelector('[data-element="r.0.0"]')!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); });
    const key = async (k: string) => { await act(async () => { document.body.dispatchEvent(new KeyboardEvent('keydown', { key: k, ctrlKey: true, bubbles: true })); }); await settle(); };
    await key('d'); // Duplicate
    await until(() => onCanvas().length === 2);
    expect(onCanvas()).toHaveLength(2);
    await act(async () => { [...document.querySelectorAll<HTMLElement>('[aria-label="Structure"] [role=tab]')][1].click(); }); // the Data tab lists the fields
    await until(() => fields.mock.calls.length > 0);
    const before = [stored.mock.calls.length, fields.mock.calls.length];
    await key('s');
    await until(() => onCanvas().includes('r.0.1') && fields.mock.calls.length > before[1]);
    expect(onCanvas()).toEqual(['r.0.0', 'r.0.1']);
    expect(stored.mock.calls.length).toBe(before[0] + 1);
    expect(fields.mock.calls.length).toBeGreaterThan(before[1]);
  });

  it('a report with a system value\'s name says what to change', async () => {
    const problem = 'A parameter of the report is named env::username, the name of a system value. Rename or remove it';
    vi.spyOn(designerApi, 'document').mockResolvedValue({ ...doc('/a.prpt'), problems: [problem] });
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: { 'r.0': { y: 0, height: 100 } }, elements: { 'r.0.0': box }, ms: 1 });
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => onCanvas().length === 1);
    expect([...document.querySelectorAll('[role=status]')].some((s) => s.textContent?.includes(problem))).toBe(true);
  });

  it('a read the server is too busy for is asked again', async () => {
    const answers = [new Response('{"error":"busy"}', { status: 429 }), new Response('{"fields":[],"notes":[]}')];
    const fetched = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => answers.shift()!);
    await expect(fieldsApi.get('/a.prpt')).resolves.toEqual({ fields: [], notes: [] });
    expect(fetched).toHaveBeenCalledTimes(2);
    fetched.mockImplementation(async () => new Response('{"error":"no"}', { status: 400 }));
    await expect(fieldsApi.get('/a.prpt')).rejects.toThrow('no');
    expect(fetched).toHaveBeenCalledTimes(3);
  });
});
