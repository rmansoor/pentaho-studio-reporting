/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { chart as P, md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1442 in the browser with a pretend server: a dataset report's fields have internal names
 * (LC_customer-review_RATING). The chart dialog shows them by their labels, keeps the names, and offers report.date and
 * system values after the report's columns.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/home/admin/Reviews.prpt';
const NS = 'http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const chart = el('r.0.0', 'legacy-chart', {
  name: 'Ratings',
  attributeExpressions: { 'http://reporting.pentaho.org/namespaces/engine/attributes/core': {
    value: { class: P('PieChartExpression'), properties: { titleText: 'Ratings' } },
  } },
  attributes: { [NS]: {
    'primary-dataset-expression': { $expression: { class: P('collectors.PieDataSetCollector'),
      properties: { valueColumn: 'LC_customer-review_RATING', seriesColumn: 'LC_customer-review_PRODUCT_NAME' } } },
  } },
});
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'Reviews', query: 'Main', dataSources: [], children: [el('r.0', 'report-header', { children: [chart] })] }),
};
const fields = [
  { name: 'report.date', type: 'java.util.Date', source: 'parameter' },
  { name: 'LC_customer-review_PRODUCT_NAME', type: 'java.lang.String', source: 'table', label: 'Product Name' },
  { name: 'LC_customer-review_RATING', type: 'java.lang.Integer', source: 'table', label: 'Rating' },
  { name: 'env::locale', type: 'java.lang.String', source: 'environment', label: 'Locale' },
];

test('the chart dialog shows fields by their labels and offers other values after the columns', async ({ page }) => {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, { bands: {}, elements: {} })),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields, notes: [] })),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  const tree = page.getByRole('tree');
  await tree.getByRole('button', { name: 'legacy-chart Ratings' }).click();
  await page.getByRole('button', { name: 'Edit chart…' }).click();
  const dialog = page.getByRole('dialog');

  // the value column: its name in the box, its label under it
  await expect(dialog.locator('input[aria-label="valueColumn"]')).toHaveValue('LC_customer-review_RATING');
  await expect(dialog.locator('span[title="Stored as LC_customer-review_RATING"]')).toHaveText('Rating');
  // the series fields: a chip by label, and choices by label with other values in their own group
  await expect(dialog.getByRole('list', { name: 'seriesColumn' })).toHaveText('Product Name');
  const add = dialog.getByRole('combobox', { name: 'Add to seriesColumn' });
  await expect(add.locator(':scope > option')).toHaveText(['Add a field…', 'Rating']);
  await expect(add.locator('optgroup[label="Other values"] > option')).toHaveText(['report.date', 'Locale']);
  await add.selectOption('LC_customer-review_RATING');
  await expect(dialog.getByRole('list', { name: 'seriesColumn' }).getByRole('listitem')).toHaveText(['Product Name', 'Rating']);
  await expect(dialog).not.toContainText('LC_customer-review_PRODUCT_NAME');
});
