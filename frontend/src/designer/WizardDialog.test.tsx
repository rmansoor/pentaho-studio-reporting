/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { designerApi, fieldsApi, type DesignerDocument } from './designerApi';
import { WizardDialog } from './WizardDialog';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Button: ({ children, ...p }: { children: ReactNode } & Record<string, unknown>) => <button {...p}>{children}</button>,
  toast: vi.fn(),
}));

const doc: DesignerDocument = {
  version: 1, path: '/home/suzy/Sales.prpt', fileVersion: '3', lastModified: 5, bundle: [], opaqueValues: 0, parameters: [],
  report: {
    id: 'r', type: 'master-report', name: 'Sales', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, query: 'sales',
    dataSources: [{ id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.TableDataFactory', label: 'Table', queries: ['sales', 'other'], editable: true }],
  },
};

describe('report wizard dialog (RD-12.2)', () => {
  let root: ReturnType<typeof createRoot>;
  let el: HTMLElement;
  let done: ReturnType<typeof vi.fn<() => void>>;
  const show = (dirty = false) => act(async () => {
    root.render(<QueryClientProvider client={new QueryClient()}><WizardDialog open doc={doc} dirty={dirty} onClose={() => {}} onDone={done} /></QueryClientProvider>);
  });
  const button = (text: string) => [...el.querySelectorAll('button')].find((b) => b.textContent?.trim() === text || b.getAttribute('aria-label') === text)!;
  const click = (text: string) => act(async () => button(text).click());

  beforeEach(() => {
    done = vi.fn<() => void>();
    el = document.createElement('div');
    document.body.appendChild(el);
    root = createRoot(el);
    vi.spyOn(designerApi, 'templates').mockResolvedValue({ templates: [{ id: 'shipped:jade', name: 'Jade', shipped: true }] } as never);
    vi.spyOn(designerApi, 'wizardOptions').mockResolvedValue({ aggregations: [{ class: 'org.pentaho.reporting.engine.classic.core.function.ItemSumFunction', label: 'Sum' }] });
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ notes: [], fields: [
      { name: 'REGION', type: 'java.lang.String', source: 'table' }, { name: 'AMOUNT', type: 'java.math.BigDecimal', source: 'table' },
    ] });
    vi.spyOn(designerApi, 'wizard').mockResolvedValue({ fileVersion: '4', lastModified: 6 });
  });
  afterEach(() => {
    act(() => root.unmount());
    el.remove();
    vi.restoreAllMocks();
  });

  it('walks the four steps and sends the answers', async () => {
    await show();
    await vi.waitFor(() => expect(button('Jade')).toBeTruthy());
    await click('Jade');
    await click('Next');
    expect(el.querySelector<HTMLSelectElement>('select[aria-label="Query"]')!.value).toBe('sales');
    await click('Next');
    await vi.waitFor(() => expect(button('Group by REGION')).toBeTruthy());
    expect(fieldsApi.get).toHaveBeenCalledWith('/home/suzy/Sales.prpt', expect.anything(), 'sales');
    expect(button('Next').disabled).toBe(true);
    await click('Group by REGION');
    await click('Show AMOUNT');
    await click('Next');
    await act(async () => {
      const total = el.querySelector<HTMLSelectElement>('select[aria-label="Total of AMOUNT"]')!;
      total.value = 'org.pentaho.reporting.engine.classic.core.function.ItemSumFunction';
      total.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await click('Make the report');
    expect(designerApi.wizard).toHaveBeenCalledWith(doc, {
      template: 'shipped:jade', query: 'sales', groups: [{ field: 'REGION' }],
      fields: [{ field: 'AMOUNT', aggregation: 'org.pentaho.reporting.engine.classic.core.function.ItemSumFunction' }],
    });
    expect(done).toHaveBeenCalled();
  });

  it('works on the saved report only', async () => {
    await show(true);
    expect(el.textContent).toContain('save your changes');
    for (const _ of [1, 2]) await click('Next');
    await vi.waitFor(() => expect(button('Show AMOUNT')).toBeTruthy());
    await click('Show AMOUNT');
    await click('Next');
    expect(button('Make the report').disabled).toBe(true);
  });
});
