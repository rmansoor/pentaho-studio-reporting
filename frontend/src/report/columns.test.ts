/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { columnOf, maskFormat } from './columns';
import type { MetaColumn } from '@studio/common/lib/types';

describe('maskFormat (CWBA-785 R3, CWBA-1040: shared with every tool)', () => {
  it('shows optional decimals only when a value has them, so whole numbers show without .00', () => {
    expect(maskFormat('#,###.##')).toEqual({ category: 'number', decimals: 0, maxDecimals: 2 });
    expect(maskFormat('#,##0.0#')).toEqual({ category: 'number', decimals: 1, maxDecimals: 2 });
  });
  it('keeps decimals the mask asks for', () => {
    expect(maskFormat('#,##0.00')).toEqual({ category: 'number', decimals: 2 });
    // CWBA-1051: a whole-number mask without a separator shows the number as it is
    expect(maskFormat('#')).toEqual({ category: 'number', decimals: 0, grouping: false });
    expect(maskFormat('#,##0')).toEqual({ category: 'number', decimals: 0 });
  });
  it('reads currencies and percentages as before', () => {
    expect(maskFormat('$#,##0.00;($#,##0.00)')).toEqual({ category: 'currency', decimals: 2, currencySymbol: '$' });
    expect(maskFormat('0.0%')).toEqual({ category: 'percent', decimals: 1 });
  });
  it('has nothing to say without a mask', () => {
    expect(maskFormat(undefined)).toBeUndefined();
    expect(maskFormat('')).toBeUndefined();
  });
});

describe('a new column (CWBA-1040)', () => {
  it('keeps no format of its own: it shows as its model field says, as in dashboards', () => {
    const field = { id: 'AMOUNT', name: 'Amount', category: 'c', dataType: 'NUMERIC', mask: '#,##0.00', aggregations: ['SUM'], defaultAggregation: 'SUM' } as MetaColumn;
    expect(columnOf(field).format).toBeUndefined();
  });
});
