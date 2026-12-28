/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactElement, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { MenuItem } from '@studio/common/components/ui';
import { md as chartsMd } from './charts.fixture';
import { DesignerApp } from './DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement, type DesignerMetadata } from './designerApi';

/*
 * CWBA-808: Arrange > Morph into > Number field on a text field. The shared menu is drawn as plain buttons here (the
 * real one brings its own React under vitest); the rest is the designer as it runs: select on the canvas, choose, save.
 */
const flat = (items: MenuItem[], into: string[] = []): ReactElement[] => items.flatMap((it, i) => (it.separator ? [] : it.children
  ? flat(it.children, [...into, it.label ?? ''])
  : [<button key={`${into.join('>')}>${i}`} type="button" data-menu={[...into, it.label].join(' > ')} disabled={it.disabled} onClick={() => it.onSelect?.()}>{it.label}</button>]));
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: ({ items }: { items: MenuItem[] }) => <div>{flat(items)}</div>,
  Pop: () => null, PointMenu: () => null, toast: vi.fn(),
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const a = (name: string) => ({ namespace: CORE, name });
const md: DesignerMetadata = {
  ...chartsMd,
  elements: [
    { name: 'label', label: 'label', hidden: false, container: false, attributes: [a('name'), a('value')] },
    { name: 'text-field', label: 'text-field', hidden: false, container: false, attributes: [a('name'), a('field'), a('null-value')] },
    { name: 'number-field', label: 'number-field', hidden: false, container: false, attributes: [a('name'), a('field'), a('null-value'), a('format-string')] },
    { name: 'date-field', label: 'date-field', hidden: false, container: false, attributes: [a('name'), a('field'), a('null-value'), a('format-string')] },
  ],
};
const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'a', children: [el('r.0', 'report-header', { children: [
    el('r.0.0', 'text-field', { name: 'total', attributes: { [CORE]: { field: 'TOTAL' } }, styles: { 'font-size': '12' } }),
  ] })] }) });

describe('Morph into a number field (CWBA-808)', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const save = vi.spyOn(designerApi, 'save');
  const settle = () => act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  const until = async (ready: () => boolean) => { for (let i = 0; i < 150 && !ready(); i++) await settle(); expect(ready()).toBe(true); };
  const element = () => document.querySelector<HTMLButtonElement>('[data-element="r.0.0"]');
  const item = (path: string) => document.querySelector<HTMLButtonElement>(`[data-menu="${path}"]`);
  const button = (name: string) => [...document.querySelectorAll('button')].find((e) => e.textContent?.trim() === name || e.getAttribute('aria-label') === name);

  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView ??= () => {};
    vi.spyOn(designerApi, 'document').mockResolvedValue(doc());
    vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
    const layout = { bands: { 'r.0': { height: 40 } }, elements: { 'r.0.0': { x: 10, y: 5, width: 100, height: 20 } }, ms: 1 };
    vi.spyOn(layoutApi, 'stored').mockResolvedValue(layout as never);
    vi.spyOn(layoutApi, 'edited').mockResolvedValue(layout as never);
    vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
    save.mockReset().mockResolvedValue({ saved: true, fileVersion: '2', lastModified: 2 });
    window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
    await act(async () => root.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
    await until(() => !!element());
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); });

  it('the text field becomes a number field and keeps its field, name and style', async () => {
    await act(async () => element()!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })));
    await settle();
    expect(element()!.getAttribute('aria-pressed')).toBe('true');
    const choose = item('Morph into > Number field');
    expect(choose, 'Morph into offers a number field').toBeTruthy();
    expect(choose!.disabled).toBe(false);
    await act(async () => choose!.click());
    await settle();
    expect(element()!.title.startsWith('number-field'), element()!.title).toBe(true);
    await act(async () => button('Save')!.click());
    await until(() => save.mock.calls.length === 1);
    const sent = save.mock.calls[0][0].report.children![0].children![0];
    expect(sent).toMatchObject({ id: 'r.0.0', type: 'number-field', name: 'total', styles: { 'font-size': '12' }, attributes: { [CORE]: { field: 'TOTAL' } } });
  });
});
