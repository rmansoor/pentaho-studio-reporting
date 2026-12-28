/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Field, Select, inputCls } from '@studio/common/components/ui';
import type { ReportPage } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** A fresh page setup: A4 portrait, 15 mm margins. */
export const DEFAULT_PAGE: ReportPage = { size: 'A4', orientation: 'portrait', unit: 'mm', margins: { top: 15, right: 15, bottom: 15, left: 15 } };
const SIDES = ['top', 'right', 'bottom', 'left'] as const;
const round = (n: number, unit: ReportPage['unit']) => (unit === 'in' ? Math.round(n * 100) / 100 : Math.round(n * 10) / 10);

/** Margins in the other unit (25.4 mm per inch), rounded for display. */
export function convertMargins(m: ReportPage['margins'], from: ReportPage['unit'], to: ReportPage['unit']): ReportPage['margins'] {
  if (from === to) return m;
  const f = to === 'in' ? 1 / 25.4 : 25.4;
  return { top: round(m.top * f, to), right: round(m.right * f, to), bottom: round(m.bottom * f, to), left: round(m.left * f, to) };
}

/** CWBA-93: paper size, orientation and margins for PDF, print layout and the .prpt copy. */
export function PageSetup({ page, onChange }: { page: ReportPage | undefined; onChange: (p: ReportPage | undefined) => void }) {
  const max = page?.unit === 'in' ? 4 : 100;
  return (
    <fieldset className="mt-3 rounded-lg border border-line p-2">
      <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('page.legend')}</legend>
      <div className="grid gap-1">
        <Field label={t('page.paper')}>
          <Select
            value={page?.size ?? 'default'}
            onChange={(v) => onChange(v === 'default' ? undefined : { ...(page ?? DEFAULT_PAGE), size: v as ReportPage['size'] })}
            options={[{ value: 'default', label: t('page.default') }, { value: 'A4', label: 'A4' }, { value: 'LETTER', label: t('page.letter') }, { value: 'LEGAL', label: t('page.legal') }]}
          />
        </Field>
        {page && (
          <Field label={t('page.orientation')}>
            <Select value={page.orientation} onChange={(v) => onChange({ ...page, orientation: v as ReportPage['orientation'] })} options={[{ value: 'portrait', label: t('page.portrait') }, { value: 'landscape', label: t('page.landscape') }]} />
          </Field>
        )}
      </div>
      {page && (
        <>
          <div className="mt-1 flex items-center justify-between text-xs text-ink-soft">
            <span>{t('page.margins')}</span>
            <Select value={page.unit} onChange={(u) => onChange({ ...page, unit: u as ReportPage['unit'], margins: convertMargins(page.margins, page.unit, u as ReportPage['unit']) })} options={[{ value: 'mm', label: 'mm' }, { value: 'in', label: 'in' }]} />
          </div>
          <div className="mt-1 grid grid-cols-4 gap-1">
            {SIDES.map((side) => (
              <label key={side} className="text-xs capitalize text-ink-soft">
                {t(`page.side.${side}`)}
                <input
                  type="number"
                  min={0}
                  max={max}
                  step={page.unit === 'in' ? 0.05 : 1}
                  className={inputCls}
                  aria-label={t('page.marginLabel', { side: t(`page.side.${side}`), unit: page.unit })}
                  value={page.margins[side]}
                  onChange={(e) => {
                    const n = Number(e.target.value);
                    if (Number.isFinite(n)) onChange({ ...page, margins: { ...page.margins, [side]: Math.min(max, Math.max(0, n)) } });
                  }}
                />
              </label>
            ))}
          </div>
        </>
      )}
      {!page && <p className="mt-1 text-xs text-ink-faint">{t('page.defaultNote')}</p>}
    </fieldset>
  );
}
