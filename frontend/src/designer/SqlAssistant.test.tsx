/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { sourcesApi } from '@studio/common/lib/api';
import { assistantApi } from './assistantApi';
import { fieldsApi, type DataSource, type DesignerDocument, type DesignerElement } from './designerApi';
import type { Op } from './ops';
import { SaveStateContext, type SaveState } from './saveState';
import { SqlEditor } from './SqlEditor';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const source: DataSource = {
  id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'Orders', queries: ['Main'], editable: true,
  sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { Main: 'SELECT * FROM ORDERS' }, scripts: {}, globalScript: null },
};
const doc: DesignerDocument = { version: 1, path: '/home/suzy/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', query: 'Main', dataSources: [source], children: [] }) };

describe('the SQL editor’s assistant (CWBA-1010)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let on = true;
  let author = true;
  const ask = vi.spyOn(assistantApi, 'sql');
  const test = vi.spyOn(fieldsApi, 'test');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('button')].find((e) => e.textContent?.trim() === name);
  const click = async (name: string) => { await act(async () => button(name)!.click()); await settle(); };
  const text = () => document.body.textContent!;
  const request = () => document.querySelector<HTMLInputElement>('section[aria-label="SQL assistant"] input');
  const editor = () => document.querySelector<HTMLTextAreaElement>('textarea[aria-label="SQL"]')!;
  const type = async (el: HTMLInputElement, v: string) => act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
  });
  const open = async (edit: (op: Op) => boolean = () => true, stored: DataSource[] = [source], d: DesignerDocument = doc, saved: SaveState = { dirty: false, saving: false }) => {
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <SaveStateContext.Provider value={saved}><SqlEditor doc={d} sourceId="d0" stored={stored} edit={edit} onClose={() => {}} /></SaveStateContext.Provider></QueryClientProvider>));
    await settle();
  };

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(assistantApi, 'status').mockImplementation(async () => ({ available: on, enabled: on, providerReady: true, canUse: true, admin: false }));
    vi.spyOn(sourcesApi, 'list').mockImplementation(async () => ({ approved: { sql: [{ name: 'SampleData', label: 'SampleData' }], olap: [] }, admin: false, author, scripting: false }));
    ask.mockReset();
    test.mockReset();
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); on = true; author = true; });

  it('writes a query; Use puts it in the editor and runs nothing, and Apply keeps it', async () => {
    ask.mockResolvedValue({ answer: { action: 'sql', sql: 'SELECT REGION, SUM(TOTAL) FROM ORDERS GROUP BY REGION', explanation: 'Sales per region.' } });
    const edit = vi.fn(() => true);
    await open(edit);
    await until(() => !!request());
    await type(request()!, 'sales per region');
    await click('Write');
    expect(ask).toHaveBeenCalledWith('write', '/home/suzy/a.prpt', 'd0', 'sales per region', '', null, [], expect.anything());
    await until(() => text().includes('Sales per region.'));
    expect(editor().value).toBe('SELECT * FROM ORDERS');
    await click('Use this query');
    expect(editor().value).toBe('SELECT REGION, SUM(TOTAL) FROM ORDERS GROUP BY REGION');
    expect(test).not.toHaveBeenCalled(); // never run automatically
    expect(edit).not.toHaveBeenCalled();
    await click('Apply');
    expect(JSON.stringify(edit.mock.calls[0])).toContain('SELECT REGION, SUM(TOTAL) FROM ORDERS GROUP BY REGION');
  });

  /** CWBA-1448: the server reads the saved report, so the editor sends its parameters, a new unsaved one included. */
  it('sends the report\'s parameters as the editor has them, saved or not', async () => {
    ask.mockResolvedValue({ answer: { action: 'sql', sql: 'SELECT 1', explanation: 'x' } });
    const plain = 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter';
    await open(undefined, [source], { ...doc, parameters: [{ name: 'Year', class: plain, valueType: 'java.lang.Integer', mandatory: false },
      { name: 'Month', class: plain, valueType: 'java.lang.Integer', mandatory: false }] });
    await until(() => !!request());
    await type(request()!, 'sales in ${Year} and ${Month}');
    await click('Write');
    expect(ask).toHaveBeenCalledWith('write', '/home/suzy/a.prpt', 'd0', 'sales in ${Year} and ${Month}', '', null, ['Year', 'Month'], expect.anything());
  });

  /** CWBA-1448/1449: with unsaved changes the assistant says it reads the saved report and offers Save. */
  it('says it reads the saved report while there are unsaved changes, and Save saves', async () => {
    const save = vi.fn();
    await open(undefined, [source], doc, { dirty: true, saving: false, save });
    await until(() => !!request());
    const note = () => document.querySelector('section[aria-label="SQL assistant"] [role="note"]');
    expect(note()?.textContent).toContain('The assistant reads the saved report. Save first to include your changes.');
    await act(async () => [...note()!.querySelectorAll('button')].find((b) => b.textContent === 'Save')!.click());
    expect(save).toHaveBeenCalledOnce();
    await act(async () => root.unmount());
    host.remove();
    await open(undefined, [source], doc, { dirty: false, saving: false, save });
    await until(() => !!request());
    expect(note()).toBeNull();
  });

  it('after a failed run, Fix sends the query and that error', async () => {
    test.mockResolvedValue({ query: 'Main', notes: [], error: 'Column "REGOIN" not found' });
    ask.mockResolvedValue({ answer: { action: 'sql', sql: 'SELECT REGION FROM ORDERS', explanation: 'REGOIN was misspelt.' } });
    await open();
    await until(() => !!request());
    expect(button('Fix it')).toBeUndefined();
    await click('Run query');
    await until(() => !!button('Fix it'));
    await click('Fix it');
    expect(ask).toHaveBeenCalledWith('fix', '/home/suzy/a.prpt', 'd0', '', 'SELECT * FROM ORDERS', 'Column "REGOIN" not found', [], expect.anything());
  });

  it('a query that failed the checks is shown with why and can’t be used', async () => {
    ask.mockResolvedValue({ answer: { action: 'unchecked', sql: 'DELETE FROM ORDERS', explanation: '', error: 'Only SELECT queries are allowed' } });
    await open();
    await until(() => !!request());
    await type(request()!, 'clear it');
    await click('Write');
    await until(() => text().includes('This query can’t be used: Only SELECT queries are allowed'));
    expect(button('Use this query')).toBeUndefined();
  });

  it('is not offered when off, without the permission to write queries, or on an unsaved connection', async () => {
    on = false;
    await open();
    await settle();
    expect(request()).toBeNull();
    await act(async () => root.unmount());
    host.remove();
    on = true;
    author = false;
    await open();
    await settle();
    expect(request()).toBeNull();
    await act(async () => root.unmount());
    host.remove();
    author = true;
    await open(undefined, []); // not saved yet: the server can't read its tables
    await settle();
    expect(request()).toBeNull();
  });
});
