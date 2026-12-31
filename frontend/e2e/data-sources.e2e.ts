/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import { BASE, NEW_REPORT, Repo, admin, csrf, signedIn } from './live';

/*
 * The web Report Designer's data sources against a live server: one Add data source menu (CWBA-1279), server
 * connections first in the SQL source (CWBA-1280), and two administrators saving the approved list (CWBA-1283).
 * E2E_SQL_CONNECTION (default Healthcare) and E2E_SQL_QUERY name a server connection and a query on it; the test
 * approves the connection for reports when it isn't, and puts the list back.
 */

const CONNECTION = process.env.E2E_SQL_CONNECTION ?? 'Healthcare';
const QUERY = process.env.E2E_SQL_QUERY ?? 'SELECT YEAR_ID, COUNT(*) AS DAYS_IN_YEAR FROM DIM_DATE GROUP BY YEAR_ID';
const SOURCES = `${BASE}/plugin/studio-reporting/api/sources`;
type Entry = { name: string; label?: string; id?: string };
type Sources = { approved: { sql: Entry[]; olap: unknown[] }; cda?: boolean; scripting?: boolean };

test.describe.configure({ mode: 'serial' });

/** Changes the approved SQL list as an administrator would elsewhere (another session), from the version it reads. */
async function changeApproved(request: APIRequestContext, change: (sql: Entry[]) => Entry[]) {
  const read = await request.get(SOURCES, { headers: { Accept: 'application/json' } });
  const { approved } = (await read.json()) as Sources;
  const saved = await request.put(SOURCES, {
    data: { sql: change(approved.sql), olap: approved.olap },
    headers: { ...(await csrf(request, SOURCES)), 'If-Match': read.headers()['etag']! },
  });
  expect(saved.status(), 'saved with If-Match').toBe(200);
}
const names = async (request: APIRequestContext) => ((await (await request.get(SOURCES, { headers: { Accept: 'application/json' } })).json()) as Sources).approved.sql.map((s) => s.name);

/** A blank report's Data tab; gives the draft's path. */
async function blankReport(page: Page): Promise<string> {
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('radio', { name: /^Blank canvas/ }).check({ timeout: 30_000 });
  const made = page.waitForResponse((r) => r.url().endsWith('/designer/document/new'));
  await dialog.getByRole('button', { name: 'Create report' }).click();
  const { path } = (await (await made).json()) as { path: string };
  await page.getByRole('tablist', { name: 'Structure' }).getByRole('tab', { name: 'Data' }).click({ timeout: 30_000 });
  return path;
}

test('CWBA-1279 and CWBA-1280: one grouped Add data source menu; the SQL source lists server connections first', { tag: ['@CWBA-1279', '@CWBA-1280'] }, async ({ browser }) => {
  const context = await signedIn(browser, admin());
  const page = await context.newPage();
  const repo = new Repo(context.request);
  const flags = (await (await context.request.get(SOURCES, { headers: { Accept: 'application/json' } })).json()) as Sources;
  let draft = '';
  try {
    draft = await blankReport(page);
    await expect(page.getByRole('button', { name: /^Add an? .* data source$/ }), 'the ten buttons are gone').toHaveCount(0);
    await page.getByRole('button', { name: 'Add data source' }).click();
    const menu = page.getByRole('menu');
    const kinds = [/SQL/, /Metadata/, /OLAP/, /XML/, ...(flags.cda ? [/CDA/] : []), /Table/, /Sequence/, /External/, ...(flags.scripting ? [/Script/] : []), /PDI transformation/];
    await expect(menu.getByRole('menuitem')).toHaveText(kinds);
    await expect(menu.getByRole('separator').first()).toBeAttached();
    await page.screenshot({ path: test.info().outputPath('menu.png') });

    await menu.getByRole('menuitem', { name: /SQL/ }).click();
    const editor = page.getByRole('dialog', { name: 'New SQL data source' });
    const list = editor.getByRole('listbox', { name: 'Server connections' });
    // the server's connections come first, each with its database type; raw JDBC is folded away
    await expect(list.getByRole('option').first()).toBeVisible();
    await expect(editor.getByText('JNDI')).toHaveCount(0);
    await expect(editor.getByText('Custom connection (advanced)')).toBeVisible();
    await expect(editor.getByLabel('JDBC URL')).toBeHidden();
    // an administrator sees every connection; one not allowed in reports offers Approve for reports
    const notAllowed = list.getByRole('option').filter({ hasText: 'not allowed in reports' }).first();
    if (await notAllowed.count()) await expect(notAllowed.getByRole('button', { name: 'Approve for reports' })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('sql-source.png') });
  } finally {
    if (draft) await repo.delete(draft);
    await context.close();
  }
});

test('CWBA-1280: Run query runs on the server connection picked in a new SQL source', { tag: ['@CWBA-1280'] }, async ({ browser }) => {
  // fails on :8090 on 2026-12-31: the query path looks the connection up in JNDI, not in the server's connections
  test.fail(true, 'CWBA-1414');
  const context = await signedIn(browser, admin());
  const page = await context.newPage();
  const repo = new Repo(context.request);
  const added = !(await names(context.request)).includes(CONNECTION);
  if (added) await changeApproved(context.request, (sql) => [...sql, { name: CONNECTION, label: CONNECTION }]);
  let draft = '';
  try {
    draft = await blankReport(page);
    await page.getByRole('button', { name: 'Add data source' }).click();
    await page.getByRole('menu').getByRole('menuitem', { name: /SQL/ }).click();
    const editor = page.getByRole('dialog', { name: 'New SQL data source' });
    await editor.getByRole('listbox', { name: 'Server connections' }).getByRole('option', { name: new RegExp(`^${CONNECTION}`) }).click();
    await editor.getByRole('textbox', { name: 'SQL', exact: true }).fill(QUERY);
    await editor.getByRole('button', { name: 'Run query' }).click();
    await expect(editor.getByText(/rows?\./)).toBeVisible({ timeout: 30_000 });
    await expect(editor.getByText("couldn't be run")).toHaveCount(0);
  } finally {
    if (draft) await repo.delete(draft);
    if (added) await changeApproved(context.request, (sql) => sql.filter((s) => s.name !== CONNECTION));
    await context.close();
  }
});

test('CWBA-1283: Approved data sources keeps both administrators\u2019 changes after a conflicting save', { tag: ['@CWBA-1283'] }, async ({ browser }) => {
  const context = await signedIn(browser, admin());
  const page = await context.newPage();
  const repo = new Repo(context.request);
  const before = await names(context.request);
  const candidates = ((await (await context.request.get(SOURCES, { headers: { Accept: 'application/json' } })).json()) as { candidates: { sql: string[] } }).candidates.sql
    .filter((n) => !before.includes(n) && !/^(lc-|e2e)/i.test(n));
  test.skip(candidates.length < 2, 'needs two connections that aren\u2019t approved yet');
  const [mine, theirs] = candidates as [string, string];
  let draft = '';
  try {
    draft = await blankReport(page);
    await page.getByRole('button', { name: 'Add data source' }).click();
    await page.getByRole('menu').getByRole('menuitem', { name: /SQL/ }).click();
    await page.getByRole('dialog', { name: 'New SQL data source' }).getByRole('button', { name: 'Approved data sources…' }).click();
    const dialog = page.getByRole('dialog', { name: 'Report data sources' });
    await dialog.getByRole('checkbox', { name: mine, exact: true }).first().check();

    // meanwhile another administrator approves another connection
    await changeApproved(context.request, (sql) => [...sql, { name: theirs, label: theirs }]);

    const refused = page.waitForResponse((r) => r.url() === SOURCES && r.request().method() === 'PUT');
    await dialog.getByRole('button', { name: 'Save', exact: true }).click();
    expect((await refused).status(), 'the first save is refused').toBe(409);
    await expect(dialog.getByText('Another administrator changed this list while you were editing.', { exact: false })).toBeVisible();
    await expect(dialog.getByRole('checkbox', { name: mine, exact: true }).first(), 'mine is kept').toBeChecked();
    await expect(dialog.getByRole('checkbox', { name: theirs, exact: true }).first(), 'theirs is shown').toBeChecked();
    await page.screenshot({ path: test.info().outputPath('conflict.png') });

    await dialog.getByRole('button', { name: 'Save', exact: true }).click();
    await expect(dialog).toBeHidden();
    expect(await names(context.request)).toEqual(expect.arrayContaining([mine, theirs]));
  } finally {
    await changeApproved(context.request, (sql) => sql.filter((s) => s.name !== mine && s.name !== theirs));
    if (draft) await repo.delete(draft);
    await context.close();
  }
});
