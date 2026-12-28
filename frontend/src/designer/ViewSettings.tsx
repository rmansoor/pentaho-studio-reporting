/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Grid3x3 } from 'lucide-react';
import { Button, Pop, Toggle, inputCls } from '@studio/common/components/ui';
import { DEFAULT_SETTINGS, type CanvasSettings } from './canvasSettings';
import { UNITS, type Unit } from './snap';
import { designerTexts as t } from '../i18n/designer';

/** The canvas's view settings (RD-1.5): rulers, grid, snapping, guides, hints and overlaps; remembered per user. */
export function ViewSettings({ settings: s, onChange }: { settings: CanvasSettings; onChange: (patch: Partial<CanvasSettings>) => void }) {
  return (
    <Pop trigger={<Button size="sm" variant="ghost" aria-label={t('view.settings')}><Grid3x3 size={15} /> {t('view.menu')}</Button>}>
      <div className="flex flex-col gap-2 text-sm">
        <Toggle label={t('view.rulers')} checked={s.rulers} onChange={(v) => onChange({ rulers: v })} />
        <label className="flex items-center justify-between gap-2 text-xs text-ink-soft">{t('view.rulerUnit')}
          <select aria-label={t('view.rulerUnit')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink" value={s.unit} onChange={(e) => onChange({ unit: e.target.value as Unit })}>
            {(Object.keys(UNITS) as Unit[]).map((u) => <option key={u} value={u}>{UNITS[u].label}</option>)}
          </select>
        </label>
        <hr className="border-line" />
        <Toggle label={t('view.showGrid')} checked={s.showGrid} onChange={(v) => onChange({ showGrid: v })} />
        <Toggle label={t('view.snapToGrid')} checked={s.snapToGrid} onChange={(v) => onChange({ snapToGrid: v })} />
        <div className="grid grid-cols-2 gap-2">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('view.gridSizePt')}
            <input aria-label={t('view.gridSize')} type="number" min={1} max={200} step={1} className={inputCls} value={s.gridSize}
              onChange={(e) => { const v = Number(e.target.value); if (v > 0) onChange({ gridSize: v }); }} />
          </label>
          <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('view.divisions')}
            <input aria-label={t('view.gridDivisions')} type="number" min={1} max={100} step={1} className={inputCls} value={s.gridDivisions}
              onChange={(e) => { const v = Number(e.target.value); if (v > 0) onChange({ gridDivisions: v }); }} />
          </label>
        </div>
        <hr className="border-line" />
        <Toggle label={t('view.snapToElements')} checked={s.snapToElements} onChange={(v) => onChange({ snapToElements: v })} />
        <Toggle label={t('view.showGuides')} checked={s.showGuides} onChange={(v) => onChange({ showGuides: v })} />
        <Toggle label={t('view.snapToGuides')} checked={s.snapToGuides} onChange={(v) => onChange({ snapToGuides: v })} />
        <Toggle label={t('view.alignmentHints')} checked={s.alignmentHints} onChange={(v) => onChange({ alignmentHints: v })} />
        <Toggle label={t('view.overlaps')} checked={s.showOverlaps} onChange={(v) => onChange({ showOverlaps: v })} />
        <hr className="border-line" />
        <button className="self-start text-xs text-accent hover:underline" onClick={() => onChange(DEFAULT_SETTINGS)}>{t('view.reset')}</button>
      </div>
    </Pop>
  );
}
