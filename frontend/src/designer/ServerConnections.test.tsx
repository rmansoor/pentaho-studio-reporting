/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SourcesChanged, sourcesApi } from '@studio/common/lib/api';
import { toast } from '@studio/common/components/ui';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import type { SourcesWithTypes } from './ServerConnections';
import { SqlEditor } from './SqlEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const docWith = (sources: DataSource[] = []): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', children: [], dataSources: sources }) });
const jdbcSource: DataSource = { id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'SQL', queries: ['q'],
  editable: true, readOnly: null, sql: { connection: { kind: 'jdbc', url: 'jdbc:postgresql://db/sales', driver: null, user: 'u' }, texts: { q: 'SELECT 1' }, scripts: {}, globalScript: null } } as DataSource;

/* CWBA-1280: the SQL source picks from the server's connections first; a custom JDBC connection is the advanced choice. */
describe('server connections first (CWBA-1280)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let info: SourcesWithTypes;
  const save = vi.spyOn(sourcesApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const rows = () => [...document.querySelectorAll<HTMLElement>('[role="listbox"][aria-label="Server connections"] [role="option"]')];
  const row = (name: string) => rows().find((r) => r.textContent?.startsWith(name));
  const custom = () => document.querySelector<HTMLDetailsElement>('details')!;
  const text = () => document.body.textContent ?? '';

  const open = async (doc = docWith(), sourceId = 'new') => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SqlEditor doc={doc} sourceId={sourceId} stored={doc.report.dataSources} edit={() => true} onClose={() => {}} /></QueryClientProvider>));
    await until(() => !text().includes('Loading'));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    info = { approved: { sql: [{ name: 'Sales', label: 'Sales' }], olap: [] }, admin: false, author: true, types: { Sales: 'PostgreSQL' } };
    vi.spyOn(sourcesApi, 'list').mockImplementation(async () => structuredClone(info));
    save.mockReset().mockImplementation(async (approved) => { info = { ...info, approved }; return approved; });
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('a new source starts on the server connections, with their database types; the custom connection is folded away', async () => {
    await open();
    expect(text()).toContain('Server connection');
    expect(text()).not.toContain('JNDI');
    expect(row('Sales')?.textContent).toContain('PostgreSQL');
    expect(custom().open).toBe(false);
    await act(async () => row('Sales')!.click());
    expect(row('Sales')!.getAttribute('aria-selected')).toBe('true');
  });

  it('an author with no approved connections is told to ask an administrator', async () => {
    info = { ...info, approved: { sql: [], olap: [] }, types: {} };
    await open();
    expect(text()).toContain('No server connections are approved for reports yet. Ask an administrator.');
    expect(rows()).toHaveLength(0);
  });

  it('authors see only approved connections; administrators see all, approve one in place and get it chosen', async () => {
    info = { ...info, candidates: { sql: ['Sales', 'Hr'], olap: [] }, types: { Sales: 'PostgreSQL' } };
    await open();
    expect(rows().map((r) => r.querySelector('span span')?.textContent)).toEqual(['Sales']);
    await act(async () => root.unmount());
    host.remove();
    info = { ...info, admin: true, types: { Sales: 'PostgreSQL', Hr: 'MySQL' } };
    await open();
    expect(row('Hr')!.getAttribute('aria-disabled')).toBe('true');
    expect(row('Hr')!.textContent).toContain('not allowed in reports');
    await act(async () => row('Hr')!.click()); // can't be chosen before it is approved
    expect(row('Hr')!.getAttribute('aria-selected')).toBe('false');
    const approve = [...row('Hr')!.querySelectorAll('button')].find((b) => b.textContent === 'Approve for reports')!;
    await act(async () => approve.click());
    await until(() => save.mock.calls.length === 1);
    expect(save.mock.calls[0][0].sql).toEqual([{ name: 'Sales', label: 'Sales' }, { name: 'Hr', label: 'Hr' }]);
    await until(() => row('Hr')?.getAttribute('aria-selected') === 'true');
  });

  it('approving saves from the version shown; when someone else saved meanwhile, it is added to their list once more (CWBA-1283)', async () => {
    info = { ...info, admin: true, version: '"v1"', candidates: { sql: ['Sales', 'Hr', 'Finance'], olap: [] }, types: { Sales: 'PostgreSQL', Hr: 'MySQL' } };
    const theirs = { sql: [{ name: 'Sales', label: 'Sales' }, { name: 'Finance', label: 'Finance' }], olap: [] };
    save.mockReset()
      .mockImplementationOnce(async () => { throw new SourcesChanged('changed', theirs, '"v2"'); })
      .mockImplementation(async (approved) => { info = { ...info, approved }; return approved; });
    await open();
    const approve = [...row('Hr')!.querySelectorAll('button')].find((b) => b.textContent === 'Approve for reports')!;
    await act(async () => approve.click());
    await until(() => save.mock.calls.length === 2);
    expect(save.mock.calls[0][1]).toBe('"v1"');
    expect(save.mock.calls[1]).toEqual([{ sql: [...theirs.sql, { name: 'Hr', label: 'Hr' }], olap: [] }, '"v2"']);
    await until(() => row('Hr')?.getAttribute('aria-selected') === 'true');
  });

  it('says to try again when the list keeps changing (CWBA-1283)', async () => {
    info = { ...info, admin: true, version: '"v1"', candidates: { sql: ['Sales', 'Hr'], olap: [] }, types: {} };
    save.mockReset().mockImplementation(async () => { throw new SourcesChanged('changed', { sql: [], olap: [] }, '"v9"'); });
    await open();
    const approve = [...row('Hr')!.querySelectorAll('button')].find((b) => b.textContent === 'Approve for reports')!;
    await act(async () => approve.click());
    await until(() => vi.mocked(toast).mock.calls.length > 0);
    expect(vi.mocked(toast).mock.calls.at(-1)).toEqual(['Another administrator is changing the report data sources. Try again in a moment.', 'error']);
    expect(save).toHaveBeenCalledTimes(2);
  });

  it('the search narrows a long list by name or type', async () => {
    const names = ['Sales', 'Hr', 'Finance', 'Ops', 'Crm', 'Warehouse'];
    info = { ...info, approved: { sql: names.map((name) => ({ name, label: name })), olap: [] }, types: { Sales: 'PostgreSQL', Hr: 'MySQL', Finance: 'Oracle', Ops: 'MySQL', Crm: 'MSSQL', Warehouse: 'Snowflake' } };
    await open();
    const search = document.querySelector<HTMLInputElement>('input[aria-label="Search connections"]')!;
    const type = (v: string) => act(async () => {
      const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
      set.call(search, v);
      search.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await type('mysql');
    expect(rows().map((r) => r.querySelector('span span')?.textContent)).toEqual(['Hr', 'Ops']);
    await type('ware');
    expect(rows().map((r) => r.querySelector('span span')?.textContent)).toEqual(['Warehouse']);
  });

  it('a source with a JDBC connection opens on the custom connection, unchanged', async () => {
    await open(docWith([jdbcSource]), 'd0');
    expect(custom().open).toBe(true);
    expect(document.querySelector<HTMLInputElement>('input[aria-label="JDBC URL"]')?.value).toBe('jdbc:postgresql://db/sales');
    expect(rows().some((r) => r.getAttribute('aria-selected') === 'true')).toBe(false);
  });

  it('“Use a custom connection” switches a new source to the JDBC form', async () => {
    await open();
    await act(async () => { custom().open = true; custom().dispatchEvent(new Event('toggle')); });
    await act(async () => [...custom().querySelectorAll('button')].find((b) => b.textContent === 'Use a custom connection')!.click());
    await until(() => !!document.querySelector('input[aria-label="JDBC URL"]'));
  });
});
