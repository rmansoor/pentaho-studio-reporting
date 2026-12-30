/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ReportSpec } from '@studio/common/lib/types';

let reply: Response;
vi.mock('@studio/common/lib/api', async (orig) => ({
  ...(await orig<typeof import('@studio/common/lib/api')>()),
  send: vi.fn(async () => reply),
}));

const { exportReport, renderReport } = await import('./render');
const spec = { title: 'MRR' } as unknown as ReportSpec;

describe('reports wider than the page (CWBA-1273)', () => {
  beforeEach(() => {
    globalThis.URL.createObjectURL = vi.fn(() => 'blob:x');
    globalThis.URL.revokeObjectURL = vi.fn();
  });

  it('says when the columns did not fit the page, and still exports', async () => {
    reply = new Response(new Blob(['%PDF']), { status: 200, headers: { 'X-Studio-Too-Wide': '1' } });
    expect((await exportReport('pdf', spec, {}, 'MRR')).tooWide).toBe(true);
  });

  it('says nothing when they fit', async () => {
    reply = new Response(new Blob(['%PDF']), { status: 200 });
    expect((await renderReport('pdf', spec, {})).tooWide).toBe(false);
  });
});
