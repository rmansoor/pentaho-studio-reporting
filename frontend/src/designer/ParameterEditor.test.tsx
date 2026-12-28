/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { DesignerDocument, ReportParameter } from './designerApi';
import type { Op } from './ops';
import { ParameterEditor } from './ParameterEditor';
import { LIST } from './parameters';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ children, footer }: { children: ReactNode; footer?: ReactNode }) => <div role="dialog">{children}{footer}</div>,
}));

const TESTS = ['Glucose, fasting', 'Lactate'];
const param: ReportParameter = { name: 'Test', class: LIST, valueType: '[Ljava.lang.String;', mandatory: true, defaultValue: { $array: TESTS }, query: 'Tests', keyColumn: 'NAME', textColumn: 'NAME', multiSelect: true, strict: true, attributes: {} };
const doc = { parameters: [param], report: { dataSources: [{ queries: ['Tests'] }] } } as unknown as DesignerDocument;

describe('the default values of a parameter with several (CWBA-455)', () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    document.body.innerHTML = '';
  });

  const client = new QueryClient();
  const render = async (edit: (op: Op) => void, shown: boolean) => act(async () => {
    root!.render(<QueryClientProvider client={client}><ParameterEditor doc={doc} open={shown} edit={edit} onClose={() => {}} /></QueryClientProvider>);
  });
  const field = () => document.querySelector<HTMLTextAreaElement>('textarea[aria-label="Default value"]')!;
  const open = async (edit: (op: Op) => void) => {
    root = createRoot(document.body.appendChild(document.createElement('div')));
    await render(edit, true);
    return field();
  };
  // one key at a time, as a browser does: each change starts from what the field shows
  const type = async (t: HTMLTextAreaElement, text: string) => {
    for (const c of text) {
      await act(async () => {
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!.call(t, t.value + c);
        t.dispatchEvent(new Event('input', { bubbles: true }));
      });
    }
  };
  const apply = async () => act(async () => [...document.querySelectorAll('button')].find((b) => b.textContent === 'Apply')!.click());

  it('shows one per line, and takes a new line typed key by key', async () => {
    const edit = vi.fn();
    const t = await open(edit);
    expect(t.value).toBe('Glucose, fasting\nLactate');
    await type(t, '\nBilirubin, total');
    expect(t.value).toBe('Glucose, fasting\nLactate\nBilirubin, total');
    await apply();
    expect(JSON.stringify(edit.mock.calls)).toContain(JSON.stringify({ $array: [...TESTS, 'Bilirubin, total'] }));
  });

  it('changes nothing when the field is left as it is', async () => {
    const edit = vi.fn();
    const t = await open(edit);
    await type(t, '\n');
    await apply();
    expect(edit).not.toHaveBeenCalled();
  });

  it('starts from the report again after a cancelled edit', async () => {
    const edit = vi.fn();
    await type(await open(edit), '\nBilirubin, total');
    await render(edit, false);
    await render(edit, true);
    expect(field().value).toBe('Glucose, fasting\nLactate');
  });
});
