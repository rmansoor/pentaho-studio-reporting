/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { assistantApi, type ProposedParameter } from './assistantApi';
import type { DesignerDocument } from './designerApi';
import type { Op } from './ops';
import { SaveStateContext, type SaveState } from './saveState';
import { ParameterEditor } from './ParameterEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ children, footer }: { children: ReactNode; footer?: ReactNode }) => <div role="dialog">{children}{footer}</div>,
  toast: vi.fn(),
}));

const doc = {
  path: '/home/suzy/a.prpt', fileVersion: '1', parameters: [],
  report: { id: 'r', type: 'master-report', query: 'Main', dataSources: [{ id: 'd0', class: 'sql', label: 'SQL', queries: ['Main'], editable: true,
    sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { Main: 'SELECT REGION, SALES FROM ORDERS' }, scripts: {}, globalScript: null } }] },
} as unknown as DesignerDocument;

const regions: ProposedParameter = { name: 'Regions', label: 'Regions', type: 'text', multi: true, mandatory: true, values: 'REGION', default: null, defaultFormula: null,
  filter: { column: 'REGION', op: 'in' } };

describe('the parameter editor’s assistant (CWBA-1009)', () => {
  let root: ReturnType<typeof createRoot>;
  let on = true;
  const ask = vi.spyOn(assistantApi, 'parameters');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('button')].find((e) => e.textContent?.trim() === name);
  const click = async (name: string) => { await act(async () => button(name)!.click()); await settle(); };
  const text = () => document.body.textContent!;
  const request = () => document.querySelector<HTMLInputElement>('section[aria-label="Parameter assistant"] input');
  const type = async (el: HTMLInputElement, v: string) => act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
  });
  const render = async (edit: (op: Op) => void, d = doc, saved: SaveState = { dirty: false, saving: false }) => {
    root = createRoot(document.body.appendChild(document.createElement('div')));
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SaveStateContext.Provider value={saved}><ParameterEditor doc={d} open edit={edit} onClose={() => {}} /></SaveStateContext.Provider>
    </QueryClientProvider>));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(assistantApi, 'status').mockImplementation(async () => ({ available: on, enabled: on, providerReady: true, canUse: true, admin: false }));
    ask.mockReset();
  });
  afterEach(async () => { await act(async () => root.unmount()); document.body.innerHTML = ''; on = true; });

  /** CWBA-1449: the parameter assistant reads the saved report's query and columns: say so while there are unsaved changes. */
  it('says it reads the saved report while there are unsaved changes, and Save saves', async () => {
    const save = vi.fn();
    const note = () => document.querySelector('section[aria-label="Parameter assistant"] [role="note"]');
    await render(vi.fn(), doc, { dirty: true, saving: true, save });
    await until(() => !!request());
    expect(note()?.textContent).toContain('The assistant reads the saved report. Save first to include your changes.');
    expect(note()!.querySelector('button')!.disabled).toBe(true); // already saving
    await act(async () => root.unmount());
    await render(vi.fn(), doc, { dirty: true, saving: false, save });
    await until(() => !!request());
    await act(async () => note()!.querySelector('button')!.click());
    expect(save).toHaveBeenCalledOnce();
    await act(async () => root.unmount());
    await render(vi.fn(), doc);
    await until(() => !!request());
    expect(note()).toBeNull();
  });

  it('proposes parameters, adds them to the list, and Apply wires them into the query as one step', async () => {
    ask.mockResolvedValue({ answer: { action: 'parameters', parameters: [regions], explanation: 'A region filter.' } });
    const edit = vi.fn();
    await render(edit);
    await until(() => !!request());
    await type(request()!, 'a region filter');
    await click('Propose');
    expect(ask).toHaveBeenCalledWith('/home/suzy/a.prpt', 'a region filter', expect.anything());
    await until(() => text().includes('A region filter.'));
    expect(text()).toContain('chosen from the values of REGION');
    expect(text()).toContain('keeps rows where REGION ∈ Regions');
    await click('Add to the list');
    expect([...document.querySelectorAll('[role="option"]')].map((o) => o.textContent)).toEqual([expect.stringContaining('Regions')]);
    expect(edit).not.toHaveBeenCalled(); // nothing changes before Apply
    await click('Apply');
    expect(edit).toHaveBeenCalledTimes(1);
    const op = edit.mock.calls[0][0];
    expect(op.kind).toBe('batch');
    expect(op.ops[0].dataSources[0].sql.texts.Main).toContain('WHERE q.REGION IN (${Regions})');
    expect(op.ops[1].parameters[0]).toMatchObject({ name: 'Regions', query: 'RegionsValues', multiSelect: true });
  });

  it('removing an added parameter before Apply leaves the query as it was', async () => {
    ask.mockResolvedValue({ answer: { action: 'parameters', parameters: [regions], explanation: '' } });
    const edit = vi.fn();
    await render(edit, { ...doc, parameters: [{ name: 'Keep', class: 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter', valueType: 'java.lang.String', mandatory: false }] } as DesignerDocument);
    await until(() => !!request());
    await type(request()!, 'region');
    await click('Propose');
    await until(() => !!button('Add to the list'));
    await click('Add to the list');
    await act(async () => document.querySelector<HTMLButtonElement>('button[aria-label="Delete Regions"]')!.click());
    await click('Apply');
    expect(edit).not.toHaveBeenCalled(); // the list is the report's again: nothing to change, the query included
  });

  it('a proposal that failed the checks is shown with what’s wrong and can’t be added', async () => {
    ask.mockResolvedValue({ answer: { action: 'unchecked', parameters: [regions], explanation: '', errors: ['Regions: values "ZONE" isn\'t a column of the report\'s query'] } });
    await render(vi.fn());
    await until(() => !!request());
    await type(request()!, 'zones');
    await click('Propose');
    await until(() => text().includes("don't fit the report"));
    expect(text()).toContain('"ZONE" isn\'t a column');
    expect(button('Add to the list')).toBeUndefined();
  });

  it('a name the list already has can’t be added twice', async () => {
    ask.mockResolvedValue({ answer: { action: 'parameters', parameters: [regions], explanation: '' } });
    await render(vi.fn(), { ...doc, parameters: [{ name: 'Regions', class: 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter', valueType: 'java.lang.String', mandatory: false }] } as DesignerDocument);
    await until(() => !!request());
    await type(request()!, 'region');
    await click('Propose');
    await until(() => text().includes('already has a parameter named Regions'));
    expect(button('Add to the list')).toBeUndefined();
  });

  it('is not shown when the assistant is off', async () => {
    on = false;
    await render(vi.fn());
    await settle();
    expect(request()).toBeNull();
  });
});
