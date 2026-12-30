/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/* CWBA-1276: a year column in a new Quick report shows 2022, not 2,022, and the report keeps that format. */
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

test('a year column added to a new Quick report shows and keeps 2022, without a separator', async ({ page }) => {
  const server = await mockServer(page);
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

  // the year as a year; other numbers keep their separator
  const table = page.locator('table').first();
  await expect(table.getByRole('cell', { name: '2022', exact: true })).toBeVisible();
  await expect(table.getByRole('cell', { name: '2,022' })).toHaveCount(0);
  await expect(table.getByRole('cell', { name: '12,500' })).toBeVisible();
  // and the report keeps the format: the Designer's copy of the Quick settings has it
  await expect.poll(() => (settings?.columns as { column: string; format?: unknown }[] | undefined)?.find((c) => c.column === 'ORDER_YEAR')?.format)
    .toEqual({ category: 'number', decimals: 0, grouping: false });
  expect((settings?.columns as { column: string; format?: unknown }[]).find((c) => c.column === 'PAID')?.format).toBeUndefined();
});
