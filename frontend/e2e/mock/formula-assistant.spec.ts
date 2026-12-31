/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { LOCALE, ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1008 in the browser with a pretend server and a stubbed assistant: the formula editor's assistant writes a
 * formula, the proposal goes into the editor only on "Use this formula", and a proposal the engine refused can't be used.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Margins.prpt';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'Margins', children: [el('r.0', 'report-header', { children: [
    el('r.0.0', 'label', { name: 'Margin', styleExpressions: { 'text-color': { class: 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression', properties: { formula: '=([Revenue] - [Cost]' } } } }),
  ] })] }),
};

test('the formula editor’s assistant: Write, Use, and a refused proposal', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/formula`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      asked.push(body);
      return body.mode === 'fix'
        ? json(route, { answer: { action: 'unfixed', formula: '=NOSUCH([Revenue])', explanation: 'x', error: { message: 'NOSUCH isn’t a formula function' } } })
        : json(route, { answer: { action: 'formula', formula: '=IF([Revenue] > [Cost]; "#008000"; "#c00000")', explanation: 'Green when revenue is above cost, else red.' } });
    }),
    on('POST', `${DESIGNER}/formula/check`, (route) => {
      const f = String((route.request().postDataJSON() as { formula: string }).formula);
      return json(route, f.split('(').length === f.split(')').length ? { ok: true, functions: [], references: [] } : { ok: false, error: { message: 'Missing )', start: 0, end: 1 } });
    }),
    on('GET', `${DESIGNER}/formula/functions`, (route) => json(route, { categories: [], count: 0 })),
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [{ name: 'Revenue', type: 'java.math.BigDecimal', source: 'table' }, { name: 'Cost', type: 'java.math.BigDecimal', source: 'table' }], notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await page.getByRole('tree', { name: 'Report structure' }).getByRole('button', { name: 'label Margin' }).click();
  await page.getByRole('tab', { name: /Formulas/ }).click();
  await page.getByRole('button', { name: 'Edit formula' }).click();
  const editor = page.getByRole('dialog', { name: /Formula/ });
  const assistant = editor.getByRole('region', { name: 'Formula assistant' });

  // it fails: Fix is offered; the engine refused the proposal, so it can't be used
  await assistant.getByRole('button', { name: 'Fix it' }).click();
  await expect(assistant.getByRole('alert')).toHaveText('The report engine refused this formula: NOSUCH isn’t a formula function');
  await expect(assistant.getByRole('button', { name: 'Use this formula' })).toHaveCount(0);
  expect(asked[0]).toEqual({ mode: 'fix', path: PATH, language: LOCALE, formula: '=([Revenue] - [Cost]' });

  await assistant.getByRole('textbox').fill('green when revenue is above cost, else red');
  await assistant.getByRole('button', { name: 'Write' }).click();
  await expect(assistant).toContainText('Green when revenue is above cost, else red.');
  await assistant.getByRole('button', { name: 'Use this formula' }).click();
  await expect(editor.locator('textarea')).toHaveValue('=IF([Revenue] > [Cost]; "#008000"; "#c00000")');
  // only the request, the formula, the report's path and the console's language (CWBA-1415) went: never fields or values
  expect(Object.keys(asked[1]).sort()).toEqual(['formula', 'language', 'mode', 'path', 'request']);
  expect(asked[1]!.language).toBe(LOCALE);
  await expect(editor.getByRole('button', { name: 'Save formula' })).toBeEnabled();
});
