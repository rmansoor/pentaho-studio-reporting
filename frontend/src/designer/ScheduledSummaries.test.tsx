/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { assistantApi, type ScheduledSummaries } from './assistantApi';
import { AssistantSettingsDialog } from './ReportAssistant';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  toast: vi.fn(),
}));

describe('scheduled summaries, chosen by administrators (CWBA-1011)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let state: ScheduledSummaries;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 100 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const text = () => document.body.textContent!;
  const box = (label: string) => document.querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)!;
  const save = vi.spyOn(assistantApi, 'saveSummaries');

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    state = {
      dailyCap: 50, usedToday: 3, schedules: [
        { lineage: 'L1', name: 'Weekly sales', owner: 'suzy', path: '/home/suzy/weekly.xtable', summary: false, groupNames: false },
        { lineage: 'L2', name: 'Monthly', owner: 'joe', path: '/public/monthly.xtable', summary: true, groupNames: true },
      ],
    };
    vi.spyOn(assistantApi, 'settings').mockImplementation(async () => ({ enabled: true, updatedBy: null, updatedAt: 0, provider: null, problem: null }));
    vi.spyOn(assistantApi, 'audit').mockImplementation(async () => ({ entries: [], matching: 0, kept: 1000 }));
    vi.spyOn(assistantApi, 'summaries').mockImplementation(async () => state);
    save.mockReset().mockImplementation(async (dailyCap, schedules) => {
      state = { ...state, dailyCap, schedules: state.schedules.map((r) => {
        const on = schedules.find((s) => s.lineage === r.lineage);
        return { ...r, summary: !!on, groupNames: !!on?.groupNames };
      }) };
      return state;
    });
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><AssistantSettingsDialog open onClose={() => {}} /></QueryClientProvider>));
    await until(() => text().includes('Weekly sales'));
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('says plainly that totals are sent, and lists the schedules with owner and report', () => {
    expect(text()).toContain('the AI provider is sent the report\'s totals');
    expect(text()).toContain('No rows are sent.');
    expect(text()).toContain('3 used today');
    expect(text()).toContain('/home/suzy/weekly.xtable');
    expect(box('Summary: Weekly sales').checked).toBe(false);
    expect(box('Group names: Weekly sales').disabled).toBe(true);
    expect(box('Group names: Monthly').checked).toBe(true);
  });

  it('saves the ticked schedules and the daily limit; unticking a summary unticks its group names', async () => {
    await act(async () => box('Summary: Weekly sales').click());
    await act(async () => box('Group names: Weekly sales').click());
    await act(async () => box('Summary: Monthly').click());
    expect(box('Group names: Monthly').checked).toBe(false);
    const cap = document.querySelector<HTMLInputElement>('input[inputmode="numeric"]')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(cap, '10');
      cap.dispatchEvent(new Event('input', { bubbles: true }));
    });
    const button = [...document.querySelectorAll('button')].find((b) => b.textContent === 'Save summaries')!;
    await act(async () => button.click());
    await until(() => save.mock.calls.length === 1);
    expect(save).toHaveBeenCalledWith(10, [{ lineage: 'L1', groupNames: true }]);
  });

  it('won\'t save a daily limit that isn\'t a whole number', async () => {
    const cap = document.querySelector<HTMLInputElement>('input[inputmode="numeric"]')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(cap, '-1');
      cap.dispatchEvent(new Event('input', { bubbles: true }));
    });
    const button = [...document.querySelectorAll('button')].find((b) => b.textContent === 'Save summaries')!;
    expect(button.disabled).toBe(true);
    expect(cap.getAttribute('aria-invalid')).toBe('true');
  });
});
