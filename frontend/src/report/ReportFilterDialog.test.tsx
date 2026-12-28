/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { MetaColumn } from '@studio/common/lib/types';
import { ReportFilterDialog } from './ReportFilterDialog';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ children, footer }: { children: ReactNode; footer?: ReactNode }) => <div role="dialog">{children}{footer}</div>,
  Select: () => null,
  Toggle: ({ label }: { label: string }) => <span>{label}</span>,
}));

const column = { id: 'LC_YEAR', name: 'Year', category: 'BC_DATE', dataType: 'NUMERIC' } as unknown as MetaColumn;

describe('the filter dialog', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const show = (more: object) => act(async () => root.render(
    <QueryClientProvider client={new QueryClient()}><ReportFilterDialog open domain="d" model="m" column={column} onClose={() => {}} onSave={() => {}} {...more} /></QueryClientProvider>));
  const apply = () => [...host.querySelectorAll('button')].find((b) => b.textContent === 'Apply')!;

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
  });

  it('offers a prompt in Quick report, and a filter then needs a value or a prompt', async () => {
    await show({});
    expect(host.textContent).toContain('Ask for this value');
    expect(apply().disabled).toBe(true);
  });

  it('offers none in the web Report Designer, and says how to ask for the value (CWBA-430)', async () => {
    const onSave = vi.fn();
    await show({ prompts: false, onSave });
    expect(host.textContent).not.toContain('Ask for this value');
    expect(host.textContent).toContain('report parameter');
    await act(async () => apply().click());
    expect(onSave.mock.calls[0][0]).toMatchObject({ column: 'LC_YEAR', values: [] });
    expect(onSave.mock.calls[0][0].prompt).toBeUndefined();
  });

  it('stores what the filter compares, also each row\'s value (CWBA-529)', async () => {
    const onSave = vi.fn();
    await show({ prompts: false, onSave });
    await act(async () => apply().click());
    expect(onSave.mock.calls[0][0]).toMatchObject({ aggregation: 'NONE' });
  });

  it('keeps a stored total', async () => {
    const onSave = vi.fn();
    const existing = { id: 'f1', column: 'LC_YEAR', category: 'BC_DATE', caption: 'Year', dataType: 'NUMERIC', op: 'GT', values: ['5'], aggregation: 'AVERAGE' };
    await show({ prompts: false, onSave, existing });
    await act(async () => apply().click());
    expect(onSave.mock.calls[0][0]).toMatchObject({ aggregation: 'AVERAGE', op: 'GT', values: ['5'] });
  });
});
