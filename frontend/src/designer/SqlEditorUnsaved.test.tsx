/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { sourcesApi } from '@studio/common/lib/api';
import { fieldsApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { SqlEditor } from './SqlEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc: DesignerDocument = { version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: 'a', children: [] }) };

/* CWBA-1282: a query on an approved server connection runs before the report is saved; a JDBC one once saved. */
describe('running a query before saving (CWBA-1282)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const test = vi.spyOn(fieldsApi, 'test');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const run = () => [...document.querySelectorAll('button')].find((e) => e.textContent?.includes('Run query'))!;
  const radio = (label: string) => [...document.querySelectorAll<HTMLLabelElement>('label')].find((l) => l.textContent?.trim() === label)!.querySelector('input')!;

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(sourcesApi, 'list').mockImplementation(async () => ({ approved: { sql: [{ name: 'SampleData', label: 'SampleData' }], olap: [] }, admin: false, author: true }));
    test.mockReset().mockImplementation(async (req) => ({ query: req.query, notes: [], columns: [], rows: [] }));
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SqlEditor doc={doc} sourceId="new" stored={[]} edit={() => true} onClose={() => {}} /></QueryClientProvider>));
    await until(() => !!document.querySelector('select[aria-label="JNDI connection"]') && !document.body.textContent!.includes('Loading'));
    await settle();
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('a new source on an approved server connection runs at once, naming the connection', async () => {
    const select = document.querySelector<HTMLSelectElement>('select[aria-label="JNDI connection"]')!;
    if (select.value !== 'SampleData') {
      await act(async () => { select.value = 'SampleData'; select.dispatchEvent(new Event('change', { bubbles: true })); });
    }
    await until(() => !run().disabled);
    expect(document.body.textContent).not.toContain('Save the report to run');
    await act(async () => run().click());
    await until(() => test.mock.calls.length === 1);
    expect(test.mock.calls[0][0].connection).toEqual({ kind: 'jndi', name: 'SampleData' });
  });

  it('a JDBC connection still runs only once the report is saved', async () => {
    await act(async () => radio('JDBC').click());
    await until(() => run().disabled);
    expect(document.body.textContent).toContain('Save the report to run the query on a new or changed JDBC connection.');
    expect(test).not.toHaveBeenCalled();
  });
});
