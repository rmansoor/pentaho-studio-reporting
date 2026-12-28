/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { assistantApi, type AssistantSettingsView } from './assistantApi';
import { AssistantSettingsDialog } from './ReportAssistant';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  toast: vi.fn(),
}));

describe('the report assistant’s settings, for administrators (CWBA-1007)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let state: AssistantSettingsView;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const text = () => document.body.textContent!;
  const turn = vi.spyOn(assistantApi, 'turn');
  const audit = vi.spyOn(assistantApi, 'audit');

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    state = { enabled: false, updatedBy: null, updatedAt: 0, provider: { provider: 'claude', label: 'Claude', model: 'claude-sonnet-5-5', ready: true }, problem: null };
    vi.spyOn(assistantApi, 'settings').mockImplementation(async () => state);
    vi.spyOn(assistantApi, 'summaries').mockImplementation(async () => ({ dailyCap: 50, usedToday: 0, schedules: [] }));
    turn.mockReset().mockImplementation(async (on) => (state = { ...state, enabled: on }));
    audit.mockReset().mockImplementation(async (_offset, user) => ({
      entries: user === 'nobody' ? [] : [{ at: 1, user: 'suzy', data: 'claims.xmi/BV_CLAIMS', request: 'paid by region', outcome: 'draft', detail: null, calls: 2, inputTokens: 900, outputTokens: 120, provider: 'claude' }],
      matching: user === 'nobody' ? 0 : 1, kept: 1000,
    }));
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><AssistantSettingsDialog open onClose={() => {}} /></QueryClientProvider>));
    await until(() => text().includes('paid by region'));
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('off at first; one click turns it on; the shared provider is named, never a key', async () => {
    const box = document.querySelector<HTMLInputElement>('input[type=checkbox]')!;
    expect(box.checked).toBe(false);
    expect(text()).toContain('AI provider: Claude, claude-sonnet-5-5');
    await act(async () => box.click());
    await until(() => turn.mock.calls.length === 1);
    expect(turn).toHaveBeenCalledWith(true);
    await until(() => document.querySelector<HTMLInputElement>('input[type=checkbox]')!.checked);
  });

  it('lists the requests, filtered by user', async () => {
    const row = document.querySelector('tbody tr')!.textContent!;
    for (const s of ['suzy', 'claims.xmi/BV_CLAIMS', 'paid by region', 'Draft', '2, 900/120']) expect(row).toContain(s);
    const filter = document.querySelector<HTMLInputElement>('input[aria-label="Filter by user"]')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(filter, 'nobody');
      filter.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await until(() => text().includes('No requests yet.'));
    expect(audit).toHaveBeenLastCalledWith(0, 'nobody');
  });

  it('says where to set a provider when there is none', async () => {
    state = { ...state, provider: null };
    await act(async () => root.unmount());
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient()}><AssistantSettingsDialog open onClose={() => {}} /></QueryClientProvider>));
    await until(() => text().includes('No AI provider is set.'));
  });
});
