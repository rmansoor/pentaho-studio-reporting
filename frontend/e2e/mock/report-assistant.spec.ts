/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { LOCALE, NEW_REPORT, json, mockServer, on } from './harness';

/*
 * CWBA-1007 in the browser with a pretend server and a stubbed assistant: New report › Describe it sends the
 * description (no data), shows the draft as a summary, and makes it only when the author chooses Create.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const MODEL = {
  domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims',
  categories: [{ id: 'cat', name: 'Claims', columns: [
    { id: 'REGION', name: 'Region', category: 'cat', dataType: 'STRING', aggregations: [], defaultAggregation: 'NONE' },
    { id: 'PAID', name: 'Paid', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM', 'AVERAGE'], defaultAggregation: 'SUM' },
  ] }],
};
const DRAFT = {
  action: 'draft', title: 'Paid by region', groups: [{ category: 'cat', id: 'REGION', sort: 'ASC', totals: true }],
  columns: [{ category: 'cat', id: 'PAID', aggregation: 'SUM' }], filters: [], grandTotal: true, detailRows: false,
  page: { size: 'A4', orientation: 'landscape' }, chart: { type: 'bar', category: { category: 'cat', id: 'REGION' }, measures: [{ category: 'cat', id: 'PAID' }] },
  notes: null,
};

test('Describe it: the draft is shown to read, and made only on Create', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  let created: Record<string, unknown> | null = null;
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/draft`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      asked.push(body);
      return asked.length === 1
        ? json(route, { answer: { action: 'ask', question: 'Paid this year, or all years?' } })
        : json(route, { answer: DRAFT, data: { domain: 'claims.xmi', model: 'BV_CLAIMS' } });
    }),
    on('POST', `${DESIGNER}/quick/new`, (route) => {
      created = route.request().postDataJSON();
      return json(route, { error: 'stop here' }, 500);
    }),
    on('GET', `${META}/models`, (route) => json(route, [{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('radio', { name: /Describe it/ }).click();
  const create = dialog.getByRole('button', { name: 'Create report' });
  await expect(create).toBeDisabled();
  await expect(dialog.getByTestId('create-hint')).toHaveText('Nothing is created until you choose Create.');

  await dialog.getByLabel('Describe the report').fill('paid by region');
  await dialog.getByRole('button', { name: 'Draft' }).click();
  await expect(dialog.getByRole('status')).toContainText('Paid this year, or all years?');
  await expect(create).toBeDisabled();

  await dialog.getByLabel('Describe the report').fill('paid by region, all years, totals only, landscape, a bar chart');
  await dialog.getByRole('button', { name: 'Draft' }).click();
  const summary = dialog.getByRole('region', { name: 'The draft' });
  for (const s of ['Claims', 'Paid by region', 'Region, with subtotals', 'Paid (sum)', 'Totals only, without detail rows', 'A4, landscape', 'Bar chart: Paid by Region']) await expect(summary).toContainText(s);
  // only the description went; the data was left to the assistant
  expect(asked[1]).toEqual({ request: 'paid by region, all years, totals only, landscape, a bar chart', language: LOCALE });
  expect(created).toBeNull();

  await create.click();
  await expect.poll(() => created).not.toBeNull();
  const settings = (created as unknown as { settings: { title: string; groups: { column: string }[]; options: { hideDetails?: boolean; page?: { orientation: string } }; charts?: { type: string }[] } }).settings;
  expect([settings.title, settings.groups[0].column, settings.options.hideDetails, settings.options.page?.orientation, settings.charts?.[0].type]).toEqual(['Paid by region', 'REGION', true, 'landscape', 'bar']);
});

test('no Describe it when the assistant is off', async ({ page }) => {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: false, enabled: false, providerReady: false, canUse: true, admin: false })),
    on('GET', `${META}/models`, (route) => json(route, [])),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await expect(dialog.getByRole('radio', { name: /Blank canvas/ })).toBeVisible();
  await expect(dialog.getByRole('radio', { name: /Describe it/ })).toHaveCount(0);
});
