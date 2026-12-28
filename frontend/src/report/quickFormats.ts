/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { formatValue } from '@studio/common/lib/format';
import type { FormatPreview, FormatPreviewRequest } from '@studio/common/report/FormatEditor';
import { PRESETS, type FormatPreset } from '@studio/common/report/formatPatterns';
import type { ReportColumn } from '@studio/common/lib/types';
import { reportTexts as t } from '../i18n/report';

/**
 * Quick reports keep a column's format as a kind and a number of decimals, not as a pattern (CWBA-382). The shared
 * format editor works with patterns, so these say which pattern stands for a format, as ReportCompiler.dataFormat
 * writes it into the report, and which patterns a quick report can keep.
 */
type Format = NonNullable<ReportColumn['format']>;
export type ColumnKind = 'number' | 'date';

const DATES: Record<NonNullable<Format['date']>, string> = { short: 'M/d/yyyy', long: 'MMMM d, yyyy', iso: 'yyyy-MM-dd' };
const quoted = (s: string) => `'${s.replace(/'/g, "''")}'`;

export function toPattern(kind: ColumnKind, f: Format | undefined): string {
  if (kind === 'date') return f?.date ? DATES[f.date] : '';
  if (!f || f.category === 'default') return '';
  const dec = Math.min(10, Math.max(0, f.decimals ?? 0));
  const num = `#,##0${dec ? `.${'0'.repeat(dec)}` : ''}`;
  return f.category === 'percent' ? `${num}%` : f.category === 'currency' ? `${quoted(f.currencySymbol ?? '$')}${num}` : num;
}

/** The format a pattern stands for; null when a quick report can't keep it. An empty pattern is the default format. */
export function fromPattern(kind: ColumnKind, pattern: string, was?: Format): Format | null {
  const p = pattern.trim();
  if (kind === 'date') {
    if (!p) return { category: 'default', decimals: 0 };
    const date = (Object.keys(DATES) as (keyof typeof DATES)[]).find((d) => DATES[d] === p);
    return date ? { category: 'default', decimals: 0, ...was, date } : null;
  }
  if (!p) return { category: 'default', decimals: 0 };
  // a symbol in quotes, or a plain currency sign, then the number
  const m = /^(?:'((?:[^']|'')+)'|([$€£¥]))?#,##0(?:\.(0{1,10}))?(%)?$/.exec(p);
  const symbol = m?.[1]?.replace(/''/g, "'") ?? m?.[2];
  if (!m || (symbol && m[4])) return null;
  const decimals = m[3]?.length ?? 0;
  const { scale } = was ?? {};
  return { category: m[4] ? 'percent' : symbol ? 'currency' : 'number', decimals, ...(symbol ? { currencySymbol: symbol } : {}), ...(scale ? { scale } : {}) };
}

/** A preset whose label is read in the user's language when shown (CWBA-54). */
const preset = (key: 'default' | 'currency' | 'currency2' | 'percent' | 'percent1' | 'short' | 'long' | 'iso', pattern: string): FormatPreset => ({ get label() { return t(`quickFormats.${key}`); }, pattern });

export const QUICK_PRESETS: Record<ColumnKind, FormatPreset[]> = {
  number: [
    preset('default', ''),
    ...PRESETS.number.filter((x) => fromPattern('number', x.pattern)),
    preset('currency', "'$'#,##0"),
    preset('currency2', "'$'#,##0.00"),
    preset('percent', '#,##0%'),
    preset('percent1', '#,##0.0%'),
  ],
  date: [preset('default', ''), preset('short', DATES.short), preset('long', DATES.long), preset('iso', DATES.iso)],
};

export const unusable = (kind: ColumnKind) => (pattern: string) =>
  fromPattern(kind, pattern) ? undefined
    : kind === 'date' ? t('quickFormats.dates', { short: DATES.short, long: DATES.long, iso: DATES.iso })
      : t('quickFormats.numbers', { plain: '#,##0', decimals: '#,##0.00', currency: "'$'#,##0.00", percent: '#,##0.0%' });

/** A sample as the quick report itself shows it. */
export const previewAs = (kind: ColumnKind) => ({ pattern, sample = '' }: FormatPreviewRequest): FormatPreview => {
  const f = fromPattern(kind, pattern);
  if (!f) return { ok: false };
  if (!sample.trim()) return { ok: true, text: '', null: true };
  if (kind === 'date') return { ok: true, text: formatValue(sample, 'DATE', f) };
  const n = Number(sample);
  return Number.isNaN(n) ? { ok: false, error: t('quickFormats.notNumber', { sample }) } : { ok: true, text: formatValue(n, 'NUMERIC', f) };
};

/** "Percent (0.0)": what the column's setting says. */
export function formatName(kind: ColumnKind, f: Format | undefined): string {
  if (kind === 'date') return f?.date ? t(({ short: 'quickFormats.shortDate', long: 'quickFormats.longDate', iso: 'quickFormats.iso' } as const)[f.date]) : t('quickFormats.default');
  if (!f || f.category === 'default') return t('quickFormats.default');
  const name = f.category === 'currency' ? t('quickFormats.currencyName', { symbol: f.currencySymbol ?? '$' }) : t(f.category === 'percent' ? 'quickFormats.percent' : 'quickFormats.number');
  return t('quickFormats.named', { name, pattern: `0${f.decimals ? `.${'0'.repeat(f.decimals)}` : ''}` });
}
