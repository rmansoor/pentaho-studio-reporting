/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { md } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from './designerApi';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null,
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string): DesignerDocument => ({ version: 1, path, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: path, children: [el('r.0', 'report-header', { children: [] })] }) });

describe('several open reports (CWBA-428)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  /** Elements of the report in front: the others are on the page too, hidden. */
  const shown = <T extends HTMLElement>(css: string) => [...document.querySelectorAll<T>(css)].filter((e) => {
    for (let n: HTMLElement | null = e; n; n = n.parentElement) if (n.style.display === 'none') return false;
    return true;
  });
  const click = async (e: HTMLElement) => { await act(async () => e.click()); await settle(); };
  const tab = (name: string) => shown('[role=tab]').find((e) => e.textContent === name)!;
  const button = (name: string) => shown('button').find((e) => e.textContent?.trim() === name || e.getAttribute('aria-label') === name)!;
  const nameBox = () => shown<HTMLInputElement>('aside[aria-label=Details] input')[0];
  const rename = async (v: string) => {
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(nameBox(), v);
      nameBox().dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => { nameBox().dispatchEvent(new FocusEvent('focusout', { bubbles: true })); });
    await settle();
  };
  const key = async (k: string) => { await act(async () => { document.body.dispatchEvent(new KeyboardEvent('keydown', { key: k, ctrlKey: true, bubbles: true })); }); await settle(); };
  const leaves = () => { const e = new Event('beforeunload', { cancelable: true }); window.dispatchEvent(e); return !e.defaultPrevented; };

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {}; // jsdom has none
    vi.spyOn(designerApi, 'document').mockImplementation(async (p) => doc(p));
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt&path=%2Fb.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await settle();
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.restoreAllMocks();
  });

  it('keep their changes and undo history behind another tab', async () => {
    await rename('changed A');
    expect(document.body.textContent).toContain('Unsaved changes');
    await click(tab('b'));
    expect(nameBox().value).toBe('/b.prpt');
    await click(tab('a'));
    expect(nameBox().value).toBe('changed A');
    expect(shown('span').some((e) => e.textContent === 'Unsaved changes')).toBe(true);
    await click(button('Undo'));
    expect(nameBox().value).toBe('/a.prpt');
  });

  it('keys work on the report in front only', async () => {
    await rename('changed A');
    await click(tab('b'));
    await rename('changed B');
    await key('z');
    expect(nameBox().value).toBe('/b.prpt');
    await click(tab('a'));
    expect(nameBox().value).toBe('changed A');
  });

  it('ask before a tab with changes is closed, and before leaving the page', async () => {
    expect(leaves()).toBe(true);
    await rename('changed A');
    await click(tab('b'));
    expect(leaves()).toBe(false);
    await click(button('Close a'));
    expect(shown('[role=dialog]')).toHaveLength(1);
    await click(button('Keep it open'));
    expect(tab('a')).toBeTruthy();
    await click(button('Close a'));
    await click(button('Close without saving'));
    expect(tab('a')).toBeUndefined();
    expect(leaves()).toBe(true);
    await click(button('Close b')); // nothing changed: no question
    expect(tab('b')).toBeUndefined();
  });

  it('a save that ends behind another tab leaves nothing unsaved', async () => {
    let done!: () => void;
    vi.spyOn(designerApi, 'save').mockImplementation(() => new Promise((r) => { done = () => r({ saved: true, fileVersion: '1', lastModified: 2 } as never); }));
    await rename('changed A');
    await click(button('Save'));
    await click(tab('b'));
    await act(async () => done());
    await settle();
    expect(leaves()).toBe(true);
    await click(tab('a'));
    expect(nameBox().value).toBe('changed A');
    expect(shown('span').some((e) => e.textContent === 'Saved')).toBe(true);
  });
});

describe('Quick and Designer in one editor (CWBA-383)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const button = (name: string) => [...document.querySelectorAll('button')].find((e) => e.textContent?.trim() === name);
  const canvasHidden = () => !!document.querySelector('aside[aria-label=Structure]')!.parentElement!.classList.contains('hidden');
  const open = async (quick?: DesignerDocument['quick']) => {
    vi.spyOn(designerApi, 'document').mockImplementation(async (p) => ({ ...doc(p), quick }));
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await settle();
  };
  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.restoreAllMocks();
  });

  it('no switch while the setting is off, or for a report without Quick settings', async () => {
    await open();
    expect(button('Quick')).toBeUndefined();
    expect(canvasHidden()).toBe(false);
  });

  it('no switch and no banner for a report not made in Quick', async () => {
    await open({ mode: 'designer', hasSettings: false, reasons: [{ code: 'no-settings', text: 'x' }] });
    expect(button('Quick')).toBeUndefined();
    expect(document.body.textContent).not.toContain('edited by hand');
  });

  it('opens in Quick and switches to Designer and back', async () => {
    await open({ mode: 'quick', hasSettings: true, reasons: [] });
    expect(button('Quick')!.getAttribute('aria-pressed')).toBe('true');
    expect(canvasHidden()).toBe(true);
    await act(async () => button('Designer')!.click());
    expect(canvasHidden()).toBe(false);
    await act(async () => button('Quick')!.click());
    expect(canvasHidden()).toBe(true);
  });

  it('opens in Designer after hand edits, and says what was changed', async () => {
    await open({ mode: 'designer', hasSettings: true, reasons: [{ code: 'moved', kind: 'column', name: 'Paid %', text: 'x' }] });
    expect(button('Designer')!.getAttribute('aria-pressed')).toBe('true');
    expect(document.body.textContent).toContain('The layout was edited by hand.');
    expect(document.body.textContent).toContain('Moved or resized: the column “Paid %”');
  });
});
