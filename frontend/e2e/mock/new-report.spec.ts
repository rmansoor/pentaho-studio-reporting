/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-830 in the browser with a pretend server: New report chooses its data in the data picker every Studio tool
 * shares. It offers tables and the datasets that publish one (not cube-only data), hides generated descriptions,
 * and a chosen dataset starts a Quick report on its table.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const MODEL = {
  domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims',
  categories: [{ id: 'cat', name: 'Claims', columns: [
    { id: 'REGION', name: 'Region', category: 'cat', dataType: 'STRING', aggregations: [], defaultAggregation: 'NONE' },
    { id: 'PAID', name: 'Paid', category: 'cat', dataType: 'NUMERIC', aggregations: ['SUM'], defaultAggregation: 'SUM' },
  ] }],
};

test('New report chooses its data in the shared data picker', async ({ page }) => {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
    on('GET', `${META}/models`, (route) => json(route, [
      { domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: 'BM_MODEL' },
      { domain: 'steel-wheels.xmi', model: 'BV_ORDERS', name: 'Orders', description: 'Orders with their lines and customers' },
    ])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [
      { id: 'd1', name: 'Paid claims', published: { domainId: 'claims.xmi' }, certification: { by: 'pat', at: '2026-12-01' } },
      // cube-only data isn't offered to a report (it shows apart, CWBA-1039)
      { id: 'd2', name: 'Sales cube', published: { catalogName: 'Lake' } },
    ] })),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  const picker = dialog.getByRole('region', { name: 'Data' });
  await expect(picker.getByRole('option', { name: /Paid claims/ })).toBeVisible();
  // CWBA-1039 (studio-common 0.7): data a report can't use isn't offered, but is listed apart with the reason
  await expect(picker.getByRole('option', { name: /Sales cube/ })).toHaveCount(0);
  const apart = picker.getByTestId('unusable-dataset');
  await expect(apart).toContainText('Sales cube');
  await expect(apart).toContainText('What it publishes can’t be read here.');
  await expect(dialog.getByRole('button', { name: 'Create report' })).toBeDisabled();

  await picker.getByRole('tab', { name: 'All data' }).click();
  await expect(picker.getByRole('listbox').getByRole('group')).toHaveText([/^steel-wheels/]);
  await expect(picker.getByRole('option', { name: /Orders/ })).toHaveAttribute('title', /Orders with their lines/);
  await picker.getByRole('tab', { name: 'Datasets' }).click();

  // keyboard: the first dataset, and the Quick report shows its table's fields
  await picker.getByLabel('Search data').fill('paid');
  await page.keyboard.press('ArrowDown');
  await expect(picker.getByRole('option', { name: /Paid claims/ })).toHaveAttribute('aria-selected', 'true');
  await expect(dialog.getByRole('group', { name: 'Fields' }).getByText('Paid')).toBeVisible();
  expect(server.requests).toContain(`GET ${META}/model?domain=claims.xmi&model=BV_CLAIMS`);
  await dialog.getByRole('group', { name: 'Fields' }).getByLabel('Paid').check();
  await expect(dialog.getByRole('button', { name: 'Create report' })).toBeEnabled();
});

/*
 * CWBA-832: a new report opens at once as the author's unsaved draft, and its first Save asks for a name and a folder
 * in the shared Save dialog; the tab then opens the saved file. A folder the server refuses keeps the dialog and the name.
 */
const DRAFT = '/home/admin/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string, draft: boolean) => ({
  version: 1, path, draft, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'New report', children: [el('r.0', 'report-header', { children: [] })], query: 'default',
    dataSources: [{ id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.TableDataFactory', label: 'Table', queries: ['default'], editable: true, readOnly: null, table: { tables: { default: { columns: [], rows: [] } } } }] }),
});
const TREE: Record<string, { name: string; folder: boolean }[]> = {
  '/home/admin': [{ name: 'Reports', folder: true }],
  '/home/admin/Reports': [],
  '/public': [{ name: 'Locked', folder: true }],
  '/public/Locked': [],
};
const pathOf = (id: string) => '/' + decodeURIComponent(id).split(':').filter(Boolean).join('/');

test('a new report opens unsaved, and its first Save asks where it goes', async ({ page }) => {
  const server = await mockServer(page);
  const saves: Record<string, unknown>[] = [];
  let created: Record<string, unknown> | null = null;
  server.handlers.push(
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: false })),
    on('GET', `${META}/models`, (route) => json(route, [])),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', '/pentaho/plugin/data-access/api/v2/datasets', (route) => json(route, { datasets: [] })),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('POST', `${DESIGNER}/document/new`, (route) => {
      created = route.request().postDataJSON();
      return json(route, { path: DRAFT, draft: true });
    }),
    on('GET', `${DESIGNER}/document`, (route, url) => {
      const path = url.searchParams.get('path')!;
      return json(route, doc(path, path === DRAFT));
    }),
    on('PUT', `${DESIGNER}/document/save-as`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      saves.push(body);
      if (String(body.target).startsWith('/public/Locked/')) return json(route, { error: 'You don\u2019t have permission to save a report in that folder' }, 403);
      return json(route, { saved: true, path: body.target, fileVersion: '2', lastModified: 2 });
    }),
    async (route, url) => {
      const tree = /^\/pentaho\/api\/repo\/files\/([^/]+)\/tree$/.exec(url.pathname);
      if (!tree) return false;
      const folder = pathOf(tree[1]!);
      await json(route, { file: { name: folder, path: folder, folder: true }, children: (TREE[folder] ?? []).map((f) => ({ file: { ...f, path: `${folder}/${f.name}` } })) });
      return true;
    },
  );
  await page.goto(NEW_REPORT.replace('&new', ''));
  await page.getByRole('button', { name: 'New report' }).first().click();
  await page.getByRole('dialog', { name: 'New report' }).getByRole('button', { name: 'Create report' }).click();

  // no folder was asked for: the report opens, named for what it is
  await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toBeVisible();
  expect(created).toEqual({ title: 'New report' });
  expect(server.requests.some((r) => r.startsWith('GET /pentaho/api/repo/files/'))).toBe(false);

  await page.getByRole('button', { name: 'Save', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Save the new report' });
  await expect(dialog.getByRole('navigation', { name: 'Folder path' })).toHaveText(/Home\s*\/\s*admin/);
  const name = dialog.getByLabel('File name');
  await expect(name).toHaveValue('New report.prpt');

  // a folder the server refuses: the dialog stays, says why, keeps the name
  await dialog.getByRole('tree', { name: 'Folders' }).getByRole('button', { name: 'Public' }).click();
  await dialog.getByRole('option', { name: /Locked/ }).dblclick();
  await name.fill('Claims');
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog.getByRole('alert')).toContainText('You can’t save in this folder');
  await expect(name).toHaveValue('Claims');

  await dialog.getByRole('tree', { name: 'Folders' }).getByRole('button', { name: 'Home' }).click();
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog).toBeHidden();
  expect(saves.map((b) => [b.path, b.target])).toEqual([[DRAFT, '/public/Locked/Claims.prpt'], [DRAFT, '/home/admin/Claims.prpt']]);
  await expect(page.getByRole('tab', { name: 'Claims' })).toBeVisible();
  await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toHaveCount(0);
});
