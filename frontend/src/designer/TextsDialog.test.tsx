/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { DesignerDocument } from './designerApi';
import type { Op } from './ops';
import type { BundleFile } from './resources';
import { TextsDialog } from './TextsDialog';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Button: ({ children, ...p }: { children: ReactNode } & Record<string, unknown>) => <button {...p}>{children}</button>,
  toast: vi.fn(),
}));

const resources: BundleFile[] = [
  { path: 'InventoryList.properties', mimeType: 'text/plain', size: 10, texts: { EntityTitle: 'Corporate Buying Office', reportTitle: 'Detail Inventory Report' } },
  { path: 'InventoryList_fr.properties', mimeType: 'text/plain', size: 10, texts: { reportTitle: "Rapport d'Inventaire" } },
];
const doc = (files: BundleFile[]): DesignerDocument => ({
  version: 1, report: { id: 'r', type: 'master-report', name: 'Inventory', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} },
  parameters: [], bundle: [], opaqueValues: 0, path: '/p.prpt', fileVersion: '7', lastModified: 0, resources: files,
});

describe('texts dialog (RD-10.3)', () => {
  let root: ReturnType<typeof createRoot>;
  let el: HTMLElement;
  let ops: Op[];
  const show = (files: BundleFile[], readOnly = false) => act(async () => {
    root.render(<TextsDialog open doc={doc(files)} readOnly={readOnly} edit={(op) => { ops.push(op); }} onClose={() => {}} />);
  });
  const cell = (label: string) => document.querySelector<HTMLInputElement>(`input[aria-label="${label}"]`)!;
  const type = async (input: HTMLInputElement, value: string) => act(async () => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!;
    set.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.focus();
    input.blur();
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

  it('shows a row a key and a column a language, with the default text a language falls back to', async () => {
    await show(resources);
    expect(cell('reportTitle, French (fr)').value).toBe("Rapport d'Inventaire");
    expect(cell('EntityTitle, French (fr)').value).toBe('');
    expect(cell('EntityTitle, French (fr)').placeholder).toBe('Corporate Buying Office');
  });

  it('edits a text as one undo step with the files the save writes', async () => {
    await show(resources);
    await type(cell('EntityTitle, French (fr)'), "Bureau d'Achat");
    expect(ops).toHaveLength(1);
    const op = ops[0] as Extract<Op, { kind: 'resources' }>;
    expect(op.kind).toBe('resources');
    expect(op.resources.find((f) => f.path === 'InventoryList_fr.properties')!.texts).toEqual({ reportTitle: "Rapport d'Inventaire", EntityTitle: "Bureau d'Achat" });
  });

  it('adds a language', async () => {
    await show(resources);
    await act(async () => {
      const input = cell('New language');
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, 'de');
      input.dispatchEvent(new Event('input', { bubbles: true }));
    });
    await act(async () => cell('New language').form!.requestSubmit());
    const op = ops[0] as Extract<Op, { kind: 'resources' }>;
    expect(op.resources.map((f) => f.path)).toEqual(['InventoryList.properties', 'InventoryList_de.properties', 'InventoryList_fr.properties']);
  });

  it('only shows the texts of a read-only report', async () => {
    await show(resources, true);
    expect(cell('reportTitle, French (fr)').disabled).toBe(true);
    expect(cell('New key')).toBeNull();
  });
});
