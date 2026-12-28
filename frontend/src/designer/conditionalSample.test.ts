/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, it } from 'vitest';
import { querySample } from './ConditionalDialog';

const col = (name: string, type: string) => ({ name, type: `java.lang.${type}` });
const q = { query: 'q', notes: [], more: true, columns: [col('REGION', 'String'), col('NAME', 'String'), col('PAID', 'Double')], rows: [['South', 'A', '0.2'], ['South', 'B', null], ['West', 'C', '0.4']] };

it('previews rules on the rows they compare (CWBA-382)', () => {
  expect(querySample(q, 'PAID', [])?.rows.map((r) => r.value)).toEqual([0.2, null, 0.4]);
  const south = querySample(q, 'PAID', ['REGION'])!;
  expect(south.rows).toEqual([{ label: 'A', value: 0.2, text: '0.2' }, { label: 'B', value: null, text: '' }]);
  expect(south.note).toContain('can differ');
});

it('shows no preview when the query hasn’t the field or the group', () => {
  expect(querySample(q, 'calculated', [])).toBeNull();
  expect(querySample(q, 'PAID', ['OTHER'])).toBeNull();
  expect(querySample(undefined, 'PAID', [])).toBeNull();
});
