/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import type { Op } from './ops';
import { addQuery, PMD_CLASS } from './dataSources';
import { MqlEditor } from './MqlEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const source = (texts: Record<string, string>): DataSource => ({
  id: 'd0', class: PMD_CLASS, label: 'Metadata', queries: Object.keys(texts), editable: true, readOnly: null,
  mql: { domain: 'saas.xmi', texts, builder: Object.fromEntries(Object.keys(texts).map((q) => [q, null])), scripts: {}, globalScript: null },
});
const docWith = (s: DataSource): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', children: [], dataSources: [s] }) });
const MQL = '<mql><domain_id>saas.xmi</domain_id><model_id>BV_REVENUE</model_id><selections><selection><view>V</view><column>C</column></selection></selections></mql>';

/* CWBA-1272: a Metadata query with nothing in it yet opens in the field picker, not as MQL to type. */
describe('empty Metadata queries open in the builder (CWBA-1272)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let ops: Op[];
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const text = () => document.querySelector('[role="dialog"]')?.textContent ?? '';
  const button = (name: string) => [...document.querySelectorAll('button')].find((b) => b.textContent?.trim() === name || b.getAttribute('aria-label') === name);

  const open = async (doc: DesignerDocument) => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MqlEditor doc={doc} sourceId="d0" edit={(op) => { ops.push(op); return true; }} onClose={() => {}} /></QueryClientProvider>));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    ops = [];
    vi.spyOn(sourcesApi, 'list').mockResolvedValue({ approved: { sql: [], olap: [] }, author: true, admin: false });
    vi.spyOn(metaApi, 'models').mockResolvedValue([{ domain: 'saas.xmi', model: 'BV_REVENUE', name: 'Revenue (MRR)', description: '' }] as never);
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'saas.xmi', model: 'BV_REVENUE', name: 'Revenue (MRR)', categories: [{ id: 'BC_REVENUE_MONTH', name: 'Month', columns: [
      { id: 'LC_YEAR', name: 'Year', category: 'BC_REVENUE_MONTH', dataType: 'NUMERIC', aggregations: [], defaultAggregation: 'NONE' },
      { id: 'LC_MRR', name: 'MRR', category: 'BC_REVENUE_MONTH', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM' },
    ] }] } as never);
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('a query added in the data sources panel opens with the model and its fields', async () => {
    const doc = docWith(source({}));
    const added = addQuery(doc.report, 'd0');
    expect(added.op).toBeTruthy();
    const s = (added.op as { dataSources: DataSource[] }).dataSources[0];
    expect(s.mql!.builder[added.name]).toBeNull(); // the panel keeps the data as it was; the editor shows the builder
    await open(docWith(s));
    await until(() => text().includes('Year') && text().includes('MRR'));
    expect(text()).toContain('Edit as MQL…');
    expect(text()).not.toContain('edited as MQL');
  });

  it('a query with MQL the builder cannot show still opens as MQL', async () => {
    await open(docWith(source({ 'Query 1': MQL })));
    await until(() => text().includes('edited as MQL'));
  });

  it('Edit as MQL… still switches to the MQL text', async () => {
    await open(docWith(source({ 'Query 1': '' })));
    await until(() => !!button('Edit as MQL…'));
    await act(async () => button('Edit as MQL…')!.click());
    await until(() => text().includes('edited as MQL'));
  });
});
