/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { XmlEditor } from './XmlEditor';
import { XML_CLASS } from './dataSources';
import type { Op } from './ops';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) => <div role="dialog" aria-label={title}>{children}{footer}</div>,
  toast: vi.fn(),
}));

const xml: DataSource = { id: 'd0', class: XML_CLASS, label: 'XML', queries: ['default'], editable: true, readOnly: null, xml: { file: 'customer.xml', queries: { default: { xpath: '/*/*', legacy: true } } } };
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], query: 'default', dataSources: [structuredClone(xml)] } as DesignerElement });

const setValue = (el: HTMLInputElement | HTMLTextAreaElement, v: string) => {
  const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  Object.getOwnPropertyDescriptor(proto, 'value')!.set!.call(el, v);
  el.dispatchEvent(new Event('input', { bubbles: true }));
};

describe('the XML data source editor (RD-13.2)', () => {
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
      root.render(<XmlEditor doc={doc()} sourceId={sourceId} edit={edit} onClose={() => {}} />);
    });
    return { edit, at };
  }

  it('edits the file and the XPath, and sends them as one change', async () => {
    const { edit, at } = await show('d0');
    await act(async () => setValue(at.querySelector('#xml-file')!, '/public/data/customer.xml'));
    await act(async () => setValue(at.querySelector('#xml-xpath')!, '/result-set/row'));
    await act(async () => (at.querySelector('input[type=checkbox]') as HTMLInputElement).click());
    await act(async () => [...at.querySelectorAll('button')].find((b) => b.textContent === 'Apply')!.click());
    expect(edit).toHaveBeenCalledTimes(1);
    const op = edit.mock.calls[0][0] as { dataSources: DataSource[] };
    expect(op.dataSources[0].xml).toEqual({ file: '/public/data/customer.xml', queries: { default: { xpath: '/result-set/row', legacy: false } } });
  });

  it('refuses a web address before sending anything', async () => {
    const { edit, at } = await show('d0');
    await act(async () => setValue(at.querySelector('#xml-file')!, 'http://example.com/c.xml'));
    expect(at.textContent).toContain('not a web address');
    await act(async () => [...at.querySelectorAll('button')].find((b) => b.textContent === 'Apply')!.click());
    expect(edit).not.toHaveBeenCalled();
  });
});
