/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Page } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1279 in the browser with a pretend server: the Data tab's one Add data source menu, in place of ten buttons; CDA
 * shows only where the server has the CDA plugin, and each item opens its editor.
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

async function open(page: Page, flags: { admin: boolean; scripting: boolean; cda: boolean }) {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: false, enabled: false, providerReady: false, canUse: false, admin: false })),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: true, types: {}, ...flags })),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.setViewportSize({ width: 1280, height: 720 });
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('tab', { name: 'Data' }).click();
}

test('an administrator: one menu, grouped; no CDA without its plugin; SQL opens its editor', async ({ page }) => {
  await open(page, { admin: true, scripting: true, cda: false });
  // the ten buttons are gone; one menu takes their place
  await expect(page.getByRole('button', { name: /^Add an? .* data source$/ })).toHaveCount(0);
  await page.getByRole('button', { name: 'Add data source' }).click();
  const menu = page.getByRole('menu');
  await expect(menu.getByRole('menuitem')).toHaveText([/SQL/, /Metadata/, /OLAP/, /XML/, /Table/, /Sequence/, /External/, /Scriptable/, /PDI transformation/]);
  await expect(menu.getByRole('separator')).toHaveCount(3);
  await expect(menu.getByRole('menuitem', { name: /CDA/ })).toHaveCount(0);
  if (process.env.SHOT_AFTER) await page.screenshot({ path: process.env.SHOT_AFTER });
  await menu.getByRole('menuitem', { name: /SQL/ }).click();
  await expect(page.getByRole('dialog', { name: 'New SQL data source' })).toBeVisible();
});

test('with the CDA plugin, the menu offers CDA and it opens the CDA editor; authors see no administrator kinds', async ({ page }) => {
  await open(page, { admin: false, scripting: false, cda: true });
  await page.getByRole('button', { name: 'Add data source' }).click();
  const menu = page.getByRole('menu');
  await expect(menu.getByRole('menuitem')).toHaveText([/SQL/, /Metadata/, /OLAP/, /XML/, /CDA/, /Table/, /Sequence/, /External/]);
  await menu.getByRole('menuitem', { name: /CDA/ }).click();
  await expect(page.getByRole('dialog', { name: 'New CDA data source' })).toBeVisible();
});

test('the menu works from the keyboard', async ({ page }) => {
  await open(page, { admin: false, scripting: false, cda: false });
  await page.getByRole('button', { name: 'Add data source' }).focus();
  await page.keyboard.press('Enter');
  // opened from the keyboard, the menu puts focus on its first item; the arrows move through the rest
  await expect(page.getByRole('menuitem', { name: /SQL/ })).toBeFocused();
  await page.keyboard.press('ArrowDown');
  await expect(page.getByRole('menuitem', { name: /Metadata/ })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog', { name: 'New Metadata data source' })).toBeVisible();
});
