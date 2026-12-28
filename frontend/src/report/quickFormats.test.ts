/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { PRESETS } from '@studio/common/report/formatPatterns';
import { QUICK_PRESETS, formatName, fromPattern, previewAs, toPattern, unusable } from './quickFormats';

describe('quick report formats in the shared format editor (CWBA-382)', () => {
  it('writes every format a quick report has as a pattern, and reads it back', () => {
    for (const category of ['number', 'currency', 'percent'] as const) {
      for (const decimals of [0, 1, 2, 4, 10]) {
        for (const currencySymbol of category === 'currency' ? ['$', '€', "d'r", 'CHF '] : [undefined]) {
          const f = { category, decimals, ...(currencySymbol ? { currencySymbol } : {}) };
          expect(fromPattern('number', toPattern('number', f))).toEqual(f);
        }
      }
    }
    for (const date of ['short', 'long', 'iso'] as const) expect(fromPattern('date', toPattern('date', { category: 'default', decimals: 0, date }))?.date).toBe(date);
    expect([toPattern('number', undefined), toPattern('date', undefined)]).toEqual(['', '']);
    expect(fromPattern('number', '')).toEqual({ category: 'default', decimals: 0 });
  });

  it('writes the patterns the server puts into the report (ReportCompiler.dataFormat)', () => {
    expect(toPattern('number', { category: 'currency', decimals: 2 })).toBe("'$'#,##0.00");
    expect(toPattern('number', { category: 'percent', decimals: 1 })).toBe('#,##0.0%');
    expect(toPattern('date', { category: 'default', decimals: 0, date: 'long' })).toBe('MMMM d, yyyy');
  });

  it('refuses what a quick report can’t keep instead of changing it', () => {
    for (const p of ['#,##0;(#,##0)', "#,##0 'units'", '0.00E0', '$#,##0%', '#,##0.0#', '$ #,##0.00;($ #,##0.00)']) {
      expect(fromPattern('number', p)).toBeNull();
      expect(unusable('number')(p)).toContain('#,##0');
      expect(previewAs('number')({ kind: 'number', pattern: p, sample: '1' }).ok).toBe(false);
    }
    expect(unusable('date')('EEEE')).toContain('yyyy-MM-dd');
    expect(PRESETS.number.length).toBeGreaterThan(0);
  });

  it('offers only formats it can keep, each once, and shows samples as the report does', () => {
    for (const kind of ['number', 'date'] as const) {
      const patterns = QUICK_PRESETS[kind].map((x) => x.pattern);
      expect(new Set(patterns).size).toBe(patterns.length);
      expect(patterns.map(unusable(kind)).every((x) => x === undefined)).toBe(true);
    }
    expect(previewAs('number')({ kind: 'number', pattern: '#,##0.0%', sample: '0.287' }).text).toBe('28.7%');
    expect(previewAs('number')({ kind: 'number', pattern: '', sample: '' })).toEqual({ ok: true, text: '', null: true });
    expect(previewAs('number')({ kind: 'number', pattern: '', sample: 'x' }).ok).toBe(false);
  });

  it('keeps a scale it doesn’t show, and names the format', () => {
    expect(fromPattern('number', '#,##0.0', { category: 'number', decimals: 0, scale: 'K' })).toEqual({ category: 'number', decimals: 1, scale: 'K' });
    expect([formatName('number', { category: 'percent', decimals: 1 }), formatName('number', undefined), formatName('date', { category: 'default', decimals: 0, date: 'iso' })]).toEqual(['Percent (0.0)', 'Default', 'ISO date']);
  });
});
