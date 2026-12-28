/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { MetaColumn, ReportSpec } from '@studio/common/lib/types';
import { calcFieldName, formulaRefs, hiddenRefs } from './calc';

const model = new Map<string, MetaColumn>([
  ['S', { id: 'S', name: 'Sales', dataType: 'NUMERIC', defaultAggregation: 'SUM' } as MetaColumn],
  ['K', { id: 'K', name: 'Cost', dataType: 'NUMERIC', defaultAggregation: 'NONE' } as MetaColumn],
]);
const spec = { groups: [], columns: [{ id: 's', column: 'S', aggregation: 'SUM' }] } as unknown as ReportSpec;

describe('calculated column helpers', () => {
  it('finds references and the hidden fields to fetch', () => {
    expect(formulaRefs('([S] - [K]) / [S]')).toEqual(['S', 'K']);
    expect(hiddenRefs(spec, '([S] - [K]) / [S]', model)).toEqual([{ column: 'K', aggregation: 'SUM' }]);
    expect(hiddenRefs(spec, '[S] * 2', model)).toBeUndefined();
  });
  it('names fields uniquely', () => {
    expect(calcFieldName('Margin %', spec, model)).toBe('calc_margin');
    const withOne = { ...spec, columns: [...spec.columns, { column: 'calc_margin' }] } as unknown as ReportSpec;
    expect(calcFieldName('Margin', withOne, model)).toBe('calc_margin_2');
  });
});
