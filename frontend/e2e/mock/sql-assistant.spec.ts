/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { LOCALE, ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1010 in the browser with a pretend server and a stubbed assistant: the SQL editor's assistant writes a query,
 * "Use this query" only puts it in the editor (nothing runs), and a query that failed the checks can't be used.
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

test('the SQL editor’s assistant: Write, Use, and a refused proposal; nothing runs', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/sql`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      asked.push(body);
      return String(body.request).includes('delete')
        ? json(route, { answer: { action: 'unchecked', sql: 'DELETE FROM ORDERS', explanation: '', error: 'Only SELECT queries are allowed' } })
        : json(route, { answer: { action: 'sql', sql: 'SELECT REGION, SUM(TOTAL) AS TOTAL\nFROM ORDERS\nGROUP BY REGION', explanation: 'Sales per region.' } });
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
  await page.getByRole('button', { name: 'Edit SQL of Orders' }).click();
  const assistant = page.getByRole('region', { name: 'SQL assistant' });
  await expect(assistant).toContainText('Table and column names are sent, never data.');

  await assistant.getByRole('textbox').fill('please delete the orders');
  await assistant.getByRole('button', { name: 'Write' }).click();
  await expect(assistant.getByRole('alert')).toHaveText('This query can’t be used: Only SELECT queries are allowed');
  await expect(assistant.getByRole('button', { name: 'Use this query' })).toHaveCount(0);

  await assistant.getByRole('textbox').fill('sales per region');
  await assistant.getByRole('button', { name: 'Write' }).click();
  await expect(assistant).toContainText('Sales per region.');
  await assistant.getByRole('button', { name: 'Use this query' }).click();
  await expect(page.getByRole('textbox', { name: 'SQL', exact: true })).toHaveValue('SELECT REGION, SUM(TOTAL) AS TOTAL\nFROM ORDERS\nGROUP BY REGION');
  // only the request, the report, the source and its parameter names went: no SQL text for a write, no rows; and nothing was run
  expect(Object.keys(asked[1]).sort()).toEqual(['language', 'mode', 'parameters', 'path', 'request', 'source']);
  expect(asked[1]!.parameters).toEqual([]); // the report's parameter names (CWBA-1448), none here
  expect(asked[1]!.language).toBe(LOCALE);
  expect(server.requests.some((r) => r.includes('/fields/test'))).toBe(false);
});
