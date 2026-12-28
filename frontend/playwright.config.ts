/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { defineConfig } from '@playwright/test';

/**
 * Accessibility check against a running Pentaho server with the studio-reporting plugin deployed (CWBA-750):
 *   npm run test:e2e
 * PENTAHO_URL (default http://localhost:8090/pentaho), PENTAHO_USER / PENTAHO_PASSWORD (default admin/password).
 * Uses the installed Chrome, so no browser download is needed. Files are e2e/*.e2e.ts, so vitest doesn't pick them up.
 */
export default defineConfig({
  testDir: 'e2e',
  testMatch: '**/*.e2e.ts',
  timeout: 120_000,
  retries: 0,
  reporter: 'list',
  use: { channel: 'chrome', headless: true, viewport: { width: 1440, height: 1000 } },
});
