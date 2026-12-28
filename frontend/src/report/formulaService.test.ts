/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, it } from 'vitest';
import { toCatalog, toCheck } from './formulaService';

it('gives the shared formula panel a quick report’s functions by category (CWBA-382)', () => {
  const f = (name: string, category: string) => ({ name, category, description: '', params: [{ name: 'a', optional: false }, { name: 'b', optional: true }], repeat: name === 'SUM' });
  const c = toCatalog([f('SUM', 'Math'), f('LEFT', 'Text'), f('ABS', 'Math')]);
  expect(c.count).toBe(3);
  expect(c.categories.map((k) => [k.name, ...k.functions.map((x) => x.name)])).toEqual([['Math', 'SUM', 'ABS'], ['Text', 'LEFT']]);
  expect(c.categories[0].functions[0]).toMatchObject({ repeats: true, parameters: [{ name: 'a', mandatory: true }, { name: 'b', mandatory: false }] });
});

it('marks where a formula fails as it is typed', () => {
  expect(toCheck('[A] +', { ok: true })).toEqual({ ok: true });
  expect(toCheck('  [A] + [X]', { ok: false, message: 'Unknown field X', column: 7 })).toEqual({ ok: false, error: { message: 'Unknown field X (position 7)', start: 8 } });
  expect(toCheck('[X]', { ok: false, message: 'Unknown field X' }).error?.start).toBeUndefined();
});
