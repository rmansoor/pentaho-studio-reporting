/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type BrowserContext } from '@playwright/test';
import { BASE, Repo, admin, canvasRows, csrf, designerFor, newQuickReport, saveNew, signedIn } from './live';

/*
 * How numbers and headings of a Quick report show on screen and in print, against a live server with the Meridian
 * Health sample (healthcare.xmi). The test makes its own copy of that model, e2e-lc-r-formats.xmi, with:
 *   German names for Lab Category, Lab Test and Result Value (CWBA-518);
 *   the mask "#,###.##" on Result Value (CWBA-1040) and "0" on Encounter ID (CWBA-1051);
 *   Reference High read as a DOUBLE, CAST(REF_HIGH AS DOUBLE) (CWBA-1057).
 * Printed output is the platform viewer's HTML, which formats as PDF does. Everything is removed at the end.
 */

const DOMAIN = 'e2e-lc-r-formats.xmi';
const FOLDER = '/public/e2e-lc-r-formats';
const MODEL = /^Lab Results/;
const GERMAN: Record<string, string> = { 'Lab Category': 'Laborbereich', 'Lab Test': 'Labortest', 'Result Value': 'Ergebniswert' };

let context: BrowserContext;
let repo: Repo;
const domainUrl = (id: string) => `${BASE}/plugin/data-access/api/datasource/metadata/domain/${encodeURIComponent(id)}`;

/** healthcare.xmi with the changes above. The XMI is one line of CWM descriptions. */
function variant(xmi: string): string {
  let n = 0;
  const id = () => `e2eR${++n}`;
  const named = (name: string) => new RegExp(`<CWM:Description body="${name}" language="en_US" name="name" type="LocString" xmi\\.id="[^"]+"><CWM:Description\\.modelElement>(.*?)</CWM:Description\\.modelElement></CWM:Description>`, 'g');
  for (const [en, de] of Object.entries(GERMAN)) {
    xmi = xmi.replace(named(en), (all, element: string) =>
      `${all}<CWM:Description body="${de}" language="de" name="name" type="LocString" xmi.id="${id()}"><CWM:Description.modelElement>${element}</CWM:Description.modelElement></CWM:Description>`);
  }
  const masks: string[] = [];
  for (const [field, mask] of [['Result Value', '#,###.##'], ['Encounter ID', '0']] as const) {
    for (const m of xmi.matchAll(named(field))) {
      masks.push(`<CWM:Description body="${mask}" name="mask" type="String" xmi.id="${id()}"><CWM:Description.modelElement>${m[1]}</CWM:Description.modelElement></CWM:Description>`);
    }
  }
  const locale = `<CWM:Parameter name="de" xmi.id="${id()}"><CWM:ModelElement.taggedValue><CWM:TaggedValue tag="LOCALE_IS_DEFAULT" value="N" xmi.id="${id()}"/><CWM:TaggedValue tag="LOCALE_ORDER" value="2" xmi.id="${id()}"/><CWM:TaggedValue tag="LOCALE_DESCRIPTION" value="Deutsch" xmi.id="${id()}"/></CWM:ModelElement.taggedValue></CWM:Parameter>`;
  xmi = xmi.replace('<XMI.content>', `<XMI.content>${masks.join('')}`);
  const at = xmi.indexOf('</CWM:Parameter>', xmi.indexOf('<CWM:Parameter name="en_US"')) + '</CWM:Parameter>'.length;
  xmi = xmi.slice(0, at) + locale + xmi.slice(at);
  // the physical REF_HIGH column, as a floating-point expression
  return xmi.replace(/<CWM:Description body="REF_HIGH" name="formula" type="String" xmi\.id="([^"]+)"><CWM:Description\.modelElement><CWMRDB:Column xmi\.idref="([^"]+)"\/><\/CWM:Description\.modelElement><\/CWM:Description>/,
    (_all, did: string, col: string) => `<CWM:Description body="CAST(REF_HIGH AS DOUBLE)" name="formula" type="String" xmi.id="${did}"><CWM:Description.modelElement><CWMRDB:Column xmi.idref="${col}"/></CWM:Description.modelElement></CWM:Description>`
      + `<CWM:Description body="Y" name="exact" type="Boolean" xmi.id="${id()}"><CWM:Description.modelElement><CWMRDB:Column xmi.idref="${col}"/></CWM:Description.modelElement></CWM:Description>`);
}

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  context = await signedIn(browser, admin(), { locale: 'en-US' });
  repo = new Repo(context.request);
  const source = await context.request.get(domainUrl('healthcare.xmi'));
  test.skip(!source.ok(), 'needs the Meridian Health sample model healthcare.xmi');
  const url = domainUrl(DOMAIN);
  const imported = await context.request.put(url, {
    headers: await csrf(context.request, url),
    multipart: { metadataFile: { name: DOMAIN, mimeType: 'text/xml', buffer: Buffer.from(variant(await source.text())) }, overwrite: 'true' },
  });
  expect(imported.ok(), `import ${DOMAIN}: ${imported.status()}`).toBe(true);
  await repo.folder(FOLDER);
});

test.afterAll(async () => {
  if (!repo) return;
  await repo.delete(FOLDER);
  const url = domainUrl(DOMAIN);
  await context.request.delete(url, { headers: await csrf(context.request, url) });
  await context.close();
});

const testData = new RegExp(`Lab Results.*${DOMAIN.replace('.xmi', '')}|${DOMAIN.replace('.xmi', '')}.*Lab Results`);
/** The table cells of the viewer's HTML output, row by row, without the empty cells at a row's end. */
const htmlRows = (html: string) => [...html.matchAll(/<tr[^>]*>(.*?)<\/tr>/gs)].map((r) => [...r[1]!.matchAll(/<t[dh][^>]*>(.*?)<\/t[dh]>/gs)].map((c) => c[1]!.replace(/<[^>]+>/g, '').replace(/&nbsp;/g, ' ').trim()).filter((c, i, all) => c !== '' || all.slice(i).some((x) => x !== '')));

test('CWBA-1276 and CWBA-1050: a year without a format shows 2022; a decimal column prints without a currency sign', { tag: ['@CWBA-1276', '@CWBA-1050'] }, async () => {
  const page = await context.newPage();
  let draft = '';
  try {
    // the original sample model: its Year and Reference Low have no format
    draft = await newQuickReport(page, /^Lab Results(?!.*e2e)/, ['Lab Test', 'Year', 'Reference Low']);
    const rows = await canvasRows(page);
    const year = rows[0]!.indexOf('Year');
    expect(rows.slice(1, 6).map((r) => r[year]), 'no thousands separator').toEqual(expect.arrayContaining([expect.stringMatching(/^\d{4}$/)]));
    await page.getByRole('columnheader', { name: 'Year' }).first().click();
    await page.getByRole('tab', { name: 'Format' }).click();
    await expect(page.getByText('Number (0)')).toBeVisible();
    await saveNew(page, FOLDER, 'e2e-year-and-decimals.prpt');
    const printed = htmlRows((await repo.run(`${FOLDER}/e2e-year-and-decimals.prpt`, 'table/html;page-mode=stream')).toString());
    const cells = printed.flat();
    expect(cells.some((c) => /^20\d\d$/.test(c)), 'the year prints as 2022').toBe(true);
    expect(cells.some((c) => /^20,\d\d\d$/.test(c)), 'and never as 2,022').toBe(false);
    expect(cells.some((c) => /^\d+\.\d\d$/.test(c)), 'Reference Low prints its decimals').toBe(true);
    expect(cells.some((c) => c.includes('$')), 'no currency sign (CWBA-1050)').toBe(false);
  } finally {
    if (draft) await repo.delete(draft);
    await page.close();
  }
});

test('CWBA-1040, CWBA-1051 and CWBA-1057: Quick and print agree on optional decimals, a "0" mask and floating-point values', { tag: ['@CWBA-1040', '@CWBA-1051', '@CWBA-1057'] }, async () => {
  const page = await context.newPage();
  try {
    await newQuickReport(page, testData, ['Lab Test', 'Encounter ID', 'Result Value']);
    const rows = await canvasRows(page);
    const [, id, value] = [0, 1, 2];
    const body = rows.slice(1);
    expect(body.some((r) => /^\d{4,}$/.test(r[id]!)), 'an id over 999 with the mask "0" shows as 1003').toBe(true);
    expect(body.some((r) => /,/.test(r[id]!)), 'never as 1,003').toBe(false);
    expect(body.every((r) => !/\.\d0$/.test(r[value]!) && !/\.00$/.test(r[value]!)), '"#,###.##": decimals only where the value has them').toBe(true);
    await saveNew(page, FOLDER, 'e2e-masks.prpt');
    const printed = htmlRows((await repo.run(`${FOLDER}/e2e-masks.prpt`, 'table/html;page-mode=stream')).toString()).filter((r) => r.length === 3);
    const shown = new Map(body.map((r) => [r[id], r[value]]));
    const both = printed.filter((r) => shown.has(r[1]));
    expect(both.length, 'rows found in both').toBeGreaterThan(5);
    for (const r of both.slice(0, 20)) expect(r[2], `Result Value of ${r[1]}`).toBe(shown.get(r[1]));

    // floating point: Reference High is a DOUBLE here (1.3, 17.5); print keeps its decimals (CWBA-1057)
    await newQuickReport(page, testData, ['Lab Test', 'Reference High']);
    await saveNew(page, FOLDER, 'e2e-double.prpt');
    const doubles = htmlRows((await repo.run(`${FOLDER}/e2e-double.prpt`, 'table/html;page-mode=stream')).toString()).map((r) => r[1] ?? '');
    expect(doubles.some((v) => /^\d+\.\d$/.test(v)), 'a value like 1.3 prints as 1.3, not 1').toBe(true);
  } finally {
    await page.close();
  }
});

test('CWBA-518: headings from the model follow the reader\u2019s language in the viewer', { tag: ['@CWBA-518'] }, async ({ browser }) => {
  const page = await context.newPage();
  try {
    await newQuickReport(page, testData, Object.keys(GERMAN));
    await saveNew(page, FOLDER, 'e2e-headings.prpt');
    const path = `${FOLDER}/e2e-headings.prpt`;
    const heads = async (language: string) => htmlRows((await repo.run(path, 'table/html;page-mode=stream', language)).toString()).find((r) => r.length === 3)!;
    expect(await heads('en-US')).toEqual(Object.keys(GERMAN));
    expect(await heads('de-DE')).toEqual(Object.values(GERMAN));
  } finally {
    await page.close();
  }

});

test('CWBA-518: and in the Quick editor', { tag: ['@CWBA-518'] }, async ({ browser }) => {
  test.fail(true, 'CWBA-1413: Quick keeps the stored English headings for a German reader');
  const german = await signedIn(browser, admin(), { locale: 'de-DE' });
  try {
    const editor = await german.newPage();
    await editor.goto(designerFor(`${FOLDER}/e2e-headings.prpt`));
    await expect(editor.getByRole('main').locator('table').first()).toBeVisible({ timeout: 60_000 });
    expect((await canvasRows(editor))[0]).toEqual(Object.values(GERMAN));
  } finally {
    await german.close();
  }
});
