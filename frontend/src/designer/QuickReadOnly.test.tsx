/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { metaApi } from '@studio/common/lib/api';
import { newReport } from '@studio/common/report/reportModel';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { quickApi } from './quickApi';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
vi.mock('./ArrangeMenu', () => ({ ArrangeMenu: () => null }));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));
// the report as saved, as the server runs it
vi.mock('./previewApi', async (original) => ({
  ...(await original<typeof import('./previewApi')>()),
  useReportPreview: () => ({ data: { html: '<p>Saved rows</p>', pages: 1, page: 0, parameters: [], notes: [] }, isFetching: false, error: null }),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc: DesignerDocument = { version: 1, path: '/public/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  quick: { mode: 'quick', hasSettings: true, reasons: [] },
  report: el('r', 'master-report', { name: 'a', children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'Sales' })] })] }) };

describe('a Quick report the user may read but not change (CWBA-903)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  // the editor is loaded on demand, which takes a while when the whole suite runs
  const until = async (ready: () => boolean) => { for (let i = 0; i < 600 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const text = () => document.body.textContent!;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.spyOn(designerApi, 'document').mockResolvedValue(doc);
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'd', model: 'm', name: 'Model', description: '', categories: [] } as never);
    window.history.replaceState(null, '', '/?type=designer&path=%2Fpublic%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.restoreAllMocks(); });

  const open = () => act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));

  it('opens read-only: the report as saved, no editor, nothing sent to change it', async () => {
    vi.spyOn(quickApi, 'settings').mockResolvedValue({ settings: { ...newReport('d', 'm', 'Model'), title: 'Sales' }, fileVersion: '1', lastModified: 1, mayChange: false });
    const apply = vi.spyOn(quickApi, 'apply');
    await open();
    await until(() => text().includes('You can read this report but not change it.'));
    expect(document.querySelector('iframe')?.getAttribute('srcdoc') ?? '').toContain('Saved rows');
    expect(document.querySelector('[aria-label="Report title"]')).toBeNull();
    // the preview fills Quick's place: it can't be split off or closed
    expect(document.querySelector('[aria-label="Close preview"]')).toBeNull();
    expect(apply).not.toHaveBeenCalled();
  }, 30_000);

  it('an author still gets the editor', async () => {
    vi.spyOn(quickApi, 'settings').mockResolvedValue({ settings: { ...newReport('d', 'm', 'Model'), title: 'Sales' }, fileVersion: '1', lastModified: 1, mayChange: true });
    await open();
    await until(() => !!document.querySelector('[aria-label="Report title"]'));
    expect(text()).not.toContain('You can read this report but not change it.');
  }, 30_000);
});
