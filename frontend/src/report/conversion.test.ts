/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { changedSinceNote, convertedAddress, newReportAddress, opening, wantsOriginal } from './conversion';

/** RD-14.5 (CWBA-385): opening a converted Quick report leads to its .prpt. */
describe('opening a converted Quick report', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  const answer = (body: unknown, status = 200) => vi.fn(async () => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }));

  it('goes to the converted report, keeping the prompt values in the address', async () => {
    const fetch = answer({ target: '/home/suzy/Sales.prpt' });
    vi.stubGlobal('fetch', fetch);
    const to = await convertedAddress('/home/suzy/Sales.xtable', '', '#f_region=East');
    expect(to).toMatch(/reporting\.new\?type=designer&path=%2Fhome%2Fsuzy%2FSales\.prpt#f_region=East$/);
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toContain('/quick-report/migration/target?path=%2Fhome%2Fsuzy%2FSales.xtable');
  });

  it('opens the Quick report when it was not converted, the server can\'t say, or the address asks for it', async () => {
    vi.stubGlobal('fetch', answer({ target: null }));
    expect(await convertedAddress('/home/suzy/Sales.xtable', '', '')).toBeNull();
    vi.stubGlobal('fetch', answer({ error: 'down' }, 500));
    expect(await convertedAddress('/home/suzy/Sales.xtable', '', '')).toBeNull();
    const fetch = answer({ target: '/home/suzy/Sales.prpt' });
    vi.stubGlobal('fetch', fetch);
    expect(await convertedAddress('/home/suzy/Sales.xtable', '?original=true', '')).toBeNull();
    expect(await convertedAddress('/home/suzy/Sales.xview', '', '')).toBeNull();
    expect(await convertedAddress(null, '', '')).toBeNull();
    expect(fetch).not.toHaveBeenCalled();
    expect(wantsOriginal('?original=true')).toBe(true);
    expect(wantsOriginal('?original=1')).toBe(false);
  });

  it('opens a Quick report edited after it was converted as itself, with a note', async () => {
    vi.stubGlobal('fetch', answer({ target: null, changedSince: '/home/suzy/Sales.prpt' }));
    expect(await opening('/home/suzy/Sales.xtable', '', '')).toEqual({ to: null, changedSince: '/home/suzy/Sales.prpt' });
    expect(changedSinceNote('/home/suzy/Sales.prpt')).toBe('This Quick report changed since it was converted to Sales.prpt; convert it again to update the report.');
    vi.stubGlobal('fetch', answer({ target: '/home/suzy/Sales.prpt' }));
    expect((await opening('/home/suzy/Sales.xtable', '', '')).changedSince).toBeNull();
  });
});

/** CWBA-386: once Quick reports are .prpt files, a new report starts in the one editor; no new .xtable is made. */
describe('a new report', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });
  const answer = (body: unknown, status = 200) => vi.fn(async () => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }));

  it('goes to the one editor\'s New report dialog, keeping the model the address asks for', async () => {
    const fetch = answer({ enabled: true });
    vi.stubGlobal('fetch', fetch);
    const to = await newReportAddress('?type=report&domain=claims.xmi&model=BV_CLAIMS', '');
    const url = new URL(to!, 'http://x');
    expect(url.pathname).toMatch(/\/api\/repos\/studio-reporting\/reporting\.new$/);
    expect(url.searchParams.get('type')).toBe('designer');
    expect(url.searchParams.has('new')).toBe(true);
    expect(url.searchParams.get('domain')).toBe('claims.xmi');
    expect(url.searchParams.get('model')).toBe('BV_CLAIMS');
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toContain('/quick/enabled');
    expect(new URL((await newReportAddress('', '#/new?domain=a.xmi&model=M'))!, 'http://x').searchParams.get('model')).toBe('M');
    expect(new URL((await newReportAddress('?type=report', ''))!, 'http://x').searchParams.has('model')).toBe(false);
  });

  it('starts a Quick report as before when the setting is off or the server can\'t say', async () => {
    vi.stubGlobal('fetch', answer({ enabled: false }));
    expect(await newReportAddress('?type=report', '')).toBeNull();
    vi.stubGlobal('fetch', answer({ error: 'down' }, 500));
    expect(await newReportAddress('?type=report', '')).toBeNull();
  });
});
