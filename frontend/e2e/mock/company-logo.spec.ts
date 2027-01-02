/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1493 (BR-15) in the browser with a pretend server: with a published brand, the title band offers "Use company
 * logo", and the report keeps only that it uses it (options.bands.companyLogo). Without a brand it isn't offered.
 */
const BRAND = '/pentaho/api/helix/brand';
const ACME = { schema: 1, isDefault: false, name: 'Acme Analytics', shortName: 'Acme', css: '/pentaho/api/helix/brand.css?v=1' };
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const DRAFT = '/home/admin/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt';
const MODE = { mode: 'quick', hasSettings: true, reasons: [] };
const col = (id: string, name: string, dataType: string, aggregations: string[] = [], defaultAggregation = 'NONE') =>
  ({ id, name, category: 'cat', dataType, aggregations, defaultAggregation });
const MODEL = { domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '',
  categories: [{ id: 'cat', name: 'Claims', columns: [col('REGION', 'Region', 'STRING'), col('ORDER_YEAR', 'Order year', 'NUMERIC'), col('PAID', 'Paid', 'NUMERIC', ['SUM'], 'SUM')] }] };
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string, title: string) => ({
  version: 1, path, draft: path === DRAFT, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], quick: MODE, made: 'm',
  report: el('r', 'master-report', { name: title, children: [el('q:header', 'report-header', { children: [el('q:title', 'label', { name: title })] })] }),
});

async function newQuickReport(page: import('@playwright/test').Page, brand: unknown) {
  const server = await mockServer(page);
  server.handlers.push(on('GET', BRAND, (route) => (brand ? json(route, brand) : route.fulfill({ status: 404 }))));
  let settings: Record<string, unknown> | null = null;
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${META}/models`, (route) => json(route, [{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('POST', `${META}/query`, (route) => {
      const fields = (route.request().postDataJSON() as { columns: { column: string }[] }).columns.map((c) => c.column);
      const value = (f: string, i: number) => (f === 'REGION' ? ['East', 'West'][i] : f === 'ORDER_YEAR' ? [2022, 2023][i] : [12500, 98000][i]);
      return json(route, { columns: fields, rows: [0, 1].map((i) => fields.map((f) => value(f, i))), truncated: false });
    }),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('POST', `${DESIGNER}/quick/new`, (route) => {
      settings = (route.request().postDataJSON() as { settings: Record<string, unknown> }).settings;
      return json(route, { path: DRAFT, draft: true });
    }),
    on('GET', `${DESIGNER}/document`, (route, url) => json(route, doc(url.searchParams.get('path')!, 'Claims'))),
    on('GET', `${DESIGNER}/quick/settings`, (route) => json(route, { settings, fileVersion: '1', lastModified: 1 })),
    on('POST', `${DESIGNER}/quick/apply`, (route) => {
      settings = (route.request().postDataJSON() as { change: Record<string, unknown> }).change;
      return json(route, { document: doc(DRAFT, 'Claims'), settings, quick: MODE, kept: [], both: [], lost: [] });
    }),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('option', { name: /Claims/ }).click();
  await dialog.getByRole('group', { name: 'Fields' }).getByLabel('Region').check();
  await dialog.getByRole('group', { name: 'Fields' }).getByLabel('Order year').check();
  await dialog.getByRole('group', { name: 'Fields' }).getByLabel('Paid').check();
  await dialog.getByRole('button', { name: 'Create report' }).click();
  await expect(page.getByRole('group', { name: 'Editing mode' }).getByRole('button', { name: 'Quick' })).toHaveAttribute('aria-pressed', 'true');

  await page.getByRole('tab', { name: 'General' }).click();
  const titleBand = page.getByLabel('Title band (title, subtitle, logo)');
  if (!(await titleBand.isChecked())) await titleBand.click();
  return () => settings;
}

test('with a brand, the title band uses the company logo as a reference', async ({ page }) => {
  const settings = await newQuickReport(page, ACME);
  await page.getByRole('button', { name: 'Use company logo' }).click();
  await expect(page.getByText('Company logo (Acme Analytics)')).toBeVisible();
  await expect.poll(() => (settings()?.options as { bands?: Record<string, unknown> } | undefined)?.bands?.companyLogo).toBe(true);
  expect((settings()?.options as { bands: Record<string, unknown> }).bands.logo).toBeUndefined();
});

test('without a brand, the company logo is not offered', async ({ page }) => {
  await newQuickReport(page, null);
  await expect(page.getByText('No logo')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Use company logo' })).toHaveCount(0);
});
