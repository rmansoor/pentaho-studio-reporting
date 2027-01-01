/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';

/*
 * CWBA-1450 in the browser with a pretend server: one click on Write while over the assistant's hourly limit sends one
 * request, not six. The server's refusal says when to ask again (Retry-After), so the page shows it at once instead of
 * retrying it as it retries a server that is busy for a moment.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const REPORT = '/pentaho/plugin/studio-reporting/api';
const LIMIT = "You've used 20 assistant requests this hour across report drafting, formulas, parameters and SQL. You can ask again in 50 minutes.";
const MODEL = {
  domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '',
  categories: [{ id: 'cat', name: 'Claims', columns: [
    { id: 'PAID', name: 'Paid', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM' },
    { id: 'BILLED', name: 'Billed', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM' },
  ] }],
};

test('over the hourly limit, one click on Write is one request, and the message says when to ask again', async ({ page }) => {
  const server = await mockServer(page);
  let asked = 0;
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/quick-formula`, (route) => {
      asked++;
      return route.fulfill({ status: 429, body: JSON.stringify({ error: LIMIT }), contentType: 'application/json', headers: { 'Retry-After': '2970' } });
    }),
    on('GET', `${REPORT}/formula/functions`, (route) => json(route, [])),
    on('POST', `${REPORT}/formula/validate`, (route) => json(route, { ok: true })),
    on('GET', `${META}/models`, (route) => json(route, [{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: false })),
    on('POST', `${META}/query`, (route) => json(route, { columns: [], rows: [], truncated: false })),
    on('POST', `${REPORT}/formula/calc`, (route) => json(route, { columns: [], values: [], errors: {} })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=report&domain=claims.xmi&model=BV_CLAIMS`);
  await page.getByRole('button', { name: 'Add calculated column' }).click();
  const assistant = page.getByRole('dialog', { name: 'Add calculated column' }).getByRole('region', { name: 'Formula assistant' });
  await assistant.getByRole('textbox').fill('share of the billed amount that was paid');
  const started = Date.now();
  await assistant.getByRole('button', { name: 'Write' }).click();
  await expect(assistant).toContainText(LIMIT);
  // at once, not after the 6 s of retries the old page made
  expect(Date.now() - started).toBeLessThan(3000);
  await page.waitForTimeout(4000);
  expect(asked).toBe(1);
  await expect(assistant.getByRole('button', { name: 'Write' })).toBeEnabled();
});
