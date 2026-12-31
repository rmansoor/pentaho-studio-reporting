/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type APIRequestContext, type Browser, type BrowserContext, type BrowserContextOptions, type Page } from '@playwright/test';
import { existsSync } from 'node:fs';

/*
 * What the live tests share (live check 2026-12-31). They run against a real server with Studio Reporting:
 *
 *   PENTAHO_URL            default http://localhost:8090/pentaho
 *   PENTAHO_USER/PASSWORD  an administrator
 *   PENTAHO_AUTHOR_USER/PASSWORD  optional: a user with Create Content who isn't an administrator (Report Author role)
 *   PENTAHO_STATE_DIR      optional: a folder with <user>.json Playwright sessions to reuse instead of signing in
 *
 * Each user signs in at most once per run (a refused sign-in is never retried: repeated failures lock the account).
 * Everything a test makes is named e2e-…, and removed again, also when the test fails.
 */

export const BASE = process.env.PENTAHO_URL ?? 'http://localhost:8090/pentaho';
export const APP = `${BASE}/content/studio-reporting/resources/web/index.html`;
export const NEW_REPORT = `${APP}?type=designer&new`;
export const designerFor = (path: string) => `${BASE}/api/repos/studio-reporting/reporting.new?type=designer&path=${encodeURIComponent(path)}`;

export interface Account { user: string; password: string }
export const admin = (): Account => ({ user: process.env.PENTAHO_USER ?? 'admin', password: process.env.PENTAHO_PASSWORD ?? 'password' });
export const author = (): Account | null =>
  process.env.PENTAHO_AUTHOR_USER && process.env.PENTAHO_AUTHOR_PASSWORD ? { user: process.env.PENTAHO_AUTHOR_USER, password: process.env.PENTAHO_AUTHOR_PASSWORD } : null;

type State = Awaited<ReturnType<BrowserContext['storageState']>>;
const sessions = new Map<string, State>();

/** A browser context signed in as the account: a saved session, else one sign-in per run. */
export async function signedIn(browser: Browser, who: Account, options: BrowserContextOptions = {}): Promise<BrowserContext> {
  let state = sessions.get(who.user);
  const saved = process.env.PENTAHO_STATE_DIR ? `${process.env.PENTAHO_STATE_DIR}/${who.user}.json` : null;
  if (!state && saved && existsSync(saved)) {
    const context = await browser.newContext({ ...options, storageState: saved });
    state = await context.storageState();
    await context.close();
  }
  if (!state) {
    const context = await browser.newContext(options);
    const r = await context.request.post(`${BASE}/j_spring_security_check`, { form: { j_username: who.user, j_password: who.password }, maxRedirects: 0 });
    const location = r.headers().location ?? '';
    if (location.includes('login_error')) throw new Error(`Sign-in of ${who.user} was refused. Not retrying.`);
    state = await context.storageState();
    await context.close();
  }
  sessions.set(who.user, state);
  return browser.newContext({ ...options, storageState: state });
}

/** The CSRF header for a write (the server answers with none when it doesn't check). */
export async function csrf(request: APIRequestContext, url: string): Promise<Record<string, string>> {
  const target = new URL(url, BASE).href;
  const r = await request.get(`${BASE}/api/csrf/token?url=${encodeURIComponent(target)}`);
  const h = r.headers();
  return r.ok() && h['x-csrf-header'] && h['x-csrf-token'] ? { [h['x-csrf-header']]: h['x-csrf-token'] } : {};
}

const pathId = (path: string) => encodeURIComponent(path.replaceAll('/', ':'));

/** Repository and server chores, as the signed-in user of `request`. */
export class Repo {
  constructor(readonly request: APIRequestContext) {}

  async put(url: string, data?: unknown, headers: Record<string, string> = {}) {
    const r = await this.request.put(url, { data: data as never, headers: { ...headers, ...(await csrf(this.request, url)) } });
    expect(r.ok(), `PUT ${url}: ${r.status()} ${(await r.text()).slice(0, 200)}`).toBe(true);
    return r;
  }

  async idOf(path: string): Promise<string | null> {
    const r = await this.request.get(`${BASE}/api/repo/files/${pathId(path)}/properties`, { headers: { Accept: 'application/json' } });
    return r.status() === 200 ? ((await r.json()) as { id: string }).id : null;
  }

  /** Deletes a file or folder for good; nothing happens when there is none. */
  async delete(path: string) {
    const id = await this.idOf(path);
    if (id) await this.put(`${BASE}/api/repo/files/deletepermanent`, id, { 'Content-Type': 'text/plain' });
  }

  async folder(path: string) {
    await this.delete(path);
    await this.put(`${BASE}/api/repo/dirs/${pathId(path)}`);
  }

  /** Runs a saved .prpt in the platform's report viewer and gives the output. */
  async run(path: string, target: string, language = 'en-US'): Promise<Buffer> {
    const r = await this.request.get(`${BASE}/api/repos/${pathId(path)}/generatedContent?output-target=${encodeURIComponent(target)}`, { headers: { 'Accept-Language': language } });
    expect(r.ok(), `run ${path} as ${target}: ${r.status()}`).toBe(true);
    return r.body();
  }

  async createUser(name: string, password: string) {
    await this.deleteUser(name);
    await this.put(`${BASE}/api/userroledao/createUser`, { userName: name, password: `ENC:${Buffer.from(password).toString('base64')}` });
  }

  async deleteUser(name: string) {
    const r = await this.request.get(`${BASE}/api/userroledao/users`, { headers: { Accept: 'application/json' } });
    const users = [((await r.json()) as { users?: string | string[] }).users ?? []].flat();
    if (users.includes(name)) await this.put(`${BASE}/api/userroledao/deleteUsers?userNames=${encodeURIComponent(name)}`);
    await this.delete(`/home/${name}`);
  }
}

/** The New report dialog, with Quick report chosen. */
export async function quickDialog(page: Page) {
  await page.goto(NEW_REPORT);
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('radio', { name: /^Quick report/ }).check({ timeout: 30_000 });
  return dialog;
}

/** Makes a Quick report from data in the All data tab (its option text matches `data`) with these fields; gives the draft's path. */
export async function newQuickReport(page: Page, data: RegExp, fields: string[]): Promise<string> {
  const dialog = await quickDialog(page);
  await dialog.getByRole('tab', { name: 'All data' }).click();
  await dialog.getByRole('option', { name: data }).first().click();
  const group = dialog.getByRole('group', { name: 'Fields' });
  for (const f of fields) await group.getByLabel(f, { exact: true }).check();
  const made = page.waitForResponse((r) => /\/designer\/quick\/new$/.test(new URL(r.url()).pathname));
  await dialog.getByRole('button', { name: 'Create report' }).click();
  const { path } = (await (await made).json()) as { path: string };
  await expect(page.getByRole('main').locator('table').first()).toBeVisible({ timeout: 60_000 });
  return path;
}

/** The first Save of a new report: into `folder` (under Public), as `name`. */
export async function saveNew(page: Page, folder: string, name: string) {
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: /^Save/ });
  await dialog.getByText('Public').first().click();
  await dialog.getByText(folder.split('/').pop()!, { exact: true }).first().dblclick();
  await dialog.getByLabel('File name').fill(name);
  await dialog.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(dialog).toBeHidden();
}

/** The cells of the Quick canvas' table, row by row. */
export async function canvasRows(page: Page): Promise<string[][]> {
  const text = await page.getByRole('main').locator('table').first().innerText();
  return text.split('\n').map((line) => line.split('\t'));
}
