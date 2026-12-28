/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { BarChart3, Pencil, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Button, Field, IconButton, Modal, Select, cx, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { ReportChart, ReportChartType, ReportSpec } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

const TYPES = (): { value: ReportChartType; label: string }[] =>
  (['bar', 'stackedBar', 'line', 'area', 'pie', 'barLine'] as const).map((value) => ({ value, label: t(`charts.types.${value}`) }));

/** "where" as one select value: report top/bottom, or above/below each group. */
const where = (c: Pick<ReportChart, 'group' | 'band'>) => `${c.group}:${c.band}`;

export function placementLabel(spec: ReportSpec, c: Pick<ReportChart, 'group' | 'band'>) {
  if (c.group < 0) return c.band === 'header' ? t('charts.top') : t('charts.end');
  return t(c.band === 'header' ? 'charts.above' : 'charts.below', { group: spec.groups[c.group]?.caption ?? t('charts.group') });
}

/** CWBA-98: the report's charts (General panel). */
export function ChartsEditor({ spec, onChange }: { spec: ReportSpec; onChange: (charts: ReportChart[] | undefined) => void }) {
  const charts = spec.charts ?? [];
  const [edit, setEdit] = useState<ReportChart | null | 'new'>(null);
  const set = (list: ReportChart[]) => onChange(list.length ? list : undefined);
  return (
    <div className="mt-3">
      <span className="mb-1 block text-xs font-medium text-ink-soft">{t('charts.heading')}</span>
      {charts.map((c) => (
        <div key={c.id} className="mb-1 flex items-center gap-1 rounded-md border border-line px-2 py-1 text-xs" data-testid="chart-item">
          <BarChart3 size={13} className="shrink-0 text-ink-soft" />
          <span className="min-w-0 flex-1 truncate" title={placementLabel(spec, c)}>{c.title || TYPES().find((x) => x.value === c.type)?.label} · {placementLabel(spec, c)}</span>
          <IconButton label={t('charts.edit')} onClick={() => setEdit(c)}><Pencil size={12} /></IconButton>
          <IconButton label={t('charts.delete')} onClick={() => set(charts.filter((x) => x.id !== c.id))}><Trash2 size={12} /></IconButton>
        </div>
      ))}
      <Button size="sm" variant="ghost" disabled={!spec.columns.some((c) => c.dataType === 'NUMERIC')} onClick={() => setEdit('new')}><BarChart3 size={14} /> {t('charts.add')}</Button>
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
    { value: '-1:header', label: t('charts.top') },
    ...spec.groups.flatMap((g, i) => [{ value: `${i}:header`, label: t('charts.above', { group: g.caption }) }, { value: `${i}:footer`, label: t('charts.below', { group: g.caption }) }]),
    { value: '-1:footer', label: t('charts.end') },
  ];
  const multi = c.type !== 'pie' && !c.series;
  const problem = !c.category ? t('charts.problems.category') : !c.measures.length ? t('charts.problems.measure') : c.type === 'barLine' && !c.lineMeasure ? t('charts.problems.line') : null;
  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={existing ? t('charts.edit') : t('charts.add')}
      description={t('charts.description')}
      width={560}
      footer={<>
        <span className="mr-auto text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onSave(c); onClose(); }}>{existing ? t('common.save') : t('charts.add')}</Button>
      </>}
    >
      <div className="grid grid-cols-2 gap-2">
        <Field label={t('charts.type')}><Select value={c.type} onChange={(type) => patch({ type, ...(type === 'pie' ? { measures: c.measures.slice(0, 1), series: undefined } : {}) })} options={TYPES()} /></Field>
        <Field label={t('charts.where')}><Select value={where(c)} onChange={(v) => { const [g, b] = v.split(':'); patch({ group: Number(g), band: b as 'header' | 'footer' }); }} options={places} /></Field>
        <Field label={t('charts.title')}><input className={inputCls} value={c.title ?? ''} onChange={(e) => patch({ title: e.target.value || undefined })} /></Field>
        <Field label={t('charts.height')}><input type="number" min={80} max={600} className={inputCls} value={c.height ?? 200} onChange={(e) => patch({ height: Number(e.target.value) || 200 })} /></Field>
        <Field label={c.type === 'pie' ? t('charts.slices') : t('charts.category')}><Select value={c.category} onChange={(category) => patch({ category })} options={categories.length ? categories : [{ value: '', label: t('charts.noText') }]} /></Field>
        {c.type !== 'pie' && c.type !== 'barLine' && (
          <Field label={t('charts.series')}><Select value={c.series ?? ''} onChange={(s) => patch({ series: s || undefined, measures: s ? c.measures.slice(0, 1) : c.measures })} options={[{ value: '', label: t('charts.onePerMeasure') }, ...categories.filter((x) => x.value !== c.category)]} /></Field>
        )}
      </div>
      <span className="mb-1 mt-2 block text-xs font-medium text-ink-soft">{multi ? t('charts.measures') : t('charts.measure')}</span>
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
        <Field label={t('charts.lineMeasure')}><Select value={c.lineMeasure ?? ''} onChange={(lineMeasure) => patch({ lineMeasure: lineMeasure || undefined })} options={[{ value: '', label: t('charts.choose') }, ...numeric.map((m) => ({ value: m.column, label: m.caption }))]} /></Field>
      )}
      <p className="text-xs text-ink-faint">{c.group >= 0 ? t('charts.eachGroup', { group: spec.groups[c.group]?.caption ?? t('charts.group') }) : t('charts.oneChart')} {t('charts.addedUp')}</p>
    </Modal>
  );
}
