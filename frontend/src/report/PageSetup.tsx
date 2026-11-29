import { Field, Select, inputCls } from '@studio/common/components/ui';
import type { ReportPage } from '@studio/common/lib/types';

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
      <legend className="px-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Page</legend>
      <div className="grid gap-1">
        <Field label="Paper">
          <Select
            value={page?.size ?? 'default'}
            onChange={(v) => onChange(v === 'default' ? undefined : { ...(page ?? DEFAULT_PAGE), size: v as ReportPage['size'] })}
            options={[{ value: 'default', label: 'Default' }, { value: 'A4', label: 'A4' }, { value: 'LETTER', label: 'Letter' }, { value: 'LEGAL', label: 'Legal' }]}
          />
        </Field>
        {page && (
          <Field label="Orientation">
            <Select value={page.orientation} onChange={(v) => onChange({ ...page, orientation: v as ReportPage['orientation'] })} options={[{ value: 'portrait', label: 'Portrait' }, { value: 'landscape', label: 'Landscape' }]} />
          </Field>
        )}
      </div>
      {page && (
        <>
          <div className="mt-1 flex items-center justify-between text-xs text-ink-soft">
            <span>Margins</span>
            <Select value={page.unit} onChange={(u) => onChange({ ...page, unit: u as ReportPage['unit'], margins: convertMargins(page.margins, page.unit, u as ReportPage['unit']) })} options={[{ value: 'mm', label: 'mm' }, { value: 'in', label: 'in' }]} />
          </div>
          <div className="mt-1 grid grid-cols-4 gap-1">
            {SIDES.map((side) => (
              <label key={side} className="text-[11px] capitalize text-ink-soft">
                {side}
                <input
                  type="number"
                  min={0}
                  max={max}
                  step={page.unit === 'in' ? 0.05 : 1}
                  className={inputCls}
                  aria-label={`${side} margin (${page.unit})`}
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
      {!page && <p className="mt-1 text-[11px] text-ink-faint">The engine's default page (Letter, portrait). Choose a paper size to set orientation and margins.</p>}
    </fieldset>
  );
}
