/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ReportSpec } from '@studio/common/lib/types';
import { PrintPreview, SETTLE_MS } from './PrintPreview';
import { renderReport } from './render';

vi.mock('./render', () => ({
  renderReport: vi.fn(async () => ({ blob: new Blob(['<html><head></head><body>page</body></html>']), pages: 3 })),
}));

const spec = (title: string) => ({ kind: 'report', title, columns: [{ column: 'A', caption: 'A' }] }) as unknown as ReportSpec;

/** CWBA-827: Preview lays the report out again only once it stops changing. */
describe('the print layout', () => {
  let root: ReturnType<typeof createRoot>;
  let host: HTMLElement;
  const client = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });
  let qc: QueryClient;
  const show = (title: string) => act(async () => root.render(
    <QueryClientProvider client={qc}><PrintPreview run={spec(title)} params={{}} /></QueryClientProvider>));

  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    vi.mocked(renderReport).mockClear();
    qc = client();
    host = document.body.appendChild(document.createElement('div'));
    root = createRoot(host);
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.useRealTimers();
  });

  it('asks for the first version at once, then only for the one that settles', async () => {
    await show('A');
    expect(vi.mocked(renderReport)).toHaveBeenCalledTimes(1);
    expect(vi.mocked(renderReport).mock.calls[0][1]).toMatchObject({ title: 'A' });
    await show('AB');
    await show('ABC');
    await act(async () => { vi.advanceTimersByTime(SETTLE_MS - 1); });
    expect(vi.mocked(renderReport)).toHaveBeenCalledTimes(1);
    await act(async () => { vi.advanceTimersByTime(1); });
    expect(vi.mocked(renderReport)).toHaveBeenCalledTimes(2);
    expect(vi.mocked(renderReport).mock.calls[1][1]).toMatchObject({ title: 'ABC' });
    expect(vi.mocked(renderReport).mock.calls[1][0]).toBe('html');
    expect(vi.mocked(renderReport).mock.calls[1][3]).toBe(0);
  });
});
