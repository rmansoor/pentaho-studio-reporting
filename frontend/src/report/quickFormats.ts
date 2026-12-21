import { formatValue } from '@studio/common/lib/format';
import type { FormatPreview, FormatPreviewRequest } from '@studio/common/report/FormatEditor';
import { PRESETS, type FormatPreset } from '@studio/common/report/formatPatterns';
import type { ReportColumn } from '@studio/common/lib/types';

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

export const QUICK_PRESETS: Record<ColumnKind, FormatPreset[]> = {
  number: [
    { label: 'Default', pattern: '' },
    ...PRESETS.number.filter((x) => fromPattern('number', x.pattern)),
    { label: 'Currency', pattern: "'$'#,##0" },
    { label: 'Currency, two decimals', pattern: "'$'#,##0.00" },
    { label: 'Percent', pattern: '#,##0%' },
    { label: 'Percent, one decimal', pattern: '#,##0.0%' },
  ],
  date: [{ label: 'Default', pattern: '' }, { label: 'Short', pattern: DATES.short }, { label: 'Long', pattern: DATES.long }, { label: 'ISO date', pattern: DATES.iso }],
};

export const unusable = (kind: ColumnKind) => (pattern: string) =>
  fromPattern(kind, pattern) ? undefined
    : kind === 'date' ? `A quick report can show dates as ${DATES.short}, ${DATES.long} or ${DATES.iso}.`
      : "A quick report can show numbers as #,##0 with up to 10 decimals (#,##0.00), with a currency symbol before ('$'#,##0.00) or with % after (#,##0.0%).";

/** A sample as the quick report itself shows it. */
export const previewAs = (kind: ColumnKind) => ({ pattern, sample = '' }: FormatPreviewRequest): FormatPreview => {
  const f = fromPattern(kind, pattern);
  if (!f) return { ok: false };
  if (!sample.trim()) return { ok: true, text: '', null: true };
  if (kind === 'date') return { ok: true, text: formatValue(sample, 'DATE', f) };
  const n = Number(sample);
  return Number.isNaN(n) ? { ok: false, error: `“${sample}” isn't a number.` } : { ok: true, text: formatValue(n, 'NUMERIC', f) };
};

/** "Percent (0.0)": what the column's setting says. */
export function formatName(kind: ColumnKind, f: Format | undefined): string {
  if (kind === 'date') return f?.date ? { short: 'Short date', long: 'Long date', iso: 'ISO date' }[f.date] : 'Default';
  if (!f || f.category === 'default') return 'Default';
  const name = { number: 'Number', currency: `Currency ${f.currencySymbol ?? '$'}`, percent: 'Percent' }[f.category];
  return `${name} (0${f.decimals ? `.${'0'.repeat(f.decimals)}` : ''})`;
}
