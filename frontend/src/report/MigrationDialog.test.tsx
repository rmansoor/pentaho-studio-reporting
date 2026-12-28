/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MigrationDialog } from './MigrationDialog';
import { migrationApi } from './conversion';

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open, children, footer }: { open: boolean; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog">{children}{footer}</div> : null),
}));

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const run = vi.spyOn(migrationApi, 'run');
const originals = vi.spyOn(migrationApi, 'originals');
let host: HTMLDivElement;
let root: Root;

const button = (start: string) => [...document.querySelectorAll('button')].find((b) => b.textContent!.startsWith(start))!;
const text = () => document.querySelector('[role="dialog"]')!.textContent!;
const click = (start: string) => act(async () => button(start).click());

beforeEach(async () => {
  run.mockReset();
  originals.mockReset();
  host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  await act(async () => root.render(<MigrationDialog open onClose={() => {}} />));
});
afterEach(() => {
  act(() => root.unmount());
  host.remove();
});

describe('converting Quick reports for good (CWBA-385)', () => {
  it('checks first, then converts', async () => {
    expect(button('Convert').disabled).toBe(true);
    run.mockResolvedValueOnce({ dryRun: true, more: false, counts: { converted: 2, not_allowed: 1 }, results: [
      { path: '/public/a.xtable', outcome: 'converted', target: '/public/a.prpt' },
      { path: '/public/b.xtable', outcome: 'not_allowed', message: 'ask an administrator' }] });
    await click('Check');
    expect(run).toHaveBeenCalledWith('/public', true);
    expect(text()).toContain('Converting would do this: Converted: 2 · Not allowed: 1');
    expect(text()).toContain('/public/b.xtable: Not allowed. ask an administrator');
    run.mockResolvedValueOnce({ dryRun: false, more: false, counts: { converted: 2 }, results: [] });
    await click('Convert');
    expect(run).toHaveBeenLastCalledWith('/public', false);
    expect(text()).toContain('Done: Converted: 2');
  });

  it('lists the originals and their schedules before moving them to the trash with that list', async () => {
    originals.mockResolvedValueOnce({ remove: [{ path: '/public/a.xtable', target: '/public/a.prpt', schedules: ['Weekly (suzy)'] }],
      kept: [{ path: '/public/c.xtable', reason: 'not converted' }], confirm: 'list-1', removed: 0 });
    await click('Remove originals');
    expect(originals).toHaveBeenCalledWith('/public');
    expect(text()).toContain('1 converted Quick report would move to the trash');
    expect(text()).toContain('scheduled: Weekly (suzy)');
    expect(document.querySelector('[role="alert"]')!.textContent).toContain('still scheduled');
    expect(text()).toContain('/public/c.xtable (not converted)');
    originals.mockResolvedValueOnce({ remove: [], kept: [], confirm: 'x', removed: 1 });
    await click('Move 1 to the trash');
    expect(originals).toHaveBeenLastCalledWith('/public', 'list-1');
    expect(text()).toContain('1 Quick report moved to the trash');
  });
});
