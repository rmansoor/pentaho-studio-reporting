/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { modelFromAddress, readableModel } from './newOnModel';

const models = [{ domain: 'steel-wheels.xmi', model: 'BV_ORDERS', name: 'Orders' }, { domain: 'saas.xmi', model: 'BV_REVENUE', name: 'Revenue' }];

describe('a new report on a model from the address', () => {
  it('reads the query string or the #/new hash', () => {
    expect(modelFromAddress('?domain=steel-wheels.xmi&model=BV_ORDERS', '')).toEqual({ domain: 'steel-wheels.xmi', model: 'BV_ORDERS' });
    expect(modelFromAddress('', '#/new?domain=saas.xmi&model=BV_REVENUE')).toEqual({ domain: 'saas.xmi', model: 'BV_REVENUE' });
    expect(modelFromAddress('?type=x', '#new?domain=a&model=b')).toEqual({ domain: 'a', model: 'b' });
    expect(modelFromAddress('?domain=a', '')).toBeNull();
    expect(modelFromAddress('', '#f.Region=EMEA')).toBeNull();
    expect(modelFromAddress(`?domain=${'x'.repeat(401)}&model=m`, '')).toBeNull();
  });

  it('opens only a model the user can read', () => {
    expect(readableModel({ domain: 'saas.xmi', model: 'BV_REVENUE' }, models)?.name).toBe('Revenue');
    expect(readableModel({ domain: 'hr.xmi', model: 'BV_SALARIES' }, models)).toBeNull();
    expect(readableModel({ domain: 'saas.xmi', model: 'BV_ORDERS' }, models)).toBeNull();
    expect(readableModel(null, models)).toBeNull();
    expect(readableModel({ domain: 'saas.xmi', model: 'BV_REVENUE' }, undefined)).toBeNull();
  });
});
