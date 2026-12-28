/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { PdiEditor } from './PdiEditor';
import { PDI_CLASS } from './dataSources';
import type { Op } from './ops';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) => <div role="dialog" aria-label={title}>{children}{footer}</div>,
  toast: vi.fn(),
}));

const pdi: DataSource = { id: 'd0', class: PDI_CLASS, label: 'PDI', queries: ['Cities'], editable: true, readOnly: null,
  pdi: { queries: { Cities: { kind: 'file', file: '/public/datasets/transformations/cities.ktr', step: 'out', arguments: [], parameters: [] } } } };
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], query: 'Cities', dataSources: [structuredClone(pdi)] } as DesignerElement });

const setValue = (el: HTMLInputElement, v: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v);
  el.dispatchEvent(new Event('input', { bubbles: true }));
};
const button = (at: HTMLElement, text: string) => [...at.querySelectorAll('button')].find((b) => b.textContent?.includes(text))!;

describe('the PDI data source editor (RD-13.1)', () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
  });

  async function show(sourceId: string) {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    const edit = vi.fn((_op: Op) => true);
    const at = document.createElement('div');
    document.body.appendChild(at);
    await act(async () => {
      root = createRoot(at);
      root.render(<PdiEditor doc={doc()} sourceId={sourceId} edit={edit} onClose={() => {}} />);
    });
    return { edit, at };
  }

  it('edits the step and the values given, and sends them as one change', async () => {
    const { edit, at } = await show('d0');
    await act(async () => setValue(at.querySelector('#pdi-step')!, 'gen'));
    await act(async () => button(at, 'Add an argument').click());
    await act(async () => setValue(at.querySelector('[aria-label="Argument 1"]')!, '[CITY]'));
    await act(async () => button(at, 'Add a parameter').click());
    await act(async () => setValue(at.querySelector('[aria-label="Parameter 1 name"]')!, 'REGION'));
    await act(async () => setValue(at.querySelector('[aria-label="Parameter 1 value"]')!, '[Region]'));
    await act(async () => button(at, 'Apply').click());
    expect(edit).toHaveBeenCalledTimes(1);
    const op = edit.mock.calls[0][0] as { dataSources: DataSource[] };
    expect(op.dataSources[0].pdi?.queries.Cities).toEqual({ kind: 'file', file: '/public/datasets/transformations/cities.ktr', step: 'gen', arguments: ['[CITY]'], parameters: [{ name: 'REGION', formula: '[Region]' }] });
  });

  it('refuses a file outside the repository before sending anything', async () => {
    const { edit, at } = await show('new');
    await act(async () => setValue(at.querySelector('#pdi-file')!, 'file:/etc/x.ktr'));
    expect(at.textContent).toContain('repository file');
    await act(async () => button(at, 'Apply').click());
    expect(edit).not.toHaveBeenCalled();
  });
});
