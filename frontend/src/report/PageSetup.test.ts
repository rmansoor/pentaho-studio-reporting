/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { convertMargins } from './PageSetup';

describe('convertMargins', () => {
  it('converts between mm and inches', () => {
    expect(convertMargins({ top: 25.4, right: 15, bottom: 0, left: 50.8 }, 'mm', 'in')).toEqual({ top: 1, right: 0.59, bottom: 0, left: 2 });
    expect(convertMargins({ top: 1, right: 0.5, bottom: 0, left: 2 }, 'in', 'mm')).toEqual({ top: 25.4, right: 12.7, bottom: 0, left: 50.8 });
  });
  it('keeps values when the unit does not change', () => {
    const m = { top: 1, right: 2, bottom: 3, left: 4 };
    expect(convertMargins(m, 'mm', 'mm')).toBe(m);
  });
});
