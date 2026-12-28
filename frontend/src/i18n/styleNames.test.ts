/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, expect, it } from 'vitest';
import { resetLanguage } from '@studio/common/lib/i18n';
import { styleLabel } from './styleNames';

afterEach(() => resetLanguage('en'));

// CWBA-785 R2: the property sheet's style names are plain words, not style-sheet names.
it('gives a plain name, in the page language', () => {
  expect(styleLabel('dynamic_height', 'dynamic-height')).toBe('Grow to fit content');
  expect(styleLabel('alignment', 'h-align')).toBe('Horizontal alignment');
  resetLanguage('de-DE');
  expect(styleLabel('dynamic_height', 'dynamic-height')).toBe('An Inhalt anpassen');
});

it('tidies the engine label of a style without one', () => {
  expect(styleLabel('border-top-style', 'top-style')).toBe('Top style');
  expect(styleLabel('Excel.WrapText', undefined)).toBe('Excel.WrapText');
});
