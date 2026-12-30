/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { sourcesApi, type SourcesInfo } from '@studio/common/lib/api';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { SqlEditor } from './SqlEditor';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc: DesignerDocument = { version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: 'a', children: [] }) };

/* CWBA-806: a Quick report never shows the model picker, so an administrator approves JNDI connections from the SQL editor. */
describe('approving connections from the SQL editor (CWBA-806)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let info: SourcesInfo;
  const save = vi.spyOn(sourcesApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll('button')].find((e) => e.textContent?.trim() === name);
  const dialog = (name: string) => document.querySelector(`[role="dialog"][aria-label="${name}"]`);
  // CWBA-1280: the server connections the author can choose (approved ones; administrators also see the others, marked)
  const options = () => [...document.querySelectorAll<HTMLElement>('[role="listbox"][aria-label="Server connections"] [role="option"]')]
    .filter((o) => o.getAttribute('aria-disabled') !== 'true').map((o) => o.querySelector('span span')?.textContent ?? '');

  const open = async () => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SqlEditor doc={doc} sourceId="new" stored={[]} edit={() => true} onClose={() => {}} /></QueryClientProvider>));
    await until(() => !document.body.textContent!.includes('Loading'));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    info = { approved: { sql: [], olap: [] }, admin: true, author: true, candidates: { sql: ['SampleData', 'Hibernate'], olap: [] } };
    vi.spyOn(sourcesApi, 'list').mockImplementation(async () => structuredClone(info));
    save.mockReset().mockImplementation(async (approved) => { info = { ...info, approved }; return approved; });
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('an administrator opens the approved data sources, approves one, and can choose it at once', async () => {
    await open();
    expect(options()).toEqual([]);
    const link = button('Approved data sources…');
    expect(link, 'the administrator gets the way to approve connections').toBeTruthy();
    await act(async () => link!.click());
    await until(() => !!dialog('Report data sources') && document.body.textContent!.includes('SampleData'));
    const box = [...document.querySelectorAll<HTMLLabelElement>('[role="dialog"] label')].find((l) => l.textContent === 'SampleData')!.querySelector('input')!;
    await act(async () => box.click());
    await act(async () => [...dialog('Report data sources')!.querySelectorAll('button')].find((b) => b.textContent === 'Save')!.click());
    await until(() => !dialog('Report data sources'));
    expect(save).toHaveBeenCalledTimes(1);
    expect(save.mock.calls[0][0].sql).toEqual([{ name: 'SampleData', label: 'SampleData' }]);
    await until(() => options().includes('SampleData'));
  });

  it('someone who is not an administrator gets no such button', async () => {
    info = { ...info, admin: false, candidates: undefined };
    await open();
    expect(button('Approved data sources…')).toBeUndefined();
    expect(save).not.toHaveBeenCalled();
  });
});
