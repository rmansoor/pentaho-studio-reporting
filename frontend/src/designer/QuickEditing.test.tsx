import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { metaApi } from '@studio/common/lib/api';
import { newReport } from '@studio/common/report/reportModel';
import type { ReportSpec } from '@studio/common/lib/types';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { quickApi } from './quickApi';
import type { QuickAnswer, QuickState } from './quickChanges';
import { quickPart } from './quickState';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const MODE = { mode: 'quick' as const, hasSettings: true, reasons: [] };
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
    vi.spyOn(designerApi, 'document').mockImplementation(async () => ({ ...doc('old', false), fileVersion: save.mock.calls.length ? '2' : '1', quick: MODE }));
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    vi.spyOn(metaApi, 'model').mockResolvedValue({ domain: 'd', model: 'm', name: 'Model', description: '', categories: [] } as never);
    vi.spyOn(quickApi, 'settings').mockResolvedValue({ settings: settings('old'), fileVersion: '1', lastModified: 1 });
    apply.mockReset().mockImplementation(async (s: QuickState, change: ReportSpec) => {
      if (refuse) throw new Error(refuse);
      return { document: doc(change.title, true), settings: change, quick: MODE, kept: [], both: [], lost, ...(s.document.quickState ? {} : { before: { document: doc(s.settings.title, true), settings: s.settings } }) };
    });
    save.mockReset().mockResolvedValue({ saved: true, fileVersion: '2', lastModified: 2 });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!title());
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
