/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { BASE, NEW_REPORT, Repo, admin, author, csrf, quickDialog, signedIn } from './live';

/* New report against a live server (see live.ts for the settings). */

test.describe.configure({ mode: 'serial' });

test('CWBA-963: a Quick report shows its Fields step, says what Create needs, and opens', { tag: ['@CWBA-963'] }, async ({ browser }) => {
  const context = await signedIn(browser, admin());
  const page = await context.newPage();
  const repo = new Repo(context.request);
  let draft = '';
  try {
    const dialog = await quickDialog(page);
    const create = dialog.getByRole('button', { name: 'Create report' });
    await expect(dialog.getByText('Choose the data first.')).toBeVisible();
    await expect(create).toBeDisabled();

    await dialog.getByRole('tab', { name: 'All data' }).click();
    await dialog.getByRole('option', { name: /^Lab Results/ }).first().click();
    const fields = dialog.getByRole('group', { name: 'Fields' });
    // the step is brought into view, also below a long list of data
    await expect(fields).toBeInViewport();
    await expect(dialog.getByText('Choose at least one field.')).toBeVisible();
    await expect(create).toBeDisabled();
    await page.screenshot({ path: test.info().outputPath('fields-step.png') });

    await fields.getByLabel('Lab Test', { exact: true }).check();
    await expect(create).toBeEnabled();
    const made = page.waitForResponse((r) => r.url().endsWith('/designer/quick/new'));
    await create.click();
    draft = ((await (await made).json()) as { path: string }).path;
    await expect(page.getByRole('main').locator('table').first()).toContainText('Lab Test', { timeout: 60_000 });
  } finally {
    if (draft) await repo.delete(draft);
    await context.close();
  }
});

test('CWBA-961: a Report Author makes and saves a report', { tag: ['@CWBA-961'] }, async ({ browser }) => {
  const who = author();
  test.skip(!who, 'set PENTAHO_AUTHOR_USER and PENTAHO_AUTHOR_PASSWORD (a user in the Report Author role)');
  const context = await signedIn(browser, who!);
  const page = await context.newPage();
  const repo = new Repo(context.request);
  const target = `/home/${who!.user}/e2e-cwba-961.prpt`;
  try {
    await page.goto(NEW_REPORT);
    const dialog = page.getByRole('dialog', { name: 'New report' });
    await dialog.getByRole('radio', { name: /^Blank canvas/ }).check({ timeout: 30_000 });
    const made = page.waitForResponse((r) => r.url().endsWith('/designer/document/new'));
    await dialog.getByRole('button', { name: 'Create report' }).click();
    expect((await made).status(), 'Create report').toBe(200);
    await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toBeVisible({ timeout: 30_000 });

    await page.getByRole('button', { name: 'Save', exact: true }).click();
    const save = page.getByRole('dialog', { name: 'Save the new report' });
    await save.getByLabel('File name').fill('e2e-cwba-961.prpt');
    await save.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(save).toBeHidden();
    await expect.poll(() => repo.idOf(target)).not.toBeNull();
  } finally {
    await repo.delete(target);
    await context.close();
  }
});

test('CWBA-961: without Create Content the New report dialog says so and Create stays off', { tag: ['@CWBA-961'] }, async ({ browser }) => {
  const adminContext = await signedIn(browser, admin());
  const repo = new Repo(adminContext.request);
  // a user with no role: Authenticated only, which has no Create Content
  const user = 'e2e-cwba-961-nocreate';
  const password = `E2e-${Math.random().toString(36).slice(2)}-1`;
  await repo.createUser(user, password);
  try {
    const context = await signedIn(browser, { user, password });
    const page = await context.newPage();
    await page.goto(NEW_REPORT);
    const dialog = page.getByRole('dialog', { name: 'New report' });
    await expect(dialog.getByRole('note')).toContainText('Making reports needs the Create Content permission.', { timeout: 30_000 });
    await expect(dialog.getByRole('button', { name: 'Create report' })).toBeDisabled();
    // nor is the report assistant offered to them
    await expect(dialog.getByRole('radio', { name: /Describe it/ })).toHaveCount(0);
    const url = `${BASE}/plugin/studio-reporting/api/designer/document/new`;
    const r = await context.request.post(url, { data: { title: 'x' }, headers: await csrf(context.request, url) });
    expect(r.status(), 'the server refuses too').toBe(403);
    await context.close();
  } finally {
    await repo.deleteUser(user);
    await adminContext.close();
  }
});
