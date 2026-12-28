/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { toast } from '@studio/common/components/ui';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));
let mayCreate: boolean | undefined = true;
vi.mock('@studio/common/lib/permissions', () => ({ useCanCreateContent: () => mayCreate, canCreateContent: async () => mayCreate !== false }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'old' })] })] }) });

/* CWBA-783: without Create Content the web Report Designer is for exploring, as Analysis, Report and Dashboard are (studio-common #89). */
describe('the designer without Create Content', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const save = vi.spyOn(designerApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const saveButton = () => [...document.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith('Save') && !b.textContent.includes('template'));

  const open = async () => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!document.querySelector('[data-element="r.0.0"]'));
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.mocked(toast).mockClear();
    vi.spyOn(designerApi, 'document').mockResolvedValue(doc());
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    const layout = { bands: { 'r.0': { height: 40 } }, elements: { 'r.0.0': { x: 10, y: 5, width: 100, height: 20 } }, ms: 1 };
    vi.spyOn(layoutApi, 'stored').mockResolvedValue(layout as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue(layout as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    save.mockReset().mockResolvedValue({ saved: true, fileVersion: '2', lastModified: 2 });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('shows Save off with the reason and Explore only; Ctrl+S explains instead of saving', async () => {
    mayCreate = false;
    await open();
    const b = saveButton()!;
    expect(b.getAttribute('aria-disabled')).toBe('true');
    expect(b.getAttribute('aria-label')).toContain('saving needs the Create Content permission');
    expect(document.body.textContent).toContain('Explore only');
    await act(async () => b.click());
    await act(async () => window.dispatchEvent(new KeyboardEvent('keydown', { key: 's', ctrlKey: true })));
    await settle();
    expect(save).not.toHaveBeenCalled();
    expect(toast).toHaveBeenCalledWith(expect.stringContaining('Create Content'));
  });

  it('an author gets Save as before', async () => {
    mayCreate = true;
    await open();
    expect(saveButton()!.getAttribute('aria-disabled')).toBeNull();
    expect(document.body.textContent).not.toContain('Explore only');
  });
});
