/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { PanelParameter } from './designerApi';
import { controlFor, dayOf, fromText, pick, sent } from './parameterPanel';

const p = (extra: Partial<PanelParameter>): PanelParameter => ({
  name: 'P', label: 'P', renderType: null, hidden: false, mandatory: false, multi: false, valueType: 'java.lang.String',
  layout: null, visibleItems: null, list: false, value: [], ...extra,
});

describe('parameter preview (RD-4.2)', () => {
  it('shows each parameter with the control a viewer sees', () => {
    expect(controlFor(p({ list: true, renderType: 'togglebutton' }))).toBe('togglebutton');
    expect(controlFor(p({ list: true, renderType: 'list' }))).toBe('list');
    expect(controlFor(p({ list: true }))).toBe('dropdown');
    expect(controlFor(p({ list: true, multi: true }))).toBe('list');
    expect(controlFor(p({ list: true, renderType: 'radio', multi: true }))).toBe('checkbox');
    expect(controlFor(p({ list: true, renderType: 'textbox' }))).toBe('dropdown');
    expect(controlFor(p({ renderType: 'dropdown' }))).toBe('textbox');
    expect(controlFor(p({ valueType: 'java.util.Date' }))).toBe('datepicker');
    expect(controlFor(p({ renderType: 'multi-line' }))).toBe('multi-line');
  });

  it('replaces one value and toggles several', () => {
    expect(pick(['a'], 'b', false)).toEqual(['b']);
    expect(pick(['a'], 'b', true)).toEqual(['a', 'b']);
    expect(pick(['a', 'b'], 'a', true)).toEqual(['b']);
    expect(sent(['a', 'b'], true)).toEqual(['a', 'b']);
    expect(sent(['a'], false)).toBe('a');
    expect(sent([], false)).toBe('');
    expect(fromText(' x \n\n y ', true)).toEqual(['x', 'y']);
    expect(fromText(' x ', false)).toEqual([' x ']);
  });

  it('shows dates as days', () => {
    expect(dayOf('2026-12-10T00:00:00.000')).toBe('2026-12-10');
    expect(dayOf(undefined)).toBe('');
    expect(dayOf('soon')).toBe('soon');
  });
});
