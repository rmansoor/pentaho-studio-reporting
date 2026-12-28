/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { metaApi } from '@studio/common/lib/api';
import { newReport } from '@studio/common/report/reportModel';
import type { ReportSpec } from '@studio/common/lib/types';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { quickApi } from './quickApi';
import type { QuickAnswer, QuickState } from './quickChanges';
import type { Op } from './ops';
import { quickPart } from './quickState';
import { toast } from '@studio/common/components/ui';
import { assistantApi } from './assistantApi';
import type { ReportDraft } from './assistantDraft';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
/** The editor's own `edit`, as the panels get it. */
let current: ((op: Op) => unknown) | undefined;
vi.mock('./ArrangeMenu', () => ({ ArrangeMenu: ({ edit }: { edit: (op: Op) => unknown }) => { current = edit; return null; } }));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const MODE = { mode: 'quick' as const, hasSettings: true, reasons: [] };
/** How the report opens: as Quick made it, or with its layout edited by hand. */
let opens: DesignerDocument['quick'] = MODE;
/** The report as the server makes it for a title; with places in the file as ids, or with those that stay. */
const doc = (title: string, stay: boolean): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], ...(stay ? { made: 'm' } : {}),
  report: el('r', 'master-report', { name: 'a', children: [el(stay ? 'q:header' : 'r.0', 'report-header', { children: [el(stay ? 'q:title' : 'r.0.0', 'label', { name: title })] })] }) });
const settings = (title: string): ReportSpec => ({ ...newReport('d', 'm', 'Model'), title });

describe('a .prpt changed in Quick (CWBA-383)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  let lost: QuickAnswer['lost'];
  let refuse: string | null;
  const apply = vi.spyOn(quickApi, 'apply');
  const save = vi.spyOn(designerApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const button = (name: string) => [...document.querySelectorAll('button')].find((e) => e.textContent?.trim() === name || e.getAttribute('aria-label') === name)!;
  const click = async (name: string) => { await act(async () => button(name).click()); await settle(); };
  const title = () => document.querySelector<HTMLInputElement>('[aria-label="Report title"]')!;
  const type = async (v: string) => { await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(title(), v);
    title().dispatchEvent(new Event('input', { bubbles: true }));
  }); };
  const text = () => document.body.textContent!;
  const updated = (n: number) => until(() => apply.mock.results.length === n && !text().includes('Updating the report'));

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    lost = [];
    refuse = null;
    vi.spyOn(designerApi, 'document').mockImplementation(async () => ({ ...doc('old', false), fileVersion: save.mock.calls.length ? '2' : '1', quick: save.mock.calls.length && save.mock.calls[save.mock.calls.length - 1][0].report.query ? { mode: 'designer', hasSettings: false, reasons: [] } : opens }));
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'd', model: 'm', name: 'Model', description: '', categories: [] } as never);
    vi.spyOn(quickApi, 'settings').mockResolvedValue({ settings: settings('old'), fileVersion: '1', lastModified: 1 });
    vi.spyOn(assistantApi, 'status').mockResolvedValue({ available: true, enabled: true, providerReady: true, canUse: true, admin: false });
    apply.mockReset().mockImplementation(async (s: QuickState, change: ReportSpec) => {
      if (refuse) throw new Error(refuse);
      return { document: doc(change.title, true), settings: change, quick: MODE, kept: [], both: [], lost, ...(s.document.quickState ? {} : { before: { document: doc(s.settings.title, true), settings: s.settings } }) };
    });
    save.mockReset().mockResolvedValue({ saved: true, fileVersion: '2', lastModified: 2 });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    // a layout edited by hand opens in Designer
    await until(() => (opens?.mode === 'designer' ? !!button('Quick') : !!title()));
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('sends the report with its settings, and one undo brings it back', async () => {
    await type('new');
    expect(title().value).toBe('new'); // at once, before the server has answered
    await updated(1);
    const [first, change] = apply.mock.calls[0];
    expect([first.document.report.children![0].id, first.settings.title, change.title]).toEqual(['r.0', 'old', 'new']);
    await click('Undo');
    expect(title().value).toBe('old');
    await click('Redo');
    expect(title().value).toBe('new');
    await type('newer');
    await updated(2);
    const [second] = apply.mock.calls[1];
    expect([second.document.report.children![0].id, second.document.made, second.settings.title]).toEqual(['q:header', 'm', 'new']);
  });

  it('a save takes a change that is still waiting, and undo works past it with the new file version', async () => {
    await type('new');
    await click('Save');
    await until(() => save.mock.calls.length === 1 && button('Save').hasAttribute('disabled'));
    const sent = save.mock.calls[0][0];
    expect([sent.report.children![0].children![0].name, sent.quickState!.settings.title]).toEqual(['new', 'new']);
    await click('Undo');
    expect([title().value, button('Save').hasAttribute('disabled')]).toEqual(['old', false]);
    await click('Save');
    await until(() => save.mock.calls.length === 2);
    const again = save.mock.calls[1][0];
    expect([again.fileVersion, again.report.children![0].id, again.report.children![0].children![0].name, again.quickState!.settings.title]).toEqual(['2', 'q:header', 'old', 'old']);
  });

  it('a refused change goes back, and nothing is saved in its place', async () => {
    refuse = 'It has no place';
    await type('new');
    await click('Save');
    await until(() => title().value === 'old');
    expect(save).not.toHaveBeenCalled();
    expect(button('Undo').hasAttribute('disabled')).toBe(true);
  });

  it('asks before hand edits are lost, and keeps the report when the answer is no', async () => {
    lost = [{ code: 'style', kind: 'column', name: 'Paid', text: 'x' }];
    await type('new');
    await until(() => text().includes('Look: the column “Paid”'));
    await click('Don’t change');
    expect(title().value).toBe('old');
    await type('new');
    await until(() => text().includes('Look: the column “Paid”'));
    await click('Change anyway');
    await updated(2);
    expect([title().value, button('Undo').hasAttribute('disabled')]).toEqual(['new', false]);
  });

  describe('a change of the data in Designer', () => {
    const dialog = () => document.querySelector('[role=dialog][aria-label="Quick can’t be used after this change"]');
    const change = async () => { await act(async () => { current!({ kind: 'data', id: 'r', dataSources: [], query: 'other' }); }); await settle(); };
    const query = () => save.mock.calls[save.mock.calls.length - 1][0].report.query;
    beforeEach(async () => { await click('Designer'); });

    it('keeps the settings first, so that undo past a save brings Quick back', async () => {
      await change();
      expect(apply).not.toHaveBeenCalled(); // asked first
      await click('Change anyway');
      await until(() => !button('Quick'));
      expect(apply).toHaveBeenCalledTimes(1);
      const [state, unchanged] = apply.mock.calls[0];
      expect([state.document.report.children![0].id, state.settings.title, unchanged.title]).toEqual(['r.0', 'old', 'old']);
      await click('Save');
      await until(() => save.mock.calls.length === 1 && button('Save').hasAttribute('disabled'));
      expect([query(), save.mock.calls[0][0].quickState!.settings.title, save.mock.calls[0][0].report.children![0].id]).toEqual(['other', 'old', 'q:header']);
      await click('Undo');
      expect(button('Quick')).toBeTruthy();
      expect(button('Undo').hasAttribute('disabled')).toBe(true); // keeping the settings was no step
      await click('Save');
      await until(() => save.mock.calls.length === 2);
      expect([query(), save.mock.calls[1][0].quickState!.settings.title, save.mock.calls[1][0].fileVersion]).toEqual([undefined, 'old', '2']);
      await change(); // not asked again
      expect([!!dialog(), apply.mock.calls.length, !!button('Quick')]).toEqual([false, 1, false]);
    });

    it('is made even when the settings can’t be kept, with a note, and that isn’t tried again', async () => {
      refuse = 'no answer';
      await change();
      await click('Change anyway');
      await until(() => !button('Quick'));
      expect(toast).toHaveBeenCalledWith('Undo won’t bring back Quick for this report.');
      await click('Undo');
      expect(button('Quick')).toBeTruthy(); // nothing is saved yet
      await change();
      expect(apply).toHaveBeenCalledTimes(1);
      await click('Save');
      await until(() => save.mock.calls.length === 1);
      expect([query(), save.mock.calls[0][0].quickState, save.mock.calls[0][0].report.children![0].id]).toEqual(['other', undefined, 'r.0']);
    });

    it('isn’t made when the author says no', async () => {
      await change();
      await click('Don’t change');
      expect([apply.mock.calls.length, button('Undo').hasAttribute('disabled'), !!button('Quick')]).toEqual([0, true, true]);
      await change();
      expect(dialog()).toBeTruthy(); // so it asks again
    });
  });

  describe('the layout edited by hand (3a, 3b, 3c)', () => {
    const banner = () => document.body.textContent!.includes('The layout is now edited by hand.');
    const limited = () => document.body.textContent!.includes('This layout was edited by hand. Here you can change');

    it('the first hand edit says what it means, and undo makes it Quick’s layout again', async () => {
      await click('Designer');
      await act(async () => { current!({ kind: 'delete', id: 'r.0.0' }); });
      await settle();
      expect(banner()).toBe(true);
      expect(document.body.textContent).toContain('You deleted “old”.');
      await click('Undo deleting it');
      expect(banner()).toBe(false);
      await click('Quick');
      expect(limited()).toBe(false);
    });

    it('Quick then offers only what fits, until the edit is undone; “Keep it” only hides the banner', async () => {
      await click('Designer');
      await act(async () => { current!({ kind: 'delete', id: 'r.0.0' }); });
      await settle();
      await click('Keep it');
      expect(banner()).toBe(false);
      await click('Quick');
      expect(limited()).toBe(true);
      await click('Open Designer');
      await click('Undo');
      await click('Quick');
      expect(limited()).toBe(false);
    });

    describe('opened after hand edits', () => {
      beforeAll(() => { opens = { mode: 'designer', hasSettings: true, reasons: [{ code: 'moved', kind: 'column', name: 'Paid %', text: 'x' }] }; });
      afterAll(() => { opens = MODE; });
      const rebuild = vi.spyOn(quickApi, 'rebuild');
      beforeEach(() => {
        rebuild.mockReset().mockImplementation(async (s: QuickState) => ({
          document: doc('old', true), settings: s.settings, rebuilt: true, quick: MODE, kept: [], both: [],
          lost: [{ code: 'moved', kind: 'column', name: 'Paid %', text: 'x' }], before: { document: doc('old', true), settings: s.settings },
        }));
      });

      it('Rebuild lists what is lost first, and is one undo step', async () => {
        await click('Quick');
        await until(() => limited());
        await click('Rebuild the layout…');
        await until(() => document.body.textContent!.includes('Moved or resized: the column “Paid %”'));
        expect(document.body.textContent).toContain('Undo brings your layout back until you close the report.');
        await click('Rebuild');
        await until(() => !limited());
        expect(rebuild).toHaveBeenCalledTimes(1);
        expect(apply).not.toHaveBeenCalled();
        await click('Undo');
        expect(limited()).toBe(true);
      });

      it('Cancel keeps the layout as it is', async () => {
        await click('Quick');
        await until(() => limited());
        await click('Rebuild the layout…');
        await until(() => document.body.textContent!.includes('Moved or resized'));
        await click('Cancel');
        expect([limited(), button('Undo').hasAttribute('disabled')]).toEqual([true, true]);
      });
    });
  });

  it('the assistant’s draft is applied as one change: one undo step (CWBA-1007)', async () => {
    const draft: ReportDraft = { action: 'draft', title: 'Sales by region', columns: [], groups: [], filters: [], grandTotal: false, detailRows: false,
      page: { size: 'A4', orientation: 'landscape' }, chart: null, notes: null };
    const ask = vi.spyOn(assistantApi, 'draft').mockResolvedValue({ answer: draft });
    await click('Assistant');
    const box = document.querySelector<HTMLTextAreaElement>('[role=dialog][aria-label="Report assistant"] textarea')!;
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!.call(box, 'landscape, totals only, call it Sales by region');
      box.dispatchEvent(new Event('input', { bubbles: true }));
    });
    expect(button('Apply').disabled).toBe(true); // nothing to apply before a draft
    await click('Draft');
    await until(() => text().includes('Totals only, without detail rows'));
    // the open report goes along, so the assistant changes it; never any rows
    expect(ask.mock.calls[0][1]).toEqual({ domain: 'd', model: 'm' });
    expect(ask.mock.calls[0][2]).toMatchObject({ title: 'old', detailRows: true });
    expect(apply).not.toHaveBeenCalled(); // nothing changes before Apply
    await click('Apply');
    await updated(1);
    const change = apply.mock.calls[0][1];
    expect([change.title, change.options.page?.orientation, change.options.hideDetails, change.options.showGrandTotal]).toEqual(['Sales by region', 'landscape', true, false]);
    expect(title().value).toBe('Sales by region');
    await click('Undo');
    expect([title().value, button('Undo').hasAttribute('disabled')]).toEqual(['old', true]);
  });

  it('no assistant when it is off', async () => {
    expect(button('Assistant')).toBeDefined();
    await act(async () => root.unmount());
    vi.spyOn(assistantApi, 'status').mockResolvedValue({ available: false, enabled: false, providerReady: true, canUse: true, admin: false });
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!title());
    await settle();
    expect(button('Assistant')).toBeUndefined();
  });

  it('switching to Designer takes the last change along', async () => {
    await type('new');
    await click('Designer');
    await until(() => button('Designer').getAttribute('aria-pressed') === 'true');
    expect(apply).toHaveBeenCalledTimes(1);
    expect(document.querySelector('aside[aria-label=Structure]')!.textContent).toContain('new');
  });
});

it('settings go with what a run needs, made anew', () => {
  expect(quickPart(undefined)).toEqual({});
  const p = quickPart({ settings: { ...settings('t'), exec: 'old' } as unknown as ReportSpec, rebuilt: true });
  expect(p.rebuilt).toBe(true);
  expect(p.settings!.exec).toHaveProperty('query');
});
