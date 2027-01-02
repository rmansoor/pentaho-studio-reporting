/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { companyBrandName } from './companyBrand';

const answer = (status: number, body?: unknown) =>
  vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(body === undefined ? null : JSON.stringify(body), { status }));

afterEach(() => vi.restoreAllMocks());

// CWBA-1493: the title band offers "Company logo" only when the server has a published brand (GET /api/helix/brand)
describe('companyBrandName', () => {
  it('is the published brand’s name', async () => {
    const f = answer(200, { isDefault: false, name: ' Acme Analytics ', shortName: 'Acme' });
    expect(await companyBrandName()).toBe('Acme Analytics');
    expect(String(f.mock.calls[0][0])).toMatch(/\/api\/helix\/brand$/);
  });

  it.each([
    ['the Helix default', 200, { isDefault: true, name: 'Helix' }],
    ['no name', 200, { isDefault: false, name: '  ' }],
    ['an error', 500, undefined],
    ['not JSON', 200, 'oops'],
  ])('is null for %s', async (_, status, body) => {
    answer(status as number, body);
    expect(await companyBrandName()).toBeNull();
  });

  it('is null when the call fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('offline'));
    expect(await companyBrandName()).toBeNull();
  });
});
