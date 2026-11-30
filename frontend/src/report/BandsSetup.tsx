import { useState } from 'react';
import { Button, Field, Select, Toggle, inputCls } from '@studio/common/components/ui';
import { FileDialog } from '@studio/common/components/FileDialog';
import type { BandPages, BandSlot, BandToken, PageBand, ReportBands } from '@studio/common/lib/types';

export const TOKENS: { value: BandToken; label: string }[] = [
  { value: 'none', label: '—' },
  { value: 'text', label: 'Text…' },
  { value: 'title', label: 'Report title' },
  { value: 'page', label: 'Page X of Y' },
  { value: 'date', label: 'Run date' },
  { value: 'datetime', label: 'Run date & time' },
  { value: 'user', label: 'User' },
  { value: 'filters', label: 'Filters used' },
];
const PAGES: { value: BandPages; label: string }[] = [
  { value: 'all', label: 'Every page' },
  { value: 'first', label: 'First page only' },
  { value: 'last', label: 'Last page only' },
  { value: 'notFirst', label: 'All but the first' },
  { value: 'notLast', label: 'All but the last' },
];
const NONE: BandSlot = { token: 'none' };
/** Sensible starting points when a band is switched on. */
export const DEFAULT_HEADER: PageBand = { left: { token: 'title' }, center: NONE, right: { token: 'date' }, pages: 'notFirst' };
export const DEFAULT_FOOTER: PageBand = { left: { token: 'filters' }, center: NONE, right: { token: 'page' }, pages: 'all' };
const SIDES = ['left', 'center', 'right'] as const;

/** CWBA-94: title band (title, subtitle, logo) and page header/footer slots. */
export function BandsSetup({ bands, onChange }: { bands: ReportBands | undefined; onChange: (b: ReportBands | undefined) => void }) {
  const [pickLogo, setPickLogo] = useState(false);
  const b: ReportBands = bands ?? { title: false };
  const set = (p: Partial<ReportBands>) => {
    const next = { ...b, ...p };
    onChange(!next.title && !next.header && !next.footer && !next.logo ? undefined : next);
  };
  return (
    <fieldset className="mt-3 rounded-lg border border-line p-2">
      <legend className="px-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Title &amp; page bands</legend>
      <Toggle checked={b.title} onChange={(title) => set({ title })} label="Title band (title, subtitle, logo)" />
      {b.title && (
        <div className="mb-2 flex items-center gap-1 text-xs">
          <span className="min-w-0 flex-1 truncate text-ink-soft" title={b.logo}>{b.logo ? b.logo.split('/').pop() : 'No logo'}</span>
          <Button size="sm" variant="ghost" onClick={() => setPickLogo(true)}>{b.logo ? 'Change' : 'Choose logo…'}</Button>
          {b.logo && <Button size="sm" variant="ghost" onClick={() => set({ logo: undefined })}>Remove</Button>}
        </div>
      )}
      <BandEditor label="Page header" band={b.header} fallback={DEFAULT_HEADER} onChange={(header) => set({ header })} />
      <BandEditor label="Page footer" band={b.footer} fallback={DEFAULT_FOOTER} onChange={(footer) => set({ footer })} />
      <p className="mt-1 text-[11px] text-ink-faint">Page header and footer print in PDF and the print layout, and as the Excel print header/footer.</p>
      <FileDialog open={pickLogo} onOpenChange={setPickLogo} mode="open" extensions={['png', 'jpg', 'jpeg', 'gif']} title="Choose a logo" onChoose={(logo) => { set({ logo }); setPickLogo(false); }} />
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
            <div key={side} className="grid grid-cols-[3.2rem_1fr] items-center gap-1 text-[11px] capitalize text-ink-soft">
              {side}
              <div className="flex gap-1">
                <Select value={band[side].token} onChange={(t) => onChange({ ...band, [side]: { token: t as BandToken, text: band[side].text } })} options={TOKENS} />
                {band[side].token === 'text' && (
                  <input className={inputCls} aria-label={`${label} ${side} text`} value={band[side].text ?? ''} placeholder="Text, {prompt:id}, {field:name}" onChange={(e) => onChange({ ...band, [side]: { token: 'text', text: e.target.value } })} />
                )}
              </div>
            </div>
          ))}
          <Field label="Prints on"><Select value={band.pages} onChange={(p) => onChange({ ...band, pages: p as BandPages })} options={PAGES} /></Field>
        </div>
      )}
    </div>
  );
}
