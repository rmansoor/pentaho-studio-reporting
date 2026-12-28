/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';

/*
 * CWBA-961: someone without Create Content chooses Create report. The server refuses (403, with a sentence); the
 * dialog says why, in the dialog, the way a refused first Save does, and keeps what was chosen.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const NEEDS_CREATE = 'Making and saving reports needs the Create Content permission, which you don’t have';

test('a refused Create report says why in the dialog', async ({ page }) => {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${META}/models`, (route) => json(route, [])),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
    on('POST', `${DESIGNER}/document/new`, (route) => json(route, { error: NEEDS_CREATE }, 403)),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('radio', { name: /Blank/ }).click();
  await dialog.getByRole('button', { name: 'Create report' }).click();
  await expect(dialog.getByRole('alert')).toHaveText(NEEDS_CREATE);
  await expect(dialog.getByRole('radio', { name: /Blank/ })).toHaveAttribute('aria-checked', 'true');
  // the next change clears it
  await dialog.getByRole('radio', { name: /From a template/ }).click();
  await expect(dialog.getByRole('alert')).toHaveCount(0);
});

test('without Create Content the dialog says so first, and Create report stays off', async ({ page }) => {
  const server = await mockServer(page);
  const created: string[] = [];
  server.handlers.push(
    on('GET', '/pentaho/api/authorization/action/isauthorized', (route) => route.fulfill({ body: 'false', contentType: 'text/plain' })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${META}/models`, (route) => json(route, [])),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
    on('POST', `${DESIGNER}/document/new`, (route) => { created.push('new'); return json(route, { path: '/x.prpt' }); }),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await expect(dialog.getByRole('note')).toHaveText(/needs the Create Content permission/);
  await dialog.getByRole('radio', { name: /Blank/ }).click();
  await expect(dialog.getByRole('button', { name: 'Create report' })).toBeDisabled();
  expect(created).toEqual([]);
});
