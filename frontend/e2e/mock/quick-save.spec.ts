/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-897: a Quick report's first Save. New › Report → Quick report → Create report → add a field → Save asked for
 * nothing and sent nothing: the Save dialog sat among the Designer-only tools, so in Quick mode it was never there.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const DRAFT = '/home/admin/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt';
const MODE = { mode: 'quick', hasSettings: true, reasons: [] };
const col = (id: string, name: string, dataType: string, aggregations: string[] = [], defaultAggregation = 'NONE') =>
  ({ id, name, category: 'cat', dataType, aggregations, defaultAggregation });
const MODEL = { domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '',
  categories: [{ id: 'cat', name: 'Claims', columns: [col('REGION', 'Region', 'STRING'), col('PAID', 'Paid', 'NUMERIC', ['SUM'], 'SUM')] }] };
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string, title: string) => ({
  version: 1, path, draft: path === DRAFT, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], quick: MODE, made: 'm',
  report: el('r', 'master-report', { name: title, children: [el('q:header', 'report-header', { children: [el('q:title', 'label', { name: title })] })] }),
});

for (const how of ['the Save button', 'Ctrl+S'] as const) test(`a Quick report's first Save (${how}) asks where it goes, then saves`, async ({ page }) => {
  const server = await mockServer(page);
  let settings: Record<string, unknown> | null = null;
  const saves: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${META}/models`, (route) => json(route, [{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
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
      const body = route.request().postDataJSON() as { change: Record<string, unknown> };
      settings = body.change;
      return json(route, { document: doc(DRAFT, 'Claims'), settings, quick: MODE, kept: [], both: [], lost: [] });
    }),
    on('PUT', `${DESIGNER}/document/save-as`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      saves.push(body);
      return json(route, { saved: true, path: body.target, fileVersion: '2', lastModified: 2 });
    }),
    async (route, url) => {
      const tree = /^\/pentaho\/api\/repo\/files\/([^/]+)\/tree$/.exec(url.pathname);
      if (!tree) return false;
      await json(route, { file: { name: 'admin', path: '/home/admin', folder: true }, children: [] });
      return true;
    },
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('option', { name: /Claims/ }).click();
  await dialog.getByRole('group', { name: 'Fields' }).getByLabel('Region').check();
  await dialog.getByRole('button', { name: 'Create report' }).click();
  await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toBeVisible();
  await expect(page.getByRole('group', { name: 'Editing mode' }).getByRole('button', { name: 'Quick' })).toHaveAttribute('aria-pressed', 'true');

  // a field more, in Quick: the change goes to the server
  await page.getByRole('complementary').getByRole('button', { name: /Paid$/ }).dblclick();
  await expect.poll(() => (settings?.columns as { column: string }[] | undefined)?.map((c) => c.column)).toEqual(['REGION', 'PAID']);

  // Save asks where the report goes (it showed nothing: no dialog, no request)
  if (how === 'Ctrl+S') await page.keyboard.press('ControlOrMeta+s');
  else await page.getByRole('button', { name: 'Save', exact: true }).click();
  const save = page.getByRole('dialog', { name: 'Save the new report' });
  await expect(save).toBeVisible();
  await expect(save.getByLabel('File name')).toHaveValue('Claims.prpt');
  await save.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(save).toBeHidden();
  expect(saves.map((b) => [b.path, b.target, b.replace])).toEqual([[DRAFT, '/home/admin/Claims.prpt', false]]);
  // what was saved has the field added in Quick
  expect(JSON.stringify(saves[0])).toContain('PAID');
  await expect(page.getByRole('tab', { name: 'Claims' })).toBeVisible();
  await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toHaveCount(0);
});
