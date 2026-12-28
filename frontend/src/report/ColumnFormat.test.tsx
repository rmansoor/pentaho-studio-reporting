/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { ReportColumn } from '@studio/common/lib/types';
import { ColumnFormat } from './ColumnFormat';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
}));
(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const col = { id: 'c1', column: 'PAID', caption: 'Paid %', dataType: 'NUMERIC', format: { category: 'percent', decimals: 1 } } as ReportColumn;
let host: HTMLDivElement;
let root: Root;
const onChange = vi.fn();
const button = (name: string) => [...host.querySelectorAll('button')].find((b) => b.textContent?.includes(name))!;
const type = (v: string) => act(async () => {
  const box = host.querySelector<HTMLInputElement>('input[aria-label=Pattern]')!;
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(box, v);
  box.dispatchEvent(new Event('input', { bubbles: true }));
});

beforeEach(async () => {
  onChange.mockReset();
  host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  await act(async () => root.render(<QueryClientProvider client={new QueryClient()}><ColumnFormat col={col} onChange={onChange} /></QueryClientProvider>));
  await act(async () => button('Change').click());
});
afterEach(() => { act(() => root.unmount()); host.remove(); });

it('opens the shared format editor on the column’s format, without a null text a quick report can’t keep', () => {
  expect(host.querySelector('[role=dialog]')?.getAttribute('aria-label')).toBe('Number format: Paid %');
  expect(host.querySelector<HTMLInputElement>('input[aria-label=Pattern]')?.value).toBe('#,##0.0%');
  expect(host.querySelector('input[aria-label="Null text"]')).toBeNull();
});

it('saves a pattern as the column’s format, and refuses one a quick report can’t keep', async () => {
  await type('#,##0;(#,##0)');
  expect(button('Save').disabled).toBe(true);
  expect(host.textContent).toContain('A quick report can show numbers as');
  await type("'€'#,##0.00");
  await act(async () => button('Save').click());
  expect(onChange).toHaveBeenCalledExactlyOnceWith({ category: 'currency', decimals: 2, currencySymbol: '€' });
});

it('changes nothing when saved as it was', async () => {
  await act(async () => button('Save').click());
  expect(onChange).not.toHaveBeenCalled();
  expect(host.querySelector('[role=dialog]')).toBeNull();
});
