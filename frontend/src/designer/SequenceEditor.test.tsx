/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { SequenceEditor } from './SequenceEditor';
import { CdaEditor } from './CdaEditor';
import { CDA_CLASS, SEQUENCE_CLASS } from './dataSources';
import type { Op } from './ops';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) => <div role="dialog" aria-label={title}>{children}{footer}</div>,
  toast: vi.fn(),
}));

const seq: DataSource = { id: 'd0', class: SEQUENCE_CLASS, label: 'Sequence', queries: ['Numbers'], editable: true, readOnly: null,
  sequence: { queries: { Numbers: { kind: 'number', start: '1', step: '1', limit: 10, ascending: true } } } };
const cda: DataSource = { id: 'd1', class: CDA_CLASS, label: 'CDA', queries: ['Regions'], editable: true, readOnly: null,
  cda: { path: '/public/sales/orders.cda', remote: false, queries: { Regions: { id: 'regions', parameters: [] } } } };
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], query: 'Numbers',
    dataSources: [structuredClone(seq), structuredClone(cda)] } as DesignerElement });

const setValue = (el: HTMLInputElement, v: string) => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(el, v);
  el.dispatchEvent(new Event('input', { bubbles: true }));
};
const button = (at: HTMLElement, text: string) => [...at.querySelectorAll('button')].find((b) => b.textContent?.includes(text))!;

describe('the sequence and CDA editors (RD-13.3)', () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
  });

  async function show(node: (edit: (op: Op) => boolean) => ReactNode) {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    const edit = vi.fn((_op: Op) => true);
    const at = document.createElement('div');
    document.body.appendChild(at);
    await act(async () => {
      root = createRoot(at);
      root.render(node(edit));
    });
    return { edit, at };
  }

  it('edits a number sequence and refuses one too long', async () => {
    const { edit, at } = await show((e) => <SequenceEditor doc={doc()} sourceId="d0" edit={e} onClose={() => {}} />);
    await act(async () => setValue(at.querySelector('#seq-limit')!, '20000'));
    await act(async () => button(at, 'Apply').click());
    expect(edit).not.toHaveBeenCalled();
    await act(async () => setValue(at.querySelector('#seq-limit')!, '25'));
    await act(async () => button(at, 'Apply').click());
    const op = edit.mock.calls[0][0] as { dataSources: DataSource[] };
    expect(op.dataSources[0].sequence?.queries.Numbers).toMatchObject({ kind: 'number', limit: 25 });
  });

  it('edits a CDA query and refuses a web address', async () => {
    const { edit, at } = await show((e) => <CdaEditor doc={doc()} sourceId="d1" edit={e} onClose={() => {}} />);
    await act(async () => setValue(at.querySelector('#cda-path')!, 'http://elsewhere/x.cda'));
    await act(async () => button(at, 'Apply').click());
    expect(edit).not.toHaveBeenCalled();
    await act(async () => setValue(at.querySelector('#cda-path')!, '/public/sales/orders.cda'));
    await act(async () => button(at, 'Add a parameter').click());
    await act(async () => setValue(at.querySelector('[aria-label="Parameter 1 name"]')!, 'region'));
    await act(async () => setValue(at.querySelector('[aria-label="Parameter 1 field"]')!, 'REGION'));
    await act(async () => button(at, 'Apply').click());
    const op = edit.mock.calls[0][0] as { dataSources: DataSource[] };
    expect(op.dataSources[1].cda?.queries.Regions).toEqual({ id: 'regions', parameters: [{ field: 'REGION', name: 'region' }] });
  });
});
