/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { assistantApi } from './assistantApi';
import { fieldsApi, formulaApi } from './designerApi';
import { FormulaEditor } from './FormulaEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  toast: vi.fn(),
}));

describe('the formula editor’s assistant (CWBA-1008)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let on = true;
  const save = vi.fn();
  const ask = vi.spyOn(assistantApi, 'formula');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('button')].find((e) => e.textContent?.trim() === name);
  const click = async (name: string) => { await act(async () => button(name)!.click()); await settle(); };
  const text = () => document.body.textContent!;
  const type = async (el: HTMLInputElement | HTMLTextAreaElement, v: string) => act(async () => {
    Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')!.set!.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
  });
  const request = () => document.querySelector<HTMLInputElement>('section[aria-label="Formula assistant"] input')!;

  const render = async (formula: string) => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <FormulaEditor open title="Margin" formula={formula} path="/home/suzy/a.prpt" fileVersion="1" onCancel={() => {}} onSave={save} />
    </QueryClientProvider>));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    save.mockReset();
    vi.spyOn(assistantApi, 'status').mockImplementation(async () => ({ available: on, enabled: on, providerReady: true, canUse: true, admin: false }));
    vi.spyOn(formulaApi, 'check').mockImplementation(async (f: string) => (f.split('(').length === f.split(')').length
      ? { ok: true, functions: [], references: [] } : { ok: false, error: { message: 'Missing )', start: 0, end: 1 } }));
    vi.spyOn(formulaApi, 'functions').mockResolvedValue({ categories: [], count: 0 });
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [{ name: 'Revenue', type: 'java.math.BigDecimal', source: 'table' }, { name: 'Cost', type: 'java.math.BigDecimal', source: 'table' }], notes: [] });
    ask.mockReset();
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); on = true; });

  it('writes a formula the engine accepted; Use puts it in the editor, and Save saves it', async () => {
    ask.mockResolvedValue({ answer: { action: 'formula', formula: '=([Revenue] - [Cost]) / [Revenue]', explanation: 'Revenue less cost, as a share of revenue.' } });
    await render('=');
    await until(() => !!request());
    expect(button('Write')!.disabled).toBe(true);
    expect(button('Explain')!.disabled).toBe(true); // nothing to explain yet
    await type(request(), 'margin %');
    await click('Write');
    await until(() => text().includes('Revenue less cost'));
    // only the request and the report's path go: its fields are read on the server
    expect(ask.mock.calls[0].slice(0, 4)).toEqual(['write', '/home/suzy/a.prpt', 'margin %', '=']);
    expect(save).not.toHaveBeenCalled();
    await click('Use this formula');
    const editor = document.querySelector<HTMLTextAreaElement>('[role=dialog] textarea')!;
    expect(editor.value).toBe('=([Revenue] - [Cost]) / [Revenue]');
    await until(() => !button('Save formula')?.disabled);
    await click('Save formula');
    expect(save).toHaveBeenCalledWith('=([Revenue] - [Cost]) / [Revenue]');
  });

  it('offers Fix when the formula fails; a proposal the engine refused is shown with its error and can’t be used', async () => {
    ask.mockResolvedValue({ answer: { action: 'unfixed', formula: '=NOSUCH([Revenue])', explanation: 'x', error: { message: 'NOSUCH isn’t a formula function' } } });
    await render('=([Revenue] - [Cost]');
    await until(() => !!button('Fix it'));
    await click('Fix it');
    await until(() => text().includes('The report engine refused this formula: NOSUCH isn’t a formula function'));
    expect(ask.mock.calls[0][0]).toBe('fix');
    expect(button('Use this formula')).toBeUndefined();
    expect(document.querySelector<HTMLTextAreaElement>('[role=dialog] textarea')!.value).toBe('=([Revenue] - [Cost]');
  });

  it('explains the formula in the editor, and asks when unclear', async () => {
    ask.mockResolvedValueOnce({ answer: { action: 'explain', explanation: 'Revenue less cost.' } });
    await render('=[Revenue]-[Cost]');
    await until(() => !!button('Explain'));
    expect(button('Fix it')).toBeUndefined(); // it doesn't fail
    await click('Explain');
    await until(() => text().includes('Revenue less cost.'));
    ask.mockResolvedValueOnce({ answer: { action: 'ask', question: 'Margin on revenue or on cost?' } });
    await type(request(), 'margin');
    await click('Write');
    await until(() => text().includes('Margin on revenue or on cost?'));
  });

  it('not shown when the assistant is off', async () => {
    on = false;
    await render('=1');
    await settle();
    expect(document.querySelector('section[aria-label="Formula assistant"]')).toBeNull();
    expect(button('Write')).toBeUndefined();
  });
});
