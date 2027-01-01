/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { setLanguage } from '@studio/common/lib/i18n';

const sent: { url: string; body: Record<string, unknown> }[] = [];
vi.mock('./designerApi', () => ({
  DESIGNER_API: '/api/designer',
  sendJson: (_method: string, url: string, body: Record<string, unknown>) => {
    sent.push({ url, body });
    return Promise.resolve({ answer: { action: 'ask', question: '?' } });
  },
}));

const { assistantApi } = await import('./assistantApi');

describe('report assistants send the console language (CWBA-1415)', () => {
  afterEach(() => {
    sent.length = 0;
    setLanguage('en-US');
  });

  it('every request that asks the model carries the UI locale', async () => {
    setLanguage('en-US');
    await assistantApi.formula('explain', '/home/a.prpt', '', '=UPPER([FACILITY_NAME])');
    await assistantApi.quickFormula('write', [{ name: 'RESULT', from: 'report' }], 'how far above the reference high', '');
    await assistantApi.sql('write', '/home/a.prpt', 'd0', 'number of encounters per facility', '', null, []);
    await assistantApi.parameters('/home/a.prpt', 'a date range');
    await assistantApi.draft('monthly sales', null);
    expect(sent.map((s) => s.url.replace('/api/designer/assistant/', ''))).toEqual(['formula', 'quick-formula', 'sql', 'parameters', 'draft']);
    for (const s of sent) expect(s.body.language).toBe('en-US');
  });

  it('the SQL helper is sent the report\'s parameter names as the editor has them (CWBA-1448)', async () => {
    await assistantApi.sql('write', '/home/a.prpt', 'd0', 'sales in ${Year}', '', null, ['Year', 'Month']);
    expect(sent[0].body.parameters).toEqual(['Year', 'Month']);
  });

  it('follows the console when it changes language', async () => {
    setLanguage('de');
    await assistantApi.formula('write', '/home/a.prpt', 'Umsatz in Großbuchstaben', '');
    setLanguage('zh-CN');
    await assistantApi.sql('explain', '/home/a.prpt', 'd0', '', 'SELECT 1', null, []);
    expect(sent.map((s) => s.body.language)).toEqual(['de-Latn-DE', 'zh-CN']);
  });
});
