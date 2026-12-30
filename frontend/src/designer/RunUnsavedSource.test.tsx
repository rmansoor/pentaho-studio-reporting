/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import { fieldsApi, type DataSource, type DesignerDocument, type DesignerElement } from './designerApi';
import { MDX_CLASS, PMD_CLASS } from './dataSources';
import { MdxEditor } from './MdxEditor';
import { MqlEditor } from './MqlEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const docWith = (s: DataSource): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', children: [], dataSources: [s] }) });
const MQL = '<mql><domain_id>saas.xmi</domain_id><model_id>BV_REVENUE</model_id></mql>';
const mql = (id: string): DataSource => ({ id, class: PMD_CLASS, label: 'Metadata', queries: ['Query 1'], editable: true, readOnly: null,
  mql: { domain: 'saas.xmi', texts: { 'Query 1': MQL }, builder: { 'Query 1': null }, scripts: {}, globalScript: null } });
const mdx = (id: string): DataSource => ({ id, class: MDX_CLASS.banded, label: 'OLAP (Mondrian)', queries: ['Query 1'], editable: true, readOnly: null,
  mdx: { family: 'mondrian', mode: 'banded', catalog: 'SteelWheels', connection: 'jndi', texts: { 'Query 1': 'SELECT {} ON COLUMNS FROM [SteelWheelsSales]' }, scripts: {}, globalScript: null } });

/* CWBA-1346: a new Metadata or MDX data source runs its query before the report is saved; the server builds and checks it. */
describe('run a query on a data source not saved yet (CWBA-1346)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const runButton = () => [...document.querySelectorAll('button')].find((b) => /^Run/.test(b.textContent?.trim() ?? '')) as HTMLButtonElement | undefined;
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };

  const open = async (editor: ReactNode) => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{editor}</QueryClientProvider>));
    await settle();
  };
  const run = async () => {
    await until(() => !!runButton() && !runButton()!.disabled);
    await act(async () => runButton()!.click());
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(sourcesApi, 'list').mockResolvedValue({ approved: { sql: [], olap: [{ name: 'SteelWheels', label: 'SteelWheels' }] }, author: true, admin: false });
    vi.spyOn(metaApi, 'models').mockResolvedValue([{ domain: 'saas.xmi', model: 'BV_REVENUE', name: 'Revenue (MRR)', description: '' }] as never);
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'saas.xmi', model: 'BV_REVENUE', name: 'Revenue (MRR)', categories: [] } as never);
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.restoreAllMocks(); });

  it('a new Metadata source sends itself with the run', async () => {
    const test = vi.spyOn(fieldsApi, 'test').mockResolvedValue({ columns: [], rows: [] } as never);
    const s = mql('new:7');
    await open(<MqlEditor doc={docWith(s)} sourceId="new:7" edit={() => true} onClose={() => {}} />);
    expect(document.body.textContent).not.toContain('Save the report to run');
    await run();
    expect(test).toHaveBeenCalledTimes(1);
    const req = test.mock.calls[0][0];
    expect(req.source).toBe('new:7');
    expect(req.newSource?.class).toBe(PMD_CLASS);
    expect(req.newSource?.mql?.domain).toBe('saas.xmi');
  });

  it('a saved Metadata source does not send itself', async () => {
    const test = vi.spyOn(fieldsApi, 'test').mockResolvedValue({ columns: [], rows: [] } as never);
    await open(<MqlEditor doc={docWith(mql('d0'))} sourceId="d0" edit={() => true} onClose={() => {}} />);
    await run();
    expect(test.mock.calls[0][0].newSource).toBeUndefined();
  });

  it('a new MDX source sends itself with the run', async () => {
    const test = vi.spyOn(fieldsApi, 'test').mockResolvedValue({ columns: [], rows: [] } as never);
    await open(<MdxEditor doc={docWith(mdx('new:8'))} sourceId="new:8" edit={() => true} onClose={() => {}} />);
    expect(document.body.textContent).not.toContain('Save the report to run');
    await run();
    expect(test).toHaveBeenCalledTimes(1);
    const req = test.mock.calls[0][0];
    expect(req.newSource?.class).toBe(MDX_CLASS.banded);
    expect(req.newSource?.mdx?.catalog).toBe('SteelWheels');
  });
});
