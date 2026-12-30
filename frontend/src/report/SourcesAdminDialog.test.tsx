/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SourcesChanged, sourcesApi, type SourcesInfo } from '@studio/common/lib/api';
import { SourcesAdminDialog } from './SourceDialog';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) =>
    open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null,
}));

/* CWBA-1283: two administrators editing the approved data sources don't overwrite each other. */
describe('Approved data sources: someone else saved meanwhile (CWBA-1283)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let server: SourcesInfo;
  const save = vi.spyOn(sourcesApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const box = (name: string) => [...document.querySelectorAll<HTMLLabelElement>('label')].find((l) => l.textContent === name)?.querySelector('input') as HTMLInputElement | undefined;
  const ticked = () => [...document.querySelectorAll<HTMLLabelElement>('label')].filter((l) => (l.querySelector('input[type=checkbox]') as HTMLInputElement | null)?.checked && !/^\s/.test(l.textContent ?? '')).map((l) => l.textContent);
  const saveButton = () => [...document.querySelectorAll('button')].find((b) => b.textContent === 'Save')!;
  const closed = vi.fn();

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    server = { approved: { sql: [{ name: 'Sales', label: 'Sales' }], olap: [] }, admin: true, author: true, candidates: { sql: ['Sales', 'Hr', 'Finance'], olap: [] }, version: '"v1"' };
    vi.spyOn(sourcesApi, 'list').mockImplementation(async () => structuredClone(server));
    closed.mockReset();
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SourcesAdminDialog open onClose={closed} /></QueryClientProvider>));
    await until(() => !!box('Hr'));
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('saves from the version it opened', async () => {
    save.mockReset().mockImplementation(async (approved) => approved);
    await act(async () => box('Hr')!.click());
    await act(async () => saveButton().click());
    await until(() => closed.mock.calls.length === 1);
    expect(save.mock.calls[0]![1]).toBe('"v1"');
  });

  it('stays open with their changes and this user’s on top, says so, and saves again from the new version', async () => {
    // meanwhile another administrator approved Finance and deleted the connection Hr
    save.mockReset().mockImplementationOnce(async () => {
      server = { ...server, approved: { sql: [{ name: 'Sales', label: 'Sales' }, { name: 'Finance', label: 'Finance' }], olap: [] }, candidates: { sql: ['Sales', 'Finance'], olap: [] }, version: '"v2"' };
      throw new SourcesChanged('changed', server.approved, '"v2"');
    }).mockImplementation(async (approved) => approved);
    await act(async () => box('Hr')!.click()); // this user ticks Hr …
    await act(async () => box('Sales')!.click()); // … and unticks Sales
    await act(async () => saveButton().click());
    const notice = await (async () => { await until(() => !!document.querySelector('[data-testid="sources-changed"]')); return document.querySelector('[data-testid="sources-changed"]')!; })();
    expect(notice.getAttribute('role')).toBe('alert');
    expect(notice.textContent).toBe('Another administrator changed this list while you were editing. It now shows their changes, with yours applied on top. Check it and choose Save again. Hr was deleted on the server and was left out.');
    expect(closed).not.toHaveBeenCalled();
    expect(ticked()).toEqual(['Finance']); // their Finance kept, this user's untick of Sales kept, Hr gone
    expect(box('Hr')).toBeUndefined();

    await act(async () => saveButton().click());
    await until(() => closed.mock.calls.length === 1);
    expect(save.mock.calls[1]).toEqual([expect.objectContaining({ sql: [{ name: 'Finance', label: 'Finance' }] }), '"v2"']);
  });

  it('saves once more, without a notice, when the save named no version (428) and nobody changed the list (CWBA-1391)', async () => {
    save.mockReset().mockImplementationOnce(async () => {
      throw new SourcesChanged('Say which version', structuredClone(server.approved), '"v1"', 428, 'required');
    }).mockImplementation(async (approved) => approved);
    await act(async () => box('Hr')!.click());
    await act(async () => saveButton().click());
    await until(() => closed.mock.calls.length === 1);
    expect(save.mock.calls[1]).toEqual([expect.objectContaining({ sql: [{ name: 'Sales', label: 'Sales' }, { name: 'Hr', label: 'Hr' }] }), '"v1"']);
    expect(document.querySelector('[data-testid="sources-changed"]')).toBeNull();
  });

  it('shows the notice when a 428 comes with a list someone else changed (CWBA-1391)', async () => {
    save.mockReset().mockImplementationOnce(async () => {
      server = { ...server, approved: { sql: [{ name: 'Sales', label: 'Sales' }, { name: 'Finance', label: 'Finance' }], olap: [] }, version: '"v2"' };
      throw new SourcesChanged('Say which version', server.approved, '"v2"', 428, 'required');
    }).mockImplementation(async (approved) => approved);
    await act(async () => box('Hr')!.click());
    await act(async () => saveButton().click());
    await until(() => !!document.querySelector('[data-testid="sources-changed"]'));
    expect(save).toHaveBeenCalledTimes(1);
    expect(closed).not.toHaveBeenCalled();
    expect(ticked()).toEqual(['Sales', 'Hr', 'Finance']);
  });
});
