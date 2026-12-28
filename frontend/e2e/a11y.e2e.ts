/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

/**
 * Accessibility (CWBA-750): axe's WCAG 2.0–2.2 A and AA rules on the start page (choose a model) and the report designer. Fails on serious and critical findings;
 * the rest are printed. PENTAHO_URL, PENTAHO_USER and PENTAHO_PASSWORD say which server (see playwright.config.ts).
 */
const BASE = process.env.PENTAHO_URL ?? 'http://localhost:8090/pentaho';
const USER = process.env.PENTAHO_USER ?? 'admin';
const PASSWORD = process.env.PENTAHO_PASSWORD ?? 'password';
const START = process.env.STUDIO_APP_URL ?? `${BASE}/content/studio-reporting/resources/web/index.html`;

/** Signs in with the login form's own post, which works for the classic and the Helix login page alike. */
async function login(page: Page) {
  const r = await page.request.post(`${BASE}/j_spring_security_check`, { form: { j_username: USER, j_password: PASSWORD }, maxRedirects: 0 });
  expect(r.headers().location ?? '', 'login').not.toContain('login_error');
}

async function axe(page: Page, where: string) {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const line = (v: (typeof violations)[number]) => `${v.impact} ${v.id}: ${v.nodes.map((n) => `${n.target.join(' ')} ${n.html.slice(0, 100)}`).join(', ')}`;
  const minor = violations.filter((v) => v.impact !== 'serious' && v.impact !== 'critical');
  if (minor.length) console.log(`axe on ${where}, not failing:\n  ${minor.map(line).join('\n  ')}`);
  expect(violations.filter((v) => v.impact === 'serious' || v.impact === 'critical').map(line), `axe on ${where}`).toEqual([]);
}

test('axe finds nothing serious on the start page and in the designer', async ({ page }) => {
  await login(page);
  await page.goto(START);
  await expect(page.getByRole('heading', { name: 'New report' })).toBeVisible({ timeout: 30_000 });
  await axe(page, 'the start page');

  // The first model on the list (after the query and data-source buttons) opens the designer.
  await page.locator('h1 ~ div').nth(1).getByRole('button').first().click();
  await expect(page.getByRole('heading', { name: 'New report' })).toHaveCount(0, { timeout: 30_000 });
  await page.waitForLoadState('networkidle');
  await axe(page, 'the designer');
});
