/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, metaApi, sourcesApi } from '@studio/common/lib/api';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { quickApi } from './quickApi';
import { assistantApi } from './assistantApi';
import { PMD_CLASS, START_MODEL, START_NS, TABLE_CLASS, startModel } from './dataSources';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
// the file dialog answers with a place for the new report
vi.mock('@studio/common/components/FileDialog', () => ({
  FileDialog: ({ open, mode, onChoose }: { open: boolean; mode: string; onChoose: (p: string) => void }) => (open && mode === 'save' ? <button onClick={() => onChoose('/home/suzy/Claims.prpt')}>Save here</button> : null),
}));

const DRAFT = '/home/suzy/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt';
const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string): DesignerDocument => ({ version: 1, path, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: 'Claims', children: [el('r.0', 'report-header', { children: [] })],
  // as the server sends a new report: the engine's empty Table "default" is its query (CWBA-596)
  query: 'default', dataSources: [{ id: 'd0', class: TABLE_CLASS, label: 'Table', queries: ['default'], editable: true, readOnly: null, table: { tables: { default: { columns: [], rows: [] } } } }] }) });

describe('New › Report (CWBA-383, screen 1b)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let on = true;
  let assistantOn = true;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll<HTMLButtonElement>('button')].find((e) => e.textContent?.trim().startsWith(name) || e.getAttribute('aria-label') === name)!;
  const click = async (name: string) => { await act(async () => button(name).click()); await settle(); };
  // the data is chosen in the shared data picker (CWBA-830): its rows are options
  const dataOption = (name: string) => [...document.querySelectorAll<HTMLElement>('section[aria-label=Data] [role=option]')].find((e) => e.textContent?.startsWith(name));
  const choose = async (name: string) => { await act(async () => dataOption(name)!.click()); await settle(); };
  const quickCreate = vi.spyOn(quickApi, 'create');
  // CWBA-832: a new report starts as the author's unsaved draft; its first Save asks where it goes
  const blankCreate = vi.spyOn(designerApi, 'draft');
  const save = vi.spyOn(designerApi, 'save');
  const saveAs = vi.spyOn(designerApi, 'saveAs');
  const opened = (p: string) => (designerApi.document as unknown as { mock: { calls: unknown[][] } }).mock.calls.some((c) => c[0] === p);

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.spyOn(quickApi, 'enabled').mockImplementation(async () => ({ enabled: on }));
    vi.spyOn(assistantApi, 'status').mockImplementation(async () => ({ available: assistantOn, enabled: assistantOn, providerReady: true, canUse: true, admin: false }));
    vi.spyOn(metaApi, 'models').mockResolvedValue([{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }] as never);
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', categories: [{ id: 'cat', name: 'Claims', columns: [
      { id: 'REGION', name: 'Region', category: 'cat', dataType: 'STRING', aggregations: [], defaultAggregation: 'NONE' },
      { id: 'PAID', name: 'Paid', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM', mask: '$#,##0.00' },
    ] }] } as never);
    vi.spyOn(sourcesApi, 'list').mockResolvedValue({ approved: { sql: [], olap: [] }, author: false, admin: false });
    vi.spyOn(designerApi, 'document').mockImplementation(async (p) => ({ ...doc(p), draft: p === DRAFT }));
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    quickCreate.mockReset().mockImplementation(async () => ({ path: DRAFT, draft: true }));
    blankCreate.mockReset().mockImplementation(async () => ({ path: DRAFT, draft: true as const }));
    save.mockReset().mockResolvedValue({ saved: true, fileVersion: '2', lastModified: 2 });
    saveAs.mockReset().mockResolvedValue({ saved: true, path: '/home/suzy/Claims.prpt', fileVersion: '2', lastModified: 2 });
    window.history.replaceState(null, '', '/?type=designer&new');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!document.querySelector('[role=dialog][aria-label="New report"]') && !!dataOption('Claims'));
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    on = true;
    assistantOn = true;
  });

  it('a Quick report: the server makes the .prpt from its settings, and it opens', async () => {
    expect(button('Quick report').getAttribute('aria-checked')).toBe('true');
    expect(button('Create report').disabled).toBe(true); // Quick needs data
    await choose('Claims');
    // and its first fields: the server makes no Quick report without columns
    await until(() => !!document.querySelector('[role=group][aria-label=Fields] input'));
    expect(button('Create report').disabled).toBe(true);
    const paid = [...document.querySelectorAll<HTMLLabelElement>('[role=group][aria-label=Fields] label')].find((l) => l.textContent === 'Paid')!.querySelector('input')!;
    await act(async () => paid.click());
    await settle();
    await click('Create report');
    // it opens at once, unsaved: no folder was asked for
    await until(() => opened(DRAFT));
    expect(quickCreate).toHaveBeenCalledTimes(1);
    const [path, settings] = quickCreate.mock.calls[0];
    expect([path, settings.domain, settings.model, settings.title]).toEqual([null, 'claims.xmi', 'BV_CLAIMS', 'Claims']);
    // CWBA-1040: no format stored: the column shows as its model field's mask says, here and in every tool
    expect(settings.columns.map((c) => [c.column, c.summary, c.format?.category])).toEqual([['PAID', 'SUM', undefined]]);
    expect(blankCreate).not.toHaveBeenCalled();
    expect(button('New report (not saved)')).toBeTruthy();
    // its first Save asks for a name and a folder; the tab then opens the saved file
    await until(() => !!button('Save') && !button('Save').disabled);
    await click('Save');
    await click('Save here');
    await until(() => saveAs.mock.calls.length === 1);
    expect(saveAs.mock.calls[0].slice(1)).toEqual(['/home/suzy/Claims.prpt', false]); // never replaces without asking (CWBA-856)
    expect(save).not.toHaveBeenCalled();
    await until(() => opened('/home/suzy/Claims.prpt'));
    await until(() => !!button('Claims'));
    expect(button('New report (not saved)')).toBeUndefined();
  });

  it('CWBA-963: picking the data brings the field step into view, and Create says what it still needs', async () => {
    // the field step sits under a long data list; nothing showed it, so Create looked broken
    const shown: string[] = [];
    const spy = vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(function (this: Element) { shown.push(this.getAttribute('aria-label') ?? this.textContent ?? ''); });
    const hint = () => document.querySelector('[role=dialog] [data-testid=create-hint]')?.textContent ?? '';
    expect(hint()).toBe('Choose the data first.');
    await choose('Claims');
    await until(() => !!document.querySelector('[role=group][aria-label=Fields] input'));
    expect(shown).toContain('Fields');
    expect(hint()).toBe('Choose at least one field.');
    const paid = [...document.querySelectorAll<HTMLLabelElement>('[role=group][aria-label=Fields] label')].find((l) => l.textContent === 'Paid')!.querySelector('input')!;
    await act(async () => paid.click());
    await settle();
    expect(hint()).toBe('');
    expect(button('Create report').disabled).toBe(false);
    spy.mockRestore();
  });
  it('a blank canvas on a model starts with the model\'s data source and no empty query, still to be saved', async () => {
    await click('Blank canvas');
    await choose('Claims');
    await click('Create report');
    await until(() => !!button('Save') && !button('Save').disabled);
    expect(blankCreate).toHaveBeenCalledWith('Claims');
    await click('Save');
    await click('Save here');
    await until(() => saveAs.mock.calls.length === 1);
    const sent = saveAs.mock.calls[0][0].report;
    const ds = sent.dataSources!;
    // the server saves no Metadata query without columns: the source has none yet, and the model waits on the report;
    // the new report's empty Table "default" is gone, so the first Metadata query becomes the report's query (CWBA-596)
    expect([ds.length, ds[0].class, ds[0].mql?.domain, ds[0].queries, sent.query ?? null]).toEqual([1, PMD_CLASS, 'claims.xmi', [], null]);
    expect(Object.keys(ds[0].mql!.builder)).toEqual([]);
    expect(sent.attributes[START_NS]?.[START_MODEL]).toBe('claims.xmi/BV_CLAIMS');
    expect(startModel(sent, 'claims.xmi')).toBe('BV_CLAIMS');
    expect(startModel(sent, 'other.xmi')).toBeNull();
  });

  it('a file of that name is replaced only after asking (CWBA-856)', async () => {
    const there = new ApiError(409, 'A file with that name is already there');
    saveAs.mockReset()
      .mockRejectedValueOnce(there)
      .mockRejectedValueOnce(there)
      .mockResolvedValue({ saved: true, path: '/home/suzy/Claims.prpt', fileVersion: '2', lastModified: 2 });
    await click('Blank canvas');
    await choose('Claims');
    await click('Create report');
    await until(() => !!button('Save') && !button('Save').disabled);
    await click('Save');
    await click('Save here');
    // the server refused without replace; the designer asks, and nothing was written
    await until(() => !!document.querySelector('[role=dialog][aria-label="Replace the report?"]'));
    expect(document.querySelector('[role=dialog][aria-label="Replace the report?"]')!.textContent).toContain('A report named Claims.prpt is already there');
    expect(saveAs.mock.calls.map((c) => c[2])).toEqual([false]);
    // another name: back to the save dialog
    await click('Choose another name');
    expect(document.querySelector('[role=dialog][aria-label="Replace the report?"]')).toBeNull();
    await click('Save here');
    await until(() => !!document.querySelector('[role=dialog][aria-label="Replace the report?"]'));
    // replace: sent again, now with replace, and the tab opens the saved file
    await click('Replace it');
    await until(() => saveAs.mock.calls.length === 3);
    expect(saveAs.mock.calls.map((c) => c[2])).toEqual([false, false, true]);
    await until(() => opened('/home/suzy/Claims.prpt'));
    expect(button('New report (not saved)')).toBeUndefined();
  });

  it('from a template (RD-12.1): the report is made from the chosen template and opens', async () => {
    vi.spyOn(designerApi, 'templates').mockResolvedValue({ folder: '/public/Templates', folderExists: true, templates: [
      { id: 'shipped:cobalt', name: 'Cobalt', shipped: true }, { id: 'shipped:jade', name: 'Jade', shipped: true },
      { id: '/public/Templates/Invoice.prpt', name: 'Invoice', shipped: false },
    ] });
    await click('From a template');
    await until(() => !!button('Jade'));
    expect(button('Create report').disabled).toBe(true); // a template first
    expect(button('Invoice').textContent).toContain('/public/Templates');
    await click('Jade');
    await click('Create report');
    await until(() => blankCreate.mock.calls.length === 1);
    expect(blankCreate).toHaveBeenCalledWith('Jade', 'shipped:jade');
    await until(() => opened(DRAFT));
    expect(quickCreate).not.toHaveBeenCalled();
  });

  describe('Describe it: the report assistant (CWBA-1007)', () => {
    const ask = vi.spyOn(assistantApi, 'draft');
    const describeIt = async (v: string) => {
      const box = document.querySelector<HTMLTextAreaElement>('[role=dialog] textarea')!;
      await act(async () => {
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!.call(box, v);
        box.dispatchEvent(new Event('input', { bubbles: true }));
      });
    };
    beforeEach(() => {
      ask.mockReset().mockResolvedValue({ data: { domain: 'claims.xmi', model: 'BV_CLAIMS' }, answer: {
        action: 'draft', title: 'Paid by region', groups: [{ category: 'cat', id: 'REGION', sort: 'ASC', totals: true }],
        columns: [{ category: 'cat', id: 'PAID', aggregation: 'SUM' }], filters: [], grandTotal: true, detailRows: false, page: null,
        chart: { type: 'pie', category: { category: 'cat', id: 'REGION' }, measures: [{ category: 'cat', id: 'PAID' }] }, notes: 'There is no claim date.',
      } });
    });

    it('shows the draft to read; nothing is created until Create, then it is made as Quick makes it', async () => {
      await click('Describe it');
      expect(button('Create report').disabled).toBe(true);
      expect(document.querySelector('[data-testid=create-hint]')!.textContent).toBe('Nothing is created until you choose Create.');
      await describeIt('paid by region, as a pie, totals only');
      await click('Draft');
      await until(() => document.body.textContent!.includes('The draft'));
      // the data was left to the assistant: none goes along
      expect(ask.mock.calls[0].slice(0, 2)).toEqual(['paid by region, as a pie, totals only', null]);
      const summary = document.querySelector('section[aria-label="The draft"]')!.textContent!;
      for (const s of ['Claims', 'Paid by region', 'Region, with subtotals', 'Paid (sum)', 'Totals only, without detail rows', 'A grand total', 'Pie chart: Paid by Region', 'There is no claim date.']) expect(summary).toContain(s);
      expect(quickCreate).not.toHaveBeenCalled();
      await click('Create report');
      await until(() => quickCreate.mock.calls.length === 1);
      const [path, spec] = quickCreate.mock.calls[0];
      expect(path).toBeNull();
      expect([spec.title, spec.groups[0].column, spec.columns[0].column, spec.options.hideDetails, spec.charts?.[0].type]).toEqual(['Paid by region', 'REGION', 'PAID', true, 'pie']);
    });

    it('Change the draft sends the draft along; Discard drops it; a question is shown', async () => {
      await click('Describe it');
      await choose('Claims');
      await describeIt('paid by region');
      await click('Draft');
      await until(() => !!button('Change the draft'));
      expect(ask.mock.calls[0][1]).toMatchObject({ domain: 'claims.xmi', model: 'BV_CLAIMS' });
      ask.mockResolvedValueOnce({ answer: { action: 'ask', question: 'Paid this year, or all years?' } });
      await click('Change the draft');
      await until(() => document.body.textContent!.includes('Paid this year, or all years?'));
      expect(ask.mock.calls[1][2]).toMatchObject({ title: 'Paid by region', columns: [{ field: 'cat|PAID', aggregation: 'SUM' }] });
      await click('Discard');
      expect([document.body.textContent!.includes('The draft'), document.body.textContent!.includes('Paid this year'), button('Create report').disabled]).toEqual([false, false, true]);
    });

    it('a refusal is shown, and nothing is created', async () => {
      ask.mockRejectedValueOnce(new ApiError(422, 'The assistant’s draft used fields that aren’t in Claims.'));
      await click('Describe it');
      await describeIt('salaries');
      await click('Draft');
      await until(() => document.body.textContent!.includes('fields that aren’t in Claims'));
      expect(button('Create report').disabled).toBe(true);
    });

    it('not offered when the assistant is off', async () => {
      assistantOn = false;
      await act(async () => root.unmount());
      window.history.replaceState(null, '', '/?type=designer&new');
      root = createRoot(host);
      await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
      await until(() => !!dataOption('Claims'));
      await settle();
      expect(button('Describe it')).toBeUndefined();
    });
  });

  it('a blank canvas can start without data; with the setting off there is no Quick report', async () => {
    await act(async () => root.unmount());
    on = false;
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    // ?new with the setting off: the welcome page, as before; its New report opens the chooser without Quick
    await until(() => !!button('New report'));
    expect(document.querySelector('[role=dialog][aria-label="New report"]')).toBeNull();
    await click('New report');
    await until(() => !!button('Quick report') && button('Quick report').disabled);
    expect(button('Blank canvas').getAttribute('aria-checked')).toBe('true');
    await click('Create report');
    await until(() => blankCreate.mock.calls.length === 1);
    expect(blankCreate).toHaveBeenCalledWith('New report');
    expect(quickCreate).not.toHaveBeenCalled();
  });
});

describe('a link to a new report on a model (CWBA-386)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const option = (name: string) => [...document.querySelectorAll<HTMLElement>('section[aria-label=Data] [role=option]')].find((e) => e.textContent?.startsWith(name));
  const open = async (search: string) => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(quickApi, 'enabled').mockResolvedValue({ enabled: true });
    vi.spyOn(metaApi, 'models').mockResolvedValue([{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }] as never);
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', categories: [{ id: 'cat', name: 'Claims', columns: [
      { id: 'PAID', name: 'Paid', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM' },
    ] }] } as never);
    vi.spyOn(sourcesApi, 'list').mockResolvedValue({ approved: { sql: [], olap: [] }, author: false, admin: false });
    window.history.replaceState(null, '', `/${search}`);
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!document.querySelector('[role=dialog][aria-label="New report"]') && !!option('Claims'));
  };
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
  });

  it('starts a Quick report on the model the address asks for', async () => {
    await open('?type=designer&new=&domain=claims.xmi&model=BV_CLAIMS');
    await until(() => option('Claims')?.getAttribute('aria-selected') === 'true' && !!document.querySelector('[role=group][aria-label=Fields] input'));
    expect(document.querySelector('[role=alert]')).toBeNull();
  });

  it('says so when the user may not read that model, and chooses nothing', async () => {
    await open('?type=designer&new=&domain=hr.xmi&model=BV_SALARIES');
    await until(() => !!document.querySelector('[role=alert]'));
    expect(document.querySelector('[role=alert]')?.textContent).toContain('BV_SALARIES');
    expect(option('Claims')?.getAttribute('aria-selected')).toBe('false');
  });
});
