/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';
import { ORIGIN, json, mockServer, on } from './harness';
import { md } from '../../src/designer/charts.fixture';

/*
 * CWBA-1413: a Quick report's column heading that follows the model (the engine's metadata attributes, set by Quick)
 * showed the author's English on the canvas for a German reader, while the report shows the model's German name when it
 * runs. The canvas now shows what the report shows: the field's name from the report's model, which the server gives in
 * the reader's language.
 */
const DESIGNER = '/pentaho/plugin/studio-reporting/api/designer';
const PATH = '/public/Labs.prpt';
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const WIZARD = 'http://reporting.pentaho.org/namespaces/engine/attributes/wizard';
const el = (id: string, type: string, more: Record<string, unknown> = {}) => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const follows = el('r.0.0', 'label', { attributes: { [CORE]: { value: 'Lab Category' }, [WIZARD]: { 'label-for': 'LC_CATEGORY', 'allow-metadata-attributes': 'true' } } });
const typed = el('r.0.1', 'label', { attributes: { [CORE]: { value: 'My results' } } });
const META = '/pentaho/plugin/studio-reporting/api/meta';
// the report's Metadata query, as Quick writes it
const MQL = '<mql><domain_id>meridian.xmi</domain_id><model_id>MODEL_1</model_id><selections><selection><view>LAB</view><column>LC_CATEGORY</column></selection></selections></mql>';
const source = { id: 's0', class: 'x', label: 'Metadata', queries: ['Main'], editable: true,
  mql: { domain: 'meridian.xmi', texts: { Main: MQL }, builder: { Main: null }, scripts: {}, globalScript: null } };
const col = (id: string, name: string) => ({ id, name, category: 'LAB', dataType: 'STRING', aggregations: [], defaultAggregation: 'NONE' });
// the model as the server gives it to a German reader
const MODEL = { domain: 'meridian.xmi', model: 'MODEL_1', name: 'Labor', description: '',
  categories: [{ id: 'LAB', name: 'Labor', columns: [col('LC_CATEGORY', 'Laborbereich'), col('LC_RESULTS', 'Laborwerte')] }] };
const doc = {
  version: 1, path: PATH, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: el('r', 'master-report', { name: 'Labs', query: 'Main', dataSources: [source], children: [el('r.0', 'report-header', { children: [follows, typed] })] }),
};
const layout = {
  bands: { 'r.0': { height: 20 } },
  elements: { 'r.0.0': { band: 'r.0', x: 0, y: 0, width: 120, height: 14 }, 'r.0.1': { band: 'r.0', x: 130, y: 0, width: 120, height: 14 } },
};

test('a heading that follows the model shows the reader\'s language on the canvas, as the report does', async ({ page }) => {
  const server = await mockServer(page);
  server.handlers.push(
    on('GET', `${DESIGNER}/document`, (route) => json(route, doc)),
    on('GET', `${DESIGNER}/metadata`, (route) => json(route, md)),
    on('GET', `${DESIGNER}/layout`, (route) => json(route, layout)),
    on('POST', `${DESIGNER}/layout`, (route) => json(route, layout)),
    on('GET', `${DESIGNER}/fields`, (route) => json(route, { fields: [], notes: [] })),
    on('GET', `${META}/model`, (route) => json(route, MODEL)),
    on('GET', `${DESIGNER}/quick/enabled`, (route) => json(route, { enabled: true })),
  );
  await page.goto(`${ORIGIN}/pentaho/content/studio-reporting/resources/web/index.html?type=designer&path=${encodeURIComponent(PATH)}`);
  await expect(page.locator('[data-element="r.0.0"]')).toHaveText('Laborbereich');
  // a heading the author typed stays as typed
  await expect(page.locator('[data-element="r.0.1"]')).toHaveText('My results');
});
