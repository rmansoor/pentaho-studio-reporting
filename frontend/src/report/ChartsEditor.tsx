import { BarChart3, Pencil, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Button, Field, IconButton, Modal, Select, cx, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { ReportChart, ReportChartType, ReportSpec } from '@studio/common/lib/types';

const TYPES: { value: ReportChartType; label: string }[] = [
  { value: 'bar', label: 'Bar' }, { value: 'stackedBar', label: 'Stacked bar' }, { value: 'line', label: 'Line' },
  { value: 'area', label: 'Area' }, { value: 'pie', label: 'Pie' }, { value: 'barLine', label: 'Bar + line' },
];

/** "where" as one select value: report top/bottom, or above/below each group. */
const where = (c: Pick<ReportChart, 'group' | 'band'>) => `${c.group}:${c.band}`;

export function placementLabel(spec: ReportSpec, c: Pick<ReportChart, 'group' | 'band'>) {
  if (c.group < 0) return c.band === 'header' ? 'Top of the report' : 'End of the report';
  return `${c.band === 'header' ? 'Above' : 'Below'} each ${spec.groups[c.group]?.caption ?? 'group'}`;
}

/** CWBA-98: the report's charts (General panel). */
export function ChartsEditor({ spec, onChange }: { spec: ReportSpec; onChange: (charts: ReportChart[] | undefined) => void }) {
  const charts = spec.charts ?? [];
  const [edit, setEdit] = useState<ReportChart | null | 'new'>(null);
  const set = (list: ReportChart[]) => onChange(list.length ? list : undefined);
  return (
    <div className="mt-3">
      <span className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">Charts</span>
      {charts.map((c) => (
        <div key={c.id} className="mb-1 flex items-center gap-1 rounded-md border border-line px-2 py-1 text-xs" data-testid="chart-item">
          <BarChart3 size={13} className="shrink-0 text-ink-soft" />
          <span className="min-w-0 flex-1 truncate" title={placementLabel(spec, c)}>{c.title || TYPES.find((t) => t.value === c.type)?.label} · {placementLabel(spec, c)}</span>
          <IconButton label="Edit chart" onClick={() => setEdit(c)}><Pencil size={12} /></IconButton>
          <IconButton label="Delete chart" onClick={() => set(charts.filter((x) => x.id !== c.id))}><Trash2 size={12} /></IconButton>
        </div>
      ))}
      <Button size="sm" variant="ghost" disabled={!spec.columns.some((c) => c.dataType === 'NUMERIC')} onClick={() => setEdit('new')}><BarChart3 size={14} /> Add chart</Button>
      <ChartDialog
        open={edit !== null}
        spec={spec}
        existing={edit === 'new' ? null : edit}
        onClose={() => setEdit(null)}
        onSave={(c) => set(charts.some((x) => x.id === c.id) ? charts.map((x) => (x.id === c.id ? c : x)) : [...charts, c])}
      />
    </div>
  );
}

function ChartDialog({ open, spec, existing, onClose, onSave }: { open: boolean; spec: ReportSpec; existing: ReportChart | null; onClose: () => void; onSave: (c: ReportChart) => void }) {
  const numeric = spec.columns.filter((c) => c.dataType === 'NUMERIC');
  const categories = [...spec.groups.map((g) => ({ value: g.column, label: g.caption })), ...spec.columns.filter((c) => c.dataType !== 'NUMERIC').map((c) => ({ value: c.column, label: c.caption }))];
  const blank = (): ReportChart => {
    const inner = spec.groups.length - 1;
    // the usual case: one chart per outer group, categories from the next level down (or the first text column)
    const cat = spec.groups[1]?.column ?? spec.columns.find((c) => c.dataType !== 'NUMERIC')?.column ?? categories[0]?.value ?? '';
    return { id: uid('ch'), type: 'bar', group: inner >= 0 ? 0 : -1, band: 'header', category: cat, measures: numeric.slice(0, 1).map((c) => c.column), height: 200 };
  };
  const [c, setC] = useState<ReportChart>(blank);
  useEffect(() => {
    if (open) setC(existing ?? blank());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, existing]);
  const patch = (p: Partial<ReportChart>) => setC((x) => ({ ...x, ...p }));
  const places = [
    { value: '-1:header', label: 'Top of the report' },
    ...spec.groups.flatMap((g, i) => [{ value: `${i}:header`, label: `Above each ${g.caption}` }, { value: `${i}:footer`, label: `Below each ${g.caption}` }]),
    { value: '-1:footer', label: 'End of the report' },
  ];
  const multi = c.type !== 'pie' && !c.series;
  const problem = !c.category ? 'Choose a category.' : !c.measures.length ? 'Choose a measure.' : c.type === 'barLine' && !c.lineMeasure ? 'Choose the line measure.' : null;
  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={existing ? 'Edit chart' : 'Add chart'}
      description="Charts are drawn by the report engine in every output and stay editable in Report Designer."
      width={560}
      footer={<>
        <span className="mr-auto text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onSave(c); onClose(); }}>{existing ? 'Save' : 'Add chart'}</Button>
      </>}
    >
      <div className="grid grid-cols-2 gap-2">
        <Field label="Type"><Select value={c.type} onChange={(type) => patch({ type, ...(type === 'pie' ? { measures: c.measures.slice(0, 1), series: undefined } : {}) })} options={TYPES} /></Field>
        <Field label="Where"><Select value={where(c)} onChange={(v) => { const [g, b] = v.split(':'); patch({ group: Number(g), band: b as 'header' | 'footer' }); }} options={places} /></Field>
        <Field label="Title"><input className={inputCls} value={c.title ?? ''} onChange={(e) => patch({ title: e.target.value || undefined })} /></Field>
        <Field label="Height (pt)"><input type="number" min={80} max={600} className={inputCls} value={c.height ?? 200} onChange={(e) => patch({ height: Number(e.target.value) || 200 })} /></Field>
        <Field label={c.type === 'pie' ? 'Slices' : 'Category (x axis)'}><Select value={c.category} onChange={(category) => patch({ category })} options={categories.length ? categories : [{ value: '', label: 'No text columns' }]} /></Field>
        {c.type !== 'pie' && c.type !== 'barLine' && (
          <Field label="Series (optional)"><Select value={c.series ?? ''} onChange={(s) => patch({ series: s || undefined, measures: s ? c.measures.slice(0, 1) : c.measures })} options={[{ value: '', label: 'One per measure' }, ...categories.filter((x) => x.value !== c.category)]} /></Field>
        )}
      </div>
      <span className="mb-1 mt-2 block text-xs font-medium text-ink-soft">{multi ? 'Measures' : 'Measure'}</span>
      <div className="mb-2 flex flex-wrap gap-1">
        {numeric.map((m) => {
          const on = c.measures.includes(m.column);
          return (
            <button
              key={m.id}
              type="button"
              aria-pressed={on}
              className={cx('chip h-7 text-xs', on && 'chip-level')}
              onClick={() => patch({ measures: multi ? (on ? c.measures.filter((x) => x !== m.column) : [...c.measures, m.column]) : [m.column] })}
            >
              {m.caption}
            </button>
          );
        })}
      </div>
      {c.type === 'barLine' && (
        <Field label="Line measure"><Select value={c.lineMeasure ?? ''} onChange={(lineMeasure) => patch({ lineMeasure: lineMeasure || undefined })} options={[{ value: '', label: 'Choose…' }, ...numeric.map((m) => ({ value: m.column, label: m.caption }))]} /></Field>
      )}
      <p className="text-xs text-ink-faint">{c.group >= 0 ? `Each ${spec.groups[c.group]?.caption ?? 'group'} gets its own chart of its rows.` : 'One chart of all the report’s rows.'} Rows with the same category are added up.</p>
    </Modal>
  );
}
