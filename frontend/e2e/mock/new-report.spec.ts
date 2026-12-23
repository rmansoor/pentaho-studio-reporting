import { expect, test } from '@playwright/test';
import { NEW_REPORT, json, mockServer, on } from './harness';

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
      // cube-only data isn't offered to a report
      { id: 'd2', name: 'Sales cube', published: { catalogName: 'Lake' } },
    ] })),
  );
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  const picker = dialog.getByRole('region', { name: 'Data' });
  await expect(picker.getByRole('option', { name: /Paid claims/ })).toBeVisible();
  await expect(picker).not.toContainText('Sales cube');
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
