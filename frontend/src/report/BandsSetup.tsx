/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button, Field, Select, Toggle, inputCls } from '@studio/common/components/ui';
import { FileDialog } from '@studio/common/components/FileDialog';
import type { BandPages, BandSlot, BandToken, PageBand, ReportBands } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** The slot contents, labelled in the user's language when read (CWBA-54). */
const token = (value: Exclude<BandToken, 'none'>) => ({ value, get label() { return t(`bands.tokens.${value}`); } });
export const TOKENS: { readonly value: BandToken; readonly label: string }[] = [
  { value: 'none', label: '—' },
  ...(['text', 'title', 'page', 'date', 'datetime', 'user', 'filters'] as const).map(token),
];
const PAGES = (): { value: BandPages; label: string }[] =>
  (['all', 'first', 'last', 'notFirst', 'notLast'] as const).map((value) => ({ value, label: t(`bands.pages.${value}`) }));
const NONE: BandSlot = { token: 'none' };
/** Sensible starting points when a band is switched on. */
export const DEFAULT_HEADER: PageBand = { left: { token: 'title' }, center: NONE, right: { token: 'date' }, pages: 'notFirst' };
export const DEFAULT_FOOTER: PageBand = { left: { token: 'filters' }, center: NONE, right: { token: 'page' }, pages: 'all' };
const SIDES = ['left', 'center', 'right'] as const;

/**
 * The bands with CWBA-1493's `companyLogo`: the title band shows the server's company logo, read when the report runs
 * (the brand pack's reports.companyLogo), so a new brand reaches every report. It replaces `logo`; choosing one clears
 * the other. An older plugin ignores the field and prints no logo.
 */
export type Bands = ReportBands & { companyLogo?: boolean };

/**
 * CWBA-94: title band (title, subtitle, logo) and page header/footer slots. `company` is the published brand's name
 * (null without one): only then is "Use company logo" offered.
 */
export function BandsSetup({ bands, company, onChange }: { bands: Bands | undefined; company: string | null; onChange: (b: Bands | undefined) => void }) {
  const [pickLogo, setPickLogo] = useState(false);
  const b: Bands = bands ?? { title: false };
  const set = (p: Partial<Bands>) => {
    const next = { ...b, ...p };
    onChange(!next.title && !next.header && !next.footer && !next.logo && !next.companyLogo ? undefined : next);
  };
  const shown = b.companyLogo
    ? company ? t('bands.companyLogo', { name: company }) : t('bands.companyLogoNone')
    : b.logo ? b.logo.split('/').pop() : t('bands.noLogo');
  return (
    <fieldset className="mt-3 rounded-lg border border-line p-2">
      <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('bands.legend')}</legend>
      <Toggle checked={b.title} onChange={(title) => set({ title })} label={t('bands.titleBand')} />
      {b.title && (
        <div className="mb-2 flex items-center gap-1 text-xs">
          <span className="min-w-0 flex-1 truncate text-ink-soft" title={b.companyLogo ? shown : b.logo}>{shown}</span>
          <Button size="sm" variant="ghost" onClick={() => setPickLogo(true)}>{b.logo || b.companyLogo ? t('bands.change') : t('bands.chooseLogo')}</Button>
          {company && !b.companyLogo && <Button size="sm" variant="ghost" onClick={() => set({ companyLogo: true, logo: undefined })}>{t('bands.useCompanyLogo')}</Button>}
          {(b.logo || b.companyLogo) && <Button size="sm" variant="ghost" onClick={() => set(b.companyLogo ? { companyLogo: undefined } : { logo: undefined })}>{t('common.remove')}</Button>}
        </div>
      )}
      <BandEditor label={t('bands.pageHeader')} band={b.header} fallback={DEFAULT_HEADER} onChange={(header) => set({ header })} />
      <BandEditor label={t('bands.pageFooter')} band={b.footer} fallback={DEFAULT_FOOTER} onChange={(footer) => set({ footer })} />
      <p className="mt-1 text-xs text-ink-faint">{t('bands.printNote')}</p>
      <FileDialog open={pickLogo} onOpenChange={setPickLogo} mode="open" extensions={['png', 'jpg', 'jpeg', 'gif']} title={t('bands.logoTitle')} onChoose={(logo) => { set({ logo, companyLogo: undefined }); setPickLogo(false); }} />
    </fieldset>
  );
}

function BandEditor({ label, band, fallback, onChange }: { label: string; band: PageBand | undefined; fallback: PageBand; onChange: (b: PageBand | undefined) => void }) {
  return (
    <div className="mt-1">
      <Toggle checked={!!band} onChange={(on) => onChange(on ? fallback : undefined)} label={label} />
      {band && (
        <div className="ml-1 space-y-1 border-l border-line pl-2">
          {SIDES.map((side) => (
            <div key={side} className="grid grid-cols-[3.2rem_1fr] items-center gap-1 text-xs capitalize text-ink-soft">
              {t(`bands.side.${side}`)}
              <div className="flex gap-1">
                <Select value={band[side].token} onChange={(t) => onChange({ ...band, [side]: { token: t as BandToken, text: band[side].text } })} options={TOKENS.map(({ value, label }) => ({ value, label }))} />
                {band[side].token === 'text' && (
                  <input className={inputCls} aria-label={t('bands.slotText', { band: label, side: t(`bands.side.${side}`) })} value={band[side].text ?? ''} placeholder={t('bands.slotPlaceholder', { tokens: '{prompt:id}, {field:name}' })} onChange={(e) => onChange({ ...band, [side]: { token: 'text', text: e.target.value } })} />
                )}
              </div>
            </div>
          ))}
          <Field label={t('bands.printsOn')}><Select value={band.pages} onChange={(p) => onChange({ ...band, pages: p as BandPages })} options={PAGES()} /></Field>
        </div>
      )}
    </div>
  );
}
