/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1011 in the browser with a pretend server: an administrator opens More › Report assistant settings, reads that
 * the AI provider is sent the report's totals (never rows), ticks a schedule's summary and its group names, sets the
 * daily limit, and saves. Unticking a summary unticks its group names. Only the schedule ids and ticks are sent: owner
 * and report come from the scheduler on the server.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Orders.prpt';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'Orders', children: [el('r.0', 'report-header', { children: [el('r.0.0', 'label', { name: 'Title' })] })] }),
};

test('scheduled summaries: the list, the two ticks, the daily limit, and what is sent', async ({ page }) => {
  const server = await mockServer(page);
  const saved: Record<string, unknown>[] = [];
  let state = {
    dailyCap: 50, usedToday: 3, schedules: [
      { lineage: 'L1', name: 'Weekly sales', owner: 'suzy', path: '/home/suzy/weekly.xtable', summary: false, groupNames: false },
      { lineage: 'L2', name: 'Monthly claims', owner: 'joe', path: '/public/monthly.xtable', summary: true, groupNames: true },
    ],
  };
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: true })),
    on('GET', `${DESIGNER}/assistant/settings`, (route) => json(route, { enabled: true, updatedBy: 'admin', updatedAt: 1, provider: { provider: 'claude', label: 'Claude', model: 'claude-x', ready: true }, problem: null })),
    on('GET', `${DESIGNER}/assistant/audit`, (route) => json(route, { entries: [], matching: 0, kept: 1000 })),
    on('GET', `${DESIGNER}/assistant/summaries`, (route) => json(route, state)),
    on('PUT', `${DESIGNER}/assistant/summaries`, (route) => {
      const body = route.request().postDataJSON() as { dailyCap: number; schedules: { lineage: string; groupNames: boolean }[] };
      saved.push(body);
      state = { ...state, dailyCap: body.dailyCap, schedules: state.schedules.map((r) => {
        const on = body.schedules.find((s) => s.lineage === r.lineage);
        return { ...r, summary: !!on, groupNames: !!on?.groupNames };
      }) };
      return json(route, state);
    }),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('button', { name: 'More' }).click();
  await page.getByRole('menuitem', { name: 'Report assistant settings' }).click();
  const dialog = page.getByRole('dialog', { name: 'Report assistant settings' });
  const section = dialog.getByRole('region', { name: 'Scheduled summaries' });

  // what is sent, said plainly
  await expect(section).toContainText('the AI provider is sent the report\'s totals');
  await expect(section).toContainText('No rows are sent.');
  await expect(section).toContainText('Group names are values from the data');
  await expect(section).toContainText('3 used today');

  // the list, with owner and report
  await expect(section.getByRole('row', { name: /Weekly sales/ })).toContainText('suzy');
  await expect(section.getByRole('row', { name: /Weekly sales/ })).toContainText('/home/suzy/weekly.xtable');
  const summary = (name: string) => section.getByRole('checkbox', { name: `Summary: ${name}` });
  const groups = (name: string) => section.getByRole('checkbox', { name: `Group names: ${name}` });
  await expect(summary('Weekly sales')).not.toBeChecked();
  await expect(groups('Weekly sales')).toBeDisabled();
  await expect(summary('Monthly claims')).toBeChecked();
  await expect(groups('Monthly claims')).toBeChecked();

  // the two ticks
  await summary('Weekly sales').check();
  await groups('Weekly sales').check();
  await summary('Monthly claims').uncheck();
  await expect(groups('Monthly claims')).not.toBeChecked();
  await expect(groups('Monthly claims')).toBeDisabled();

  // the daily limit, and a bad one can't be saved
  const cap = section.getByRole('textbox', { name: /Summaries per day/ });
  const save = section.getByRole('button', { name: 'Save summaries' });
  await cap.fill('-1');
  await expect(save).toBeDisabled();
  await cap.fill('10');
  await save.click();

  await expect.poll(() => saved.length).toBe(1);
  // only ids and ticks: owner and report are the scheduler's, on the server
  expect(saved[0]).toEqual({ dailyCap: 10, schedules: [{ lineage: 'L1', groupNames: true }] });
  await expect(page.getByText('Scheduled summaries saved')).toBeVisible();
  await expect(summary('Weekly sales')).toBeChecked();
  await expect(summary('Monthly claims')).not.toBeChecked();
});
