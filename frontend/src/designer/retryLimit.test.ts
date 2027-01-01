/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '@studio/common/lib/api';
import { sendJson } from './designerApi';

const reply = (status: number, body: unknown, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } });

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('a refused request is retried only when the server is busy for a moment (CWBA-1450)', () => {
  it("doesn't retry the assistant's hourly limit: it says when to ask again (Retry-After)", async () => {
    const limit = "You've used 20 assistant requests this hour across report drafting, formulas, parameters and SQL. You can ask again in 50 minutes.";
    const fetch = vi.fn(async () => reply(429, { error: limit }, { 'Retry-After': '2970' }));
    vi.stubGlobal('fetch', fetch);
    const e = await sendJson('GET', '/x/assistant/status').catch((x: unknown) => x);
    expect(e).toBeInstanceOf(ApiError);
    expect((e as ApiError).status).toBe(429);
    expect((e as ApiError).message).toBe(limit);
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it('still retries a 429 without Retry-After, or with one within its own short waits', async () => {
    vi.useFakeTimers();
    const fetch = vi.fn()
      .mockResolvedValueOnce(reply(429, { error: 'You are already opening 4 reports; try again in a moment' }))
      .mockResolvedValueOnce(reply(429, { error: 'busy' }, { 'Retry-After': '1' }))
      .mockResolvedValueOnce(reply(200, { ok: true }));
    vi.stubGlobal('fetch', fetch);
    const answer = sendJson<{ ok: boolean }>('GET', '/x/designer/fields');
    await vi.advanceTimersByTimeAsync(5000);
    await expect(answer).resolves.toEqual({ ok: true });
    expect(fetch).toHaveBeenCalledTimes(3);
  });
});
