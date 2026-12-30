/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { formatValue } from '@studio/common/lib/format';
import type { ReportColumn, ReportSpec } from '@studio/common/lib/types';
import { YEAR_FORMAT, withYearFormats, yearColumns, yearName, yearValues } from './yearColumns';

/* CWBA-1276: years show as 2022, not 2,022. */
const col = (id: string, column: string, more: Partial<ReportColumn> = {}): ReportColumn =>
  ({ id, column, category: 'c', caption: column, dataType: 'NUMERIC', aggregation: 'NONE', summary: 'NONE', ...more }) as ReportColumn;

describe('year columns (CWBA-1276)', () => {
  it('knows a year by the last word of its name', () => {
    for (const n of ['year', 'Year', 'YEAR', 'order_year', 'Fiscal Year', 'fiscal_year', 'calendarYear', 'YEAR_ID', 'yr', 'FY', 'sale year number'])
      expect(yearName(n), n).toBe(true);
    for (const n of ['year_to_date_sales', 'years_open', 'yearly_total', 'sales', 'id', 'year_sales_amount', 'Yearbook'])
      expect(yearName(n), n).toBe(false);
  });

  it('needs every value to be a whole number from 1000 to 9999', () => {
    expect(yearValues([2021, 2022, null, 1999])).toBe(true);
    expect(yearValues([2022, 2022.5])).toBe(false);
    expect(yearValues([2022, 12000])).toBe(false);
    expect(yearValues([2022, 999])).toBe(false);
    expect(yearValues(['2022'])).toBe(false);
    expect(yearValues([null, undefined])).toBe(false);
    expect(yearValues([])).toBe(false);
  });

  it('picks number columns named for years whose values are years, and nothing the user or the model formatted', () => {
    const columns = [
      col('a', 'order_year'),
      col('b', 'year_to_date_sales'),
      col('c', 'fiscal_year', { format: { category: 'default', decimals: 0 } }), // the user chose Default: it stays
      col('d', 'YEAR_ID'),
      col('e', 'year', { dataType: 'STRING' }),
      col('f', 'calendar_year'), // the model gives it a mask
      col('g', 'yr'), // a value that is no year
    ];
    const fields = ['order_year', 'year_to_date_sales', 'fiscal_year', 'YEAR_ID', 'year', 'calendar_year', 'yr'].map((column) => ({ column }));
    const rows = [
      [2021, 2500, 2021, 2003, '2021', 2021, 2021],
      [2022, 3100, 2022, 2004, '2022', 2022, 22],
    ];
    expect([...yearColumns(columns, fields, rows, (f) => f === 'calendar_year')]).toEqual(['a', 'd']);
    expect(yearColumns(columns, undefined, undefined).size).toBe(0);
  });

  it('formats them as a plain whole number, without touching the rest', () => {
    const spec = { columns: [col('a', 'order_year'), col('b', 'sales')] } as unknown as ReportSpec;
    const shown = withYearFormats(spec, new Set(['a']));
    expect(shown.columns[0]!.format).toEqual(YEAR_FORMAT);
    expect(shown.columns[1]).toBe(spec.columns[1]);
    expect(withYearFormats(spec, new Set())).toBe(spec);
    expect(formatValue(2022, 'NUMERIC', shown.columns[0]!.format)).toBe('2022');
    expect(formatValue(2022, 'NUMERIC', undefined)).toBe((2022).toLocaleString());
  });
});
