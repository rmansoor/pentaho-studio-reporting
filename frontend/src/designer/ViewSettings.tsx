import { Grid3x3 } from 'lucide-react';
import { Button, Pop, Toggle, inputCls } from '@studio/common/components/ui';
import { DEFAULT_SETTINGS, type CanvasSettings } from './canvasSettings';
import { UNITS, type Unit } from './snap';

/** The canvas's view settings (RD-1.5): rulers, grid, snapping, guides, hints and overlaps; remembered per user. */
export function ViewSettings({ settings: s, onChange }: { settings: CanvasSettings; onChange: (patch: Partial<CanvasSettings>) => void }) {
  return (
    <Pop trigger={<Button size="sm" variant="ghost" aria-label="View settings"><Grid3x3 size={15} /> View</Button>}>
      <div className="flex flex-col gap-2 text-sm">
        <Toggle label="Rulers" checked={s.rulers} onChange={(v) => onChange({ rulers: v })} />
        <label className="flex items-center justify-between gap-2 text-xs text-ink-soft">Ruler unit
          <select aria-label="Ruler unit" className="h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink" value={s.unit} onChange={(e) => onChange({ unit: e.target.value as Unit })}>
            {(Object.keys(UNITS) as Unit[]).map((u) => <option key={u} value={u}>{UNITS[u].label}</option>)}
          </select>
        </label>
        <hr className="border-line" />
        <Toggle label="Show grid" checked={s.showGrid} onChange={(v) => onChange({ showGrid: v })} />
        <Toggle label="Snap to grid" checked={s.snapToGrid} onChange={(v) => onChange({ snapToGrid: v })} />
        <div className="grid grid-cols-2 gap-2">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Grid size (pt)
            <input aria-label="Grid size" type="number" min={1} max={200} step={1} className={inputCls} value={s.gridSize}
              onChange={(e) => { const v = Number(e.target.value); if (v > 0) onChange({ gridSize: v }); }} />
          </label>
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Divisions
            <input aria-label="Grid divisions" type="number" min={1} max={100} step={1} className={inputCls} value={s.gridDivisions}
              onChange={(e) => { const v = Number(e.target.value); if (v > 0) onChange({ gridDivisions: v }); }} />
          </label>
        </div>
        <hr className="border-line" />
        <Toggle label="Snap to elements" checked={s.snapToElements} onChange={(v) => onChange({ snapToElements: v })} />
        <Toggle label="Show guide lines" checked={s.showGuides} onChange={(v) => onChange({ showGuides: v })} />
        <Toggle label="Snap to guide lines" checked={s.snapToGuides} onChange={(v) => onChange({ snapToGuides: v })} />
        <Toggle label="Alignment hints" checked={s.alignmentHints} onChange={(v) => onChange({ alignmentHints: v })} />
        <Toggle label="Highlight overlapping elements" checked={s.showOverlaps} onChange={(v) => onChange({ showOverlaps: v })} />
        <hr className="border-line" />
        <button className="self-start text-xs text-accent hover:underline" onClick={() => onChange(DEFAULT_SETTINGS)}>Reset to Report Designer's defaults</button>
      </div>
    </Pop>
  );
}
