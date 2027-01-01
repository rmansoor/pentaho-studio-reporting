/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1448/1449 in the browser with a pretend server: the assistants read the saved report. A parameter added in the
 * editor but not saved yet is sent to the SQL helper by name, and both helpers say they read the saved report and offer
 * Save while there are unsaved changes.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Orders.prpt';
const PLAIN = 'org.pentaho.reporting.engine.classic.core.parameters.PlainParameter';
const NOTICE = 'The assistant reads the saved report. Save first to include your changes.';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0,
  parameters: [{ name: 'Year', class: PLAIN, valueType: 'java.lang.Integer', mandatory: false }],
  report: el('r', 'master-report', {
    name: 'Orders', query: 'Main',
    dataSources: [{ id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'Orders', queries: ['Main'], editable: true,
      sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { Main: 'SELECT * FROM ORDERS WHERE YEAR_ID = ${Year}' }, scripts: {}, globalScript: null } }],
    children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'Title' })] })],
  }),
};

test('a parameter added but not saved is sent to the SQL helper, and both helpers offer Save first', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  const saved: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/sql`, (route) => {
      asked.push(route.request().postDataJSON() as Record<string, unknown>);
      return json(route, { answer: { action: 'sql', sql: 'SELECT * FROM ORDERS WHERE YEAR_ID = ${Year} AND MONTH_ID = ${Month}', explanation: 'Orders in that month.' } });
    }),
    on('PUT', `${DESIGNER}/document`, (route) => {
      saved.push(route.request().postDataJSON() as Record<string, unknown>);
      return json(route, { saved: true, fileVersion: '2', lastModified: 2 });
    }),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [{ name: 'SampleData', label: 'SampleData' }], olap: [] }, admin: false, author: true, scripting: false })),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('tab', { name: 'Data' }).click();

  // nothing unsaved yet: no notice
  await page.getByRole('button', { name: 'Edit the parameters' }).click();
  const params = page.getByRole('region', { name: 'Parameter assistant' });
  await expect(params).toBeVisible();
  await expect(params.getByRole('note')).toHaveCount(0);

  // add Month, not saved
  await page.getByRole('button', { name: 'Plain' }).click();
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill('Month');
  await page.getByRole('button', { name: 'Apply' }).click();

  // the parameter assistant now says it reads the saved report
  await page.getByRole('button', { name: 'Edit the parameters' }).click();
  await expect(params.getByRole('note')).toContainText(NOTICE);
  await page.keyboard.press('Escape');

  // the SQL helper is sent Month, and says the same
  await page.getByRole('button', { name: 'Edit SQL of Orders' }).click();
  const sql = page.getByRole('region', { name: 'SQL assistant' });
  await expect(sql.getByRole('note')).toContainText(NOTICE);
  await sql.getByRole('textbox').fill('orders in ${Year} and ${Month}');
  await sql.getByRole('button', { name: 'Write' }).click();
  await expect(sql).toContainText('Orders in that month.');
  expect(asked[0]!.parameters).toEqual(['Year', 'Month']);

  // Save in the notice saves the report, and the notice goes
  expect(saved).toHaveLength(0);
  await sql.getByRole('note').getByRole('button', { name: 'Save' }).click();
  await expect.poll(() => saved.length).toBe(1);
  await expect(sql.getByRole('note')).toHaveCount(0);
});
