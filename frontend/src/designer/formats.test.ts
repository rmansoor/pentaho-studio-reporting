/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { formatKindOf, patternAttribute } from './formats';

describe('format editor model', () => {
  it('knows which elements have which kind of pattern, and where it is kept', () => {
    expect(['number-field', 'date-field', 'message', 'label', 'text-field'].map(formatKindOf)).toEqual(['number', 'date', 'message', null, null]);
    expect([patternAttribute('number'), patternAttribute('date'), patternAttribute('message')]).toEqual(['format-string', 'format-string', 'value']);
  });
});
