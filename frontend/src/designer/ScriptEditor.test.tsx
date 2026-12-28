/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { ScriptEditor } from './ScriptEditor';
import { SCRIPT_CLASS } from './dataSources';
import type { Op } from './ops';

// the shared dialog brings its own copy of React under vitest; only its frame is replaced
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) => <div role="dialog" aria-label={title}>{children}{footer}</div>,
  toast: vi.fn(),
}));

const script: DataSource = { id: 'd0', class: SCRIPT_CLASS, label: 'Scriptable', queries: ['Query1'], editable: true, readOnly: null,
  script: { language: 'beanshell', init: null, shutdown: null, queries: { Query1: 'return model;' } } };
const doc = (): DesignerDocument => ({ version: 1, path: '/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [], query: 'Query1',
    dataSources: [structuredClone(script)] } as DesignerElement });

const button = (at: HTMLElement, text: string) => [...at.querySelectorAll('button')].find((b) => b.textContent?.includes(text))!;

describe('the scriptable data source editor (RD-13.4)', () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
  });

  it('asks for JavaScript or Groovy before an edit is sent', async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    const edit = vi.fn((_op: Op) => true);
    const at = document.createElement('div');
    document.body.appendChild(at);
    await act(async () => {
      root = createRoot(at);
      root.render(<ScriptEditor doc={doc()} sourceId="d0" edit={edit} onClose={() => {}} />);
    });
    await act(async () => button(at, 'Apply').click());
    expect(edit).not.toHaveBeenCalled();
    const select = at.querySelector<HTMLSelectElement>('#script-language')!;
    await act(async () => {
      select.value = 'groovy';
      select.dispatchEvent(new Event('change', { bubbles: true }));
    });
    await act(async () => button(at, 'Apply').click());
    const op = edit.mock.calls[0][0] as { dataSources: DataSource[] };
    expect(op.dataSources[0].script?.language).toBe('groovy');
    expect(op.dataSources[0].script?.queries.Query1).toBe('return model;');
  });
});
