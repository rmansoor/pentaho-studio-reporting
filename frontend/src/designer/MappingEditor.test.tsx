/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { fieldsApi, type DesignerDocument, type DesignerElement } from './designerApi';
import { MappingEditor } from './MappingEditor';
import type { Op } from './ops';
import { viewOf } from './subreports';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) => <div role="dialog" aria-label={title}>{children}{footer}</div>,
}));

const el = (id: string, type: string, extra: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...extra });
const sub = (mappings: Partial<DesignerElement> = {}) => el('r.0.0', 'sub-report', { query: 'products', ...mappings });
const doc = (s: DesignerElement): DesignerDocument => viewOf({ version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { query: 'lines', children: [el('r.0', 'report-header', { children: [s] })] }) } as unknown as DesignerDocument, 'r.0.0');

describe("the editor of a sub-report's parameters (RD-6.2)", () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    vi.restoreAllMocks();
  });

  async function show(s: DesignerElement) {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.spyOn(fieldsApi, 'get').mockImplementation(async (_p, _s, _q, report) => ({ fields: [{ name: report ? 'PRODUCTNAME' : 'PRODUCTLINE', type: 'java.lang.String', source: 'table' }], notes: [] }));
    const edit = vi.fn((_op: Op) => true);
    const onClose = vi.fn();
    const at = document.createElement('div');
    document.body.appendChild(at);
    await act(async () => {
      root = createRoot(at);
      root.render(<QueryClientProvider client={new QueryClient()}><MappingEditor doc={doc(s)} open edit={edit} onClose={onClose} /></QueryClientProvider>);
    });
    return { edit, onClose };
  }
  const labelled = (l: string) => document.body.querySelector<HTMLInputElement>(`[aria-label="${l}"]`)!;
  const press = (text: string) => act(async () => [...document.body.querySelectorAll('button')].find((b) => b.textContent!.trim() === text)!.click());
  const type = (l: string, value: string) => act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(labelled(l), value);
    labelled(l).dispatchEvent(new Event('input', { bubbles: true }));
  });

  it("imports a field of the parent under a name of the sub-report's", async () => {
    const { edit, onClose } = await show(sub({ inputMappings: [{ name: '*', alias: '*' }] }));
    await vi.waitFor(() => expect([...document.body.querySelectorAll('datalist option')].map((o) => (o as HTMLOptionElement).value)).toEqual(['PRODUCTLINE', 'PRODUCTNAME']));
    expect(fieldsApi.get).toHaveBeenCalledWith('/x.prpt', expect.anything(), 'lines', undefined);
    expect(fieldsApi.get).toHaveBeenCalledWith('/x.prpt', expect.anything(), 'products', 'r.0.0');
    await act(async () => document.body.querySelector<HTMLInputElement>('[aria-label="Imports"] input[type=checkbox]')!.click());
    await press('Import');
    await type("Parent's field 1", 'PRODUCTLINE');
    expect(labelled('Name in this sub-report 1').value).toBe('PRODUCTLINE'); // the same name, until another is typed
    await type('Name in this sub-report 1', 'LINE');
    await press('Export');
    await type("This sub-report's field 1", 'PRODUCTNAME');
    expect(labelled('Name in the parent 1')).toBeNull(); // the parent reads it under the same name
    expect(document.body.querySelector('[aria-label="Exports"] input[type=checkbox]')).toBeNull();
    await press('Apply');
    expect(edit).toHaveBeenCalledWith({ kind: 'mappings', id: 'r.0.0', inputMappings: [{ name: 'PRODUCTLINE', alias: 'LINE' }], exportMappings: [{ name: 'PRODUCTNAME', alias: 'PRODUCTNAME' }] });
    expect(onClose).toHaveBeenCalled();
  });

  it('makes no change when there is none, and keeps the dialog open on a mistake', async () => {
    const { edit, onClose } = await show(sub({ inputMappings: [{ name: 'A', alias: 'B' }], exportMappings: [] }));
    await press('Import');
    await press('Apply');
    expect(onClose).not.toHaveBeenCalled();
    await act(async () => labelled('Delete the row').click());
    await press('Apply');
    expect(onClose).toHaveBeenCalled();
    expect(edit).not.toHaveBeenCalled();
  });
});
