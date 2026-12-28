/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { DesignerDocument, DesignerMetadata } from './designerApi';
import type { Op } from './ops';
import type { StyleInfo } from './properties';
import type { StyleSheet } from './styles';
import { StylesDialog } from './StylesDialog';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Button: ({ children, ...p }: { children: ReactNode } & Record<string, unknown>) => <button {...p}>{children}</button>,
  toast: vi.fn(),
}));

const md = {
  locale: 'en', elements: [],
  styles: [
    { name: 'font-size', label: 'Font size', group: 'Text', type: 'java.lang.Integer' },
    { name: 'font-bold', label: 'Bold', group: 'Text', type: 'java.lang.Boolean' },
  ] as StyleInfo[],
} as unknown as DesignerMetadata;

const sheet: StyleSheet = { rules: [{ id: '0', selectors: '.header1', styles: { 'font-size': '20' } }], reference: null };
const doc = (s: StyleSheet = sheet): DesignerDocument => ({
  version: 1, report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} },
  parameters: [], bundle: [], opaqueValues: 0, path: '/p.prpt', fileVersion: '1', lastModified: 0, stylesheet: s,
  resources: [{ path: 'brand.prptstyle', mimeType: 'text/xml', size: 10, rules: [{ id: '0', selectors: 'label', styles: { 'font-bold': 'true' } }] }],
});

describe('styles dialog (RD-10.1)', () => {
  let root: ReturnType<typeof createRoot>;
  let el: HTMLElement;
  let ops: Op[];
  const show = (d: DesignerDocument, readOnly = false) => act(async () => {
    root.render(<StylesDialog open doc={d} md={md} readOnly={readOnly} edit={(op) => { ops.push(op); }} onClose={() => {}} />);
  });
  const field = <T extends HTMLElement = HTMLInputElement>(label: string) => document.querySelector<T>(`[aria-label="${label}"]`)!;
  const type = async (input: HTMLInputElement, value: string, submit = false) => act(async () => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
    set.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
    if (submit) input.form!.requestSubmit();
    else {
      input.focus();
      input.blur();
    }
  });
  const choose = async (select: HTMLSelectElement, value: string) => act(async () => {
    select.value = value;
    select.dispatchEvent(new Event('change', { bubbles: true }));
  });

  beforeEach(() => {
    ops = [];
    el = document.createElement('div');
    document.body.appendChild(el);
    root = createRoot(el);
  });
  afterEach(() => {
    act(() => root.unmount());
    el.remove();
  });

  it("edits a rule's selector and styles as stylesheet edits", async () => {
    await show(doc());
    expect(field('Rule 1 selector').value).toBe('.header1');
    expect(field('Font size').value).toBe('20');
    await type(field('Font size'), '28');
    expect(ops.at(-1)).toEqual({ kind: 'stylesheet', stylesheet: { rules: [{ id: '0', selectors: '.header1', styles: { 'font-size': '28' } }], reference: null } });
    await type(field('Rule 1 selector'), 'report-header .header1');
    expect(ops.at(-1)).toMatchObject({ kind: 'stylesheet', stylesheet: { rules: [{ id: '0', selectors: 'report-header .header1' }] } });
    await type(field('Rule 1 selector'), 'label[');
    expect(ops).toHaveLength(2);
    await choose(field<HTMLSelectElement>('Add a style to Rule 1'), 'font-bold');
    expect(ops.at(-1)).toMatchObject({ stylesheet: { rules: [{ styles: { 'font-size': '20', 'font-bold': 'true' } }] } });
  });

  it('adds a rule, and chooses the style file the report uses', async () => {
    await show(doc());
    await type(field('New rule selector'), 'number-field', true);
    expect(ops.at(-1)).toMatchObject({ kind: 'stylesheet', stylesheet: { rules: [{ id: '0' }, { selectors: 'number-field', styles: {} }] } });
    await choose(field<HTMLSelectElement>('Style file the report uses'), 'brand.prptstyle');
    expect(ops.at(-1)).toMatchObject({ kind: 'stylesheet', stylesheet: { reference: 'brand.prptstyle' } });
  });

  it("edits a style file's rules as a change to the report's files", async () => {
    await show(doc());
    await choose(field<HTMLSelectElement>('Rules of'), 'brand.prptstyle');
    expect(field('Rule 1 selector').value).toBe('label');
    await act(async () => field<HTMLButtonElement>('Remove Rule 1').click());
    expect(ops.at(-1)).toMatchObject({ kind: 'resources', resources: [{ path: 'brand.prptstyle', rules: [] }] });
  });

  it('shows a style file outside the report as kept, and nothing to change when read-only', async () => {
    await show(doc({ ...sheet, reference: '/public/x.prptstyle', referenceKept: true }), true);
    expect(el.textContent).toContain('/public/x.prptstyle, which is outside the report');
    expect(field('Rule 1 selector').disabled).toBe(true);
    expect(field('New rule selector')).toBeNull();
  });
});
