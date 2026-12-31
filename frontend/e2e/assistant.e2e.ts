/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { BASE, NEW_REPORT, admin, author, signedIn } from './live';

/*
 * The report assistant on a live server, without asking the AI anything (no paid calls): what is offered, and to
 * whom. What the assistants answer, and how a draft is applied, is covered with a pretend server in
 * e2e/mock/{report,formula,quick-formula,parameter,sql}-assistant.spec.ts and scheduled-summaries.spec.ts.
 */

const API = `${BASE}/plugin/studio-reporting/api/designer/assistant`;
type Status = { available?: boolean; enabled?: boolean };

test('CWBA-1007: Describe it is offered exactly when the assistant is on; only administrators read the audit', { tag: ['@CWBA-1007', '@CWBA-1011'] }, async ({ browser }) => {
  const context = await signedIn(browser, admin());
  try {
    const status = (await (await context.request.get(`${API}/status`, { headers: { Accept: 'application/json' } })).json()) as Status;
    const page = await context.newPage();
    // the request that would ask the AI must not leave the browser in this test
    await page.route(`${API}/draft`, (route) => route.abort());
    await page.goto(NEW_REPORT);
    const describe = page.getByRole('dialog', { name: 'New report' }).getByRole('radio', { name: /Describe it/ });
    await expect(page.getByRole('dialog', { name: 'New report' }).getByRole('radio', { name: /^Quick report/ })).toBeVisible({ timeout: 30_000 });
    await expect(describe).toHaveCount(status.available ? 1 : 0);

    expect((await context.request.get(`${API}/audit`, { headers: { Accept: 'application/json' } })).status(), 'administrators read the audit').toBe(200);
    expect((await context.request.get(`${API}/summaries`, { headers: { Accept: 'application/json' } })).ok(), 'and the scheduled summaries').toBe(true);
  } finally {
    await context.close();
  }

  const who = author();
  if (!who) return;
  const other = await signedIn(browser, who);
  try {
    expect((await other.request.get(`${API}/audit`, { headers: { Accept: 'application/json' } })).status(), 'others don\u2019t').toBe(403);
    const settings = await other.request.get(`${API}/settings`, { headers: { Accept: 'application/json' } });
    expect(settings.status(), 'nor the settings').toBe(403);
  } finally {
    await other.close();
  }
});
