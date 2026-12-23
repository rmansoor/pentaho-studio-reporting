import { describe, expect, it } from 'vitest';
import { maskFormat } from './columns';

describe('maskFormat (CWBA-785 R3)', () => {
  it('leaves a number with only optional decimals to the model, so whole numbers show without .00', () => {
    expect(maskFormat('#,###.##')).toBeUndefined();
  });
  it('keeps decimals the mask asks for', () => {
    expect(maskFormat('#,##0.00')).toEqual({ category: 'number', decimals: 2 });
    expect(maskFormat('#,##0.0#')).toEqual({ category: 'number', decimals: 2 });
    expect(maskFormat('#')).toEqual({ category: 'number', decimals: 0 });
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
