/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { ReportFilter } from '@studio/common/lib/types';
import { MAX_VALUES, backLink, checkChoices, findPrompt, ignoredNote, plainValue, promptKey, readPromptHash, reportUrl, slug, writePromptHash } from './promptUrl';

const prompt = (id: string, label: string, extra: Partial<ReportFilter> = {}, p: Partial<NonNullable<ReportFilter['prompt']>> = {}): ReportFilter => ({
  id, column: `BV.${id.toUpperCase()}`, category: 'BV', caption: label, dataType: 'STRING', op: 'IN', values: [],
  ...extra,
  prompt: { label, multi: false, ...p },
});

const TERRITORY = prompt('f1', 'Territory', {}, { control: 'buttons', multi: true });
const CUSTOMER = prompt('f2', 'Customer', {}, { control: 'dropdown' });
const FROM = prompt('f3', 'Order date', { dataType: 'DATE', op: 'GTE' }, { control: 'date', validation: { min: '2003-01-01', max: '2005-12-31' } });
const QTY = prompt('f4', 'Minimum quantity', { dataType: 'NUMERIC', op: 'GTE', values: ['10'] }, { control: 'text' });
const CODE = prompt('f5', 'Code', {}, { control: 'text', validation: { pattern: '[A-Z]{3}', required: true } });
const ALL = [TERRITORY, CUSTOMER, FROM, QTY, CODE];

describe('report prompts in the address (CWBA-201)', () => {
  it('names a prompt by its label, or its id when two labels are the same', () => {
    expect(slug('Order date')).toBe('order-date');
    expect(promptKey(FROM, ALL)).toBe('order-date');
    const twin = prompt('f9', 'Territory');
    expect(promptKey(TERRITORY, [...ALL, twin])).toBe('f1');
    expect(findPrompt('territory', ALL)).toBe(TERRITORY);
    expect(findPrompt('TERRITORY', ALL)).toBe(TERRITORY);
    expect(findPrompt('f3', ALL)).toBe(FROM);
    expect(findPrompt('nope', ALL)).toBeUndefined();
  });

  it('reads values (repeated for several), with an empty value as All and other keys left alone', () => {
    const r = readPromptHash('#type=report&f.territory=EMEA&f.territory=APAC&f.order-date=2004-03-01&f.f2=&f.other=x', ALL);
    expect(r.values).toEqual({ f1: ['EMEA', 'APAC'], f3: ['2004-03-01'], f2: [] });
    expect(r.ignored).toEqual([]);
  });

  it('reduces a dashboard\'s typed values to plain ones', () => {
    expect(plainValue('[Markets].[EMEA]')).toBe('EMEA');
    expect(plainValue('[Markets].[EMEA]||Europe')).toBe('Europe');
    expect(plainValue('[Customers].[Euro+ Shopping]||Euro+ Shopping||k:141')).toBe('141');
    expect(plainValue('d:2004-03-01')).toBe('2004-03-01');
    expect(plainValue('n:12.5')).toBe('12.5');
    expect(plainValue('EMEA')).toBe('EMEA');
  });

  it('ignores tampered values with a reason, keeping the default when nothing is left', () => {
    const r = readPromptHash(`#f.order-date=2004-02-30&f.minimum-quantity=lots&f.code=abc&f.customer=A&f.customer=B&f.territory=${'x'.repeat(600)}`, ALL);
    expect(r.values).toEqual({ f2: ['A'] });
    expect(r.ignored.map((i) => `${i.prompt}: ${i.reason}`)).toEqual([
      "Order date: '2004-02-30' is not a valid date (yyyy-mm-dd)",
      "Minimum quantity: 'lots' is not a number",
      "Code: 'abc' is not in the expected form",
      'Customer: this prompt takes one value',
      'Territory: not a value this prompt takes',
    ]);
    expect(readPromptHash('#f.order-date=2002-01-01', ALL).ignored[0].reason).toMatch(/between 2003-01-01 and 2005-12-31/);
    expect(readPromptHash('#f.code=', ALL)).toEqual({ values: {}, ignored: [{ prompt: 'Code', value: 'All', reason: 'a value is required' }] });
    const many = readPromptHash(`#${Array.from({ length: MAX_VALUES + 1 }, (_, i) => `f.territory=t${i}`).join('&')}`, ALL);
    expect(many.values).toEqual({});
    expect(many.ignored[0].reason).toBe('too many values');
    expect(readPromptHash('#f.customer=%01', ALL).values).toEqual({});
  });

  it('keeps a listed prompt\'s values only when they are among its choices', async () => {
    const choices: Record<string, string[]> = { f1: ['EMEA', 'APAC', 'NA'], f2: ['Atelier graphique'] };
    const seen: string[] = [];
    const lookup = async (f: ReportFilter, v: string) => {
      seen.push(`${f.id}:${v}`);
      return (choices[f.id] ?? []).filter((c) => c.toLowerCase().includes(v.toLowerCase()));
    };
    const r = await checkChoices(readPromptHash('#f.territory=EMEA&f.territory=Mars&f.customer=atelier&f.minimum-quantity=5', ALL), ALL, lookup);
    // "atelier" only matches by search, not exactly; text prompts aren't looked up
    expect(r.values).toEqual({ f1: ['EMEA'], f4: ['5'] });
    expect(r.ignored.map((i) => i.value)).toEqual(['Mars', 'atelier']);
    expect(seen.sort()).toEqual(['f1:EMEA', 'f1:Mars', 'f2:atelier']);
    expect(ignoredNote(r.ignored)).toBe("Ignored from the address: Territory “Mars” (not one of Territory's choices); Customer “atelier” (not one of Customer's choices).");
    // a failed lookup counts as not found
    expect((await checkChoices(readPromptHash('#f.territory=EMEA', ALL), ALL, () => Promise.reject(new Error('down')))).values).toEqual({});
  });

  it('writes only what differs from the defaults, or every value for a link', () => {
    const values = { f1: ['EMEA', 'APAC'], f3: ['2004-01-01'], f4: ['10'], f2: [] };
    expect(writePromptHash('#type=report&back=x', ALL, values, { f3: ['2004-01-01'] })).toBe('#type=report&back=x&f.territory=EMEA&f.territory=APAC');
    // a saved value cleared to All
    expect(writePromptHash('', ALL, { f4: [] }, {})).toBe('#f.minimum-quantity=');
    expect(writePromptHash('#f.territory=NA', ALL, {}, {})).toBe('');
    expect(writePromptHash('', ALL, values, null)).toBe('#f.territory=EMEA&f.territory=APAC&f.order-date=2004-01-01&f.minimum-quantity=10');
    // round trip
    expect(readPromptHash(writePromptHash('', ALL, { f2: ['Mini Gifts & Co, Ltd.'] }, null), ALL).values).toEqual({ f2: ['Mini Gifts & Co, Ltd.'], f4: ['10'] });
  });

  it('addresses the report the way this page is served, and a way back only to this server', () => {
    expect(reportUrl('/public/Orders.xtable', '#f.territory=EMEA', { origin: 'http://h', pathname: '/pentaho/api/repos/:public:Orders.xtable/xtable.view' }))
      .toMatch(/^http:\/\/h\/.*\/api\/repos\/:public:Orders\.xtable\/xtable\.view#f\.territory=EMEA$/);
    expect(reportUrl('/public/Orders.xtable', '', { origin: 'http://localhost:5180', pathname: '/' })).toBe('http://localhost:5180/#type=report&mode=view&path=%2Fpublic%2FOrders.xtable');
    const here = window.location.origin;
    expect(backLink(`#back=${encodeURIComponent(`${here}/pentaho/x.xboard`)}&backTitle=Sales`, here)).toEqual({ href: `${here}/pentaho/x.xboard`, title: 'Sales' });
    expect(backLink(`#back=${encodeURIComponent('https://evil.example/x')}`, here)).toBeNull();
    expect(backLink(`#back=${encodeURIComponent('javascript:alert(1)')}`, here)).toBeNull();
  });
});
