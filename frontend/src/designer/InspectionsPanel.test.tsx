/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { fieldsApi, formulaApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { StructurePanel } from './StructurePanel';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null,
}));

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (field: string): DesignerDocument => ({
  version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], resources: [],
  report: el('r', 'master-report', { children: [el('r.0', 'report-header', { children: [
    el('r.0.0', 'text-field', { attributes: { [CORE]: { field } } }),
    el('r.0.1', 'label', { name: 'title', styleExpressions: { 'font-size': { class: 'x', properties: { formula: '=NOSUCH(1)' } } } }),
  ] })] }),
} as unknown as DesignerDocument);

describe('the Checks tab (RD-12.3)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const onSelect = vi.fn();
  const show = async (d: DesignerDocument) => {
    await act(async () => root.render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <StructurePanel doc={d} selection={['r']} onSelect={onSelect} edit={() => true} overlaps={new Set(['r.0.0'])}
          actions={{ cut: () => {}, copy: () => {}, paste: () => {}, duplicate: () => {}, del: () => {} }} />
      </QueryClientProvider>));
    await settle();
    const tab = [...document.querySelectorAll<HTMLElement>('[role=tab]')].find((e) => e.textContent?.includes('Checks'))!;
    await act(async () => tab.click());
    await settle();
  };
  const items = () => [...document.querySelectorAll<HTMLElement>('section[aria-label=Inspections] li button')].map((b) => b.textContent);

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [{ name: 'PRODUCTLINE', type: 'java.lang.String', source: 'table' }], notes: [] });
    vi.spyOn(formulaApi, 'checkAll').mockImplementation(async (formulas) => ({ results: formulas.map(() => ({ ok: false, error: { message: "NOSUCH isn't a formula function" } })) }));
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.restoreAllMocks();
    onSelect.mockReset();
  });

  it('lists what is wrong, and a click selects the element', async () => {
    await show(doc('MISSING'));
    expect(items()).toEqual([
      "text-field shows MISSING, which the report doesn't have",
      "label title: the style font-size: NOSUCH isn't a formula function",
      'text-field overlaps another element in its band',
    ]);
    expect(formulaApi.checkAll).toHaveBeenCalledWith(['=NOSUCH(1)'], expect.anything());
    await act(async () => document.querySelector<HTMLElement>('section[aria-label=Inspections] li button')!.click());
    expect(onSelect).toHaveBeenCalledWith(['r.0.0']);
  });

  it("says so when the fields can't all be listed", async () => {
    vi.mocked(fieldsApi.get).mockResolvedValue({ fields: [], notes: ['A scripting data source is not listed'] });
    await show(doc('MISSING'));
    expect(document.body.textContent).toContain("fields aren't checked");
    expect(items().some((t) => t?.includes('MISSING'))).toBe(false);
  });
});
