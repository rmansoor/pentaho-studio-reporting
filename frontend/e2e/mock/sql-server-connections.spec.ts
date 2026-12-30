/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1280 in the browser with a pretend server: the SQL source lists the server's connections with their database
 * types, the author chooses one and runs a query; the custom JDBC connection stays folded away.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Orders.prpt';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', {
    name: 'Orders', query: 'Main',
    dataSources: [{ id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'Orders', queries: ['Main'], editable: true,
      sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { Main: 'SELECT * FROM ORDERS' }, scripts: {}, globalScript: null } }],
    children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'Title' })] })],
  }),
};

test('the SQL source: pick a server connection with its type, run a query; custom JDBC folded away', async ({ page }) => {
  const server = await mockServer(page);
  const tests: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: false, enabled: false, providerReady: false, canUse: false, admin: false })),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, {
      approved: { sql: [{ name: 'SampleData', label: 'SampleData' }, { name: 'Warehouse', label: 'Warehouse' }], olap: [] },
      admin: false, author: true, scripting: false, types: { SampleData: 'Hypersonic', Warehouse: 'PostgreSQL' },
    })),
    on('POST', `${DESIGNER}/fields/test`, (route) => {
      tests.push(route.request().postDataJSON() as Record<string, unknown>);
      return json(route, { query: 'Main', notes: [], columns: [{ name: 'REGION', type: 'java.lang.String' }], rows: [['East'], ['West']], more: false });
    }),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('tab', { name: 'Data' }).click();
  await page.getByRole('button', { name: 'Edit SQL of Orders' }).click();

  const list = page.getByRole('listbox', { name: 'Server connections' });
  await expect(list.getByRole('option')).toHaveCount(2);
  await expect(list.getByRole('option', { name: /Warehouse/ })).toContainText('PostgreSQL');
  await expect(list.getByRole('option', { name: /SampleData/ })).toHaveAttribute('aria-selected', 'true');
  await expect(page.getByText('JNDI')).toHaveCount(0);
  await expect(page.getByLabel('JDBC URL')).toBeHidden();

  await page.getByRole('button', { name: 'Run query' }).click();
  await expect(page.getByText('East')).toBeVisible();
  expect(tests).toHaveLength(1);
  expect(tests[0]).toMatchObject({ source: 'd0', query: 'Main', text: 'SELECT * FROM ORDERS' });

  // another server connection runs before saving (CWBA-1282), named in the request; the server checks it again
  await list.getByRole('option', { name: /Warehouse/ }).click();
  await expect(list.getByRole('option', { name: /Warehouse/ })).toHaveAttribute('aria-selected', 'true');
  await page.getByRole('button', { name: 'Run query' }).click();
  await expect.poll(() => tests.length).toBe(2);
  expect(tests[1]).toMatchObject({ source: 'd0', connection: { kind: 'jndi', name: 'Warehouse' } });
  await page.screenshot({ path: 'test-results/cwba-1280-after.png' });
});
