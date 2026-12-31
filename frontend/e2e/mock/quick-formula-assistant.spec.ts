/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { LOCALE, ORIGIN, json, mockServer, on } from './harness';

/*
 * CWBA-1015 in the browser with a pretend server and a stubbed assistant: the formula assistant in a quick report's
 * calculated-column dialog. It sends the dialog's fields as names and words only, "Use this formula" only fills the
 * formula box, a proposal the engine refused can't be used, and Undo takes the added column back.
 */
const META = '/pentaho/plugin/studio-reporting/api/meta';
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const REPORT = '/pentaho/plugin/studio-reporting/api';
const col = (id: string, name: string, dataType: string, more: Record<string, unknown> = {}) =>
  ({ id, name, category: 'cat', dataType, aggregations: dataType === 'NUMERIC' ? ['SUM'] : [], defaultAggregation: dataType === 'NUMERIC' ? 'SUM' : 'NONE', ...more });
const MODEL = {
  domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '',
  categories: [{ id: 'cat', name: 'Claims', columns: [
    col('REGION', 'Region', 'STRING', { description: 'Where the claim was made' }),
    col('PAID', 'Paid', 'NUMERIC'),
    col('BILLED', 'Billed', 'NUMERIC'),
  ] }],
};

test('Quick’s calculated column: the assistant writes, Use fills the box, a refused one can’t be used, Undo takes it back', async ({ page }) => {
  const server = await mockServer(page);
  const asked: Record<string, unknown>[] = [];
  server.handlers.push(
    on('GET', `${DESIGNER}/assistant/status`, (route) => json(route, { available: true, enabled: true, providerReady: true, canUse: true, admin: false })),
    on('POST', `${DESIGNER}/assistant/quick-formula`, (route) => {
      const body = route.request().postDataJSON() as Record<string, unknown>;
      asked.push(body);
      return body.mode === 'fix'
        ? json(route, { answer: { action: 'unfixed', formula: '[PAID] / [NOSUCH]', explanation: 'x', error: { message: 'Unknown field [NOSUCH]' } } })
        : json(route, { answer: { action: 'formula', formula: '[PAID] / [BILLED]', explanation: 'What was paid, as a share of what was billed.' } });
    }),
    on('GET', `${REPORT}/formula/functions`, (route) => json(route, [])),
    on('POST', `${REPORT}/formula/validate`, (route) => {
      const f = String((route.request().postDataJSON() as { formula: string }).formula);
      return json(route, f.includes('[') && !f.includes('(') ? { ok: true } : { ok: false, message: 'Syntax error at the end of the formula', column: f.length });
    }),
    on('GET', `${META}/models`, (route) => json(route, [{ domain: 'claims.xmi', model: 'BV_CLAIMS', name: 'Claims', description: '' }])),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('GET', '/pentaho/plugin/studio-reporting/api/sources', (route) => json(route, { approved: { sql: [], olap: [] }, author: false, admin: false })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: false })),
    // the rows: none needed, the column headings are enough
    on('POST', `${META}/query`, (route) => json(route, { columns: [], rows: [], truncated: false })),
    on('POST', `${REPORT}/formula/calc`, (route) => json(route, { columns: [], values: [], errors: {} })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=report&domain=claims.xmi&model=BV_CLAIMS`);
  await page.getByRole('button', { name: 'Add calculated column' }).click();
  const dialog = page.getByRole('dialog', { name: 'Add calculated column' });
  const assistant = dialog.getByRole('region', { name: 'Formula assistant' });
  const box = dialog.locator('textarea');

  // a formula that fails: Fix is offered, and a proposal the engine refused can't be used
  await box.fill('[PAID] / (');
  await assistant.getByRole('button', { name: 'Fix it' }).click();
  await expect(assistant.getByRole('alert')).toHaveText('The report engine refused this formula: Unknown field [NOSUCH]');
  await expect(assistant.getByRole('button', { name: 'Use this formula' })).toHaveCount(0);
  await expect(box).toHaveValue('[PAID] / (');

  await assistant.getByRole('textbox').fill('share of the billed amount that was paid');
  await assistant.getByRole('button', { name: 'Write' }).click();
  await expect(assistant).toContainText('What was paid, as a share of what was billed.');
  await expect(assistant).toContainText('Nothing changes until you add or save the column');
  await assistant.getByRole('button', { name: 'Use this formula' }).click();
  await expect(box).toHaveValue('[PAID] / [BILLED]');

  // names and words only: the model's fields with their labels and descriptions, never values
  const sent = asked[1]!;
  expect(Object.keys(sent).sort()).toEqual(['fields', 'formula', 'language', 'mode', 'request']);
  expect(sent.language).toBe(LOCALE);
  expect(sent.fields).toEqual([
    { name: 'REGION', label: 'Region', from: 'model', type: 'STRING', description: 'Where the claim was made' },
    { name: 'PAID', label: 'Paid', from: 'model', type: 'NUMERIC' },
    { name: 'BILLED', label: 'Billed', from: 'model', type: 'NUMERIC' },
  ]);

  // nothing changed in the report until the column is added; Undo takes it back
  await dialog.getByLabel('Column name').fill('Paid share');
  await dialog.getByRole('button', { name: 'Add column' }).click();
  await expect(dialog).toHaveCount(0);
  const report = page.getByRole('main');
  await expect(report.getByText('Paid share').first()).toBeVisible();
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect(report.getByText('Paid share')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Redo' })).toBeEnabled();
});
