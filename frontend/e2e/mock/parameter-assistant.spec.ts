/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { LOCALE, ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1009 in the browser with a pretend server and a stubbed assistant: the parameter editor's assistant proposes
 * parameters, "Add to the list" puts them in the editor, Apply adds them with their list of values and the query's
 * filter as one step, and Save sends that to the server. The assistant gets the request and the report's path only.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Orders.prpt';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', {
    name: 'Orders', query: 'Main',
    dataSources: [{ id: 'd0', class: 'org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory', label: 'SQL', queries: ['Main'], editable: true,
      sql: { connection: { kind: 'jndi', name: 'SampleData' }, texts: { Main: 'SELECT REGION, SALES FROM ORDERS' }, scripts: {}, globalScript: null } }],
    children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'Title' })] })],
  }),
};
const regions = { name: 'Regions', label: 'Regions', type: 'text', multi: true, mandatory: true, values: 'REGION', default: null, defaultFormula: null, filter: { column: 'REGION', op: 'in' } };

test('the parameter editor’s assistant: Propose, Add to the list, Apply, Save', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  const saved: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/parameters`, (route) => {
      asked.push(route.request().postDataJSON() as Record<string, unknown>);
      return json(route, { answer: { action: 'parameters', parameters: [regions], explanation: 'Viewers choose one or more regions.' } });
    }),
    on('PUT', `${DESIGNER}/document`, (route) => {
      saved.push(route.request().postDataJSON() as Record<string, unknown>);
      return json(route, { saved: true, fileVersion: '2', lastModified: 2 });
    }),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [{ name: 'REGION', type: 'java.lang.String', source: 'table' }, { name: 'SALES', type: 'java.math.BigDecimal', source: 'table' }], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('tab', { name: 'Data' }).click();
  await page.getByRole('button', { name: 'Edit the parameters' }).click();
  const assistant = page.getByRole('region', { name: 'Parameter assistant' });
  await assistant.getByRole('textbox').fill('let viewers pick regions');
  await assistant.getByRole('button', { name: 'Propose' }).click();
  await expect(assistant).toContainText('Viewers choose one or more regions.');
  await expect(assistant).toContainText('chosen from the values of REGION');
  expect(asked).toEqual([{ path: PATH, request: 'let viewers pick regions', language: LOCALE }]);

  await assistant.getByRole('button', { name: 'Add to the list' }).click();
  await expect(page.getByRole('listbox', { name: 'Parameters' }).getByRole('option', { name: /Regions/ })).toBeVisible();
  // its list of values comes from the query Apply will add
  await expect(page.getByLabel('Query', { exact: true })).toHaveValue('RegionsValues');
  await page.getByRole('button', { name: 'Apply' }).click();
  await expect(page.getByRole('region', { name: 'Parameters' })).toContainText('Regions');

  await page.keyboard.press('ControlOrMeta+s');
  await expect.poll(() => saved.length).toBe(1);
  const sent = JSON.stringify(saved[0]);
  expect(sent).toContain('WHERE q.REGION IN (${Regions})');
  expect(sent).toContain('SELECT DISTINCT q.REGION');
  expect(sent).toContain('"query":"RegionsValues"');
});
