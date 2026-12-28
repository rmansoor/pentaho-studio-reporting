/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ReportSpec } from '@studio/common/lib/types';
import { QuickChanges, type QuickAnswer, type QuickEdit, type QuickState } from './quickChanges';

const spec = (title: string) => ({ title }) as ReportSpec;
const state = (title: string) => ({ document: { path: title }, settings: spec(title) }) as unknown as QuickState;
const answer = (title: string, lost: QuickEdit[] = []) => ({ ...state(title), quick: { mode: 'quick', hasSettings: true, reasons: [] }, kept: [], both: [], lost }) as QuickAnswer;

describe('changes in Quick go to the server one after another (CWBA-383)', () => {
  const calls: { from: string; to: string; ok: (a: QuickAnswer) => void; fail: (e: Error) => void }[] = [];
  const applied: string[] = [];
  const refused: string[] = [];
  let agrees = true;
  let q: QuickChanges;
  beforeEach(() => {
    vi.useFakeTimers();
    calls.length = applied.length = refused.length = 0;
    agrees = true;
    q = new QuickChanges(state('0'), {
      apply: (s, change) => new Promise((ok, fail) => calls.push({ from: s.settings.title, to: change.title, ok, fail })),
      confirm: async () => agrees,
      applied: (a) => { applied.push(a.settings.title); return a; },
      refused: (e) => refused.push(e.message),
      changed: () => {},
    }, 500);
  });
  afterEach(() => vi.useRealTimers());
  const wait = (ms: number) => vi.advanceTimersByTimeAsync(ms);

  it('one call after a pause in typing', async () => {
    for (const t of ['a', 'ab', 'abc']) { q.change(spec(t)); await wait(200); }
    expect(calls).toHaveLength(0);
    expect([q.wanted.title, q.busy]).toEqual(['abc', true]);
    await wait(500);
    expect(calls.map((c) => c.to)).toEqual(['abc']);
    calls[0].ok(answer('abc'));
    await wait(0);
    expect([applied, q.state.settings.title, q.busy]).toEqual([['abc'], 'abc', false]);
  });

  it('a late answer doesn’t overwrite a newer change, and only one call runs at a time', async () => {
    q.change(spec('a')); await wait(500);
    q.change(spec('b')); await wait(2000);
    expect(calls).toHaveLength(1);
    calls[0].ok(answer('a'));
    await wait(500);
    expect([applied, q.wanted.title]).toEqual([[], 'b']);
    expect(calls[1]).toMatchObject({ from: '0', to: 'b' });
    calls[1].ok(answer('b'));
    await wait(0);
    expect([applied, q.busy]).toEqual([['b'], false]);
  });

  it('a refused change puts the controls back; a refusal overtaken by a newer change is silent', async () => {
    q.change(spec('a')); await wait(500);
    calls[0].fail(new Error('no place for it'));
    await wait(0);
    expect([refused, q.wanted.title, q.busy]).toEqual([['no place for it'], '0', false]);
    q.change(spec('b')); await wait(500);
    q.change(spec('c'));
    calls[1].fail(new Error('old'));
    await wait(500);
    expect([refused.length, calls[2].to]).toEqual([1, 'c']);
  });

  it('keeps the old state when the author doesn’t want to lose hand edits', async () => {
    agrees = false;
    q.change(spec('a')); await wait(500);
    calls[0].ok(answer('a', [{ code: 'style', text: 'x' }]));
    await wait(0);
    expect([applied, q.state.settings.title, q.wanted.title]).toEqual([[], '0', '0']);
  });

  it('an undo drops what is on its way', async () => {
    q.change(spec('a')); await wait(500);
    q.reset(state('before'));
    calls[0].ok(answer('a'));
    await wait(1000);
    expect([applied, q.state.settings.title, q.busy, calls.length]).toEqual([[], 'before', false, 1]);
  });

  it('a save waits for the newest change, without its pause', async () => {
    q.change(spec('a')); await wait(500);
    q.change(spec('b'));
    let saved = false;
    void q.flush().then(() => { saved = true; });
    calls[0].ok(answer('a'));
    await wait(0);
    expect([calls[1].to, saved]).toEqual(['b', false]);
    calls[1].ok(answer('b'));
    await wait(0);
    expect([saved, q.state.settings.title]).toEqual([true, 'b']);
  });
});
