/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { FileStack, Pencil, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Field, IconButton, Modal, Select, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import { readJsonFile } from '@studio/common/lib/repo';
import type { ReportSpec, ReportSubreport } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

const name = (path: string) => path.split('/').pop()?.replace(/\.xtable$/, '') ?? path;

/** CWBA-102: sub-reports (General panel). */
export function SubreportsEditor({ spec, onChange }: { spec: ReportSpec; onChange: (s: ReportSubreport[] | undefined) => void }) {
  const subs = spec.subreports ?? [];
  const [edit, setEdit] = useState<ReportSubreport | null | 'new'>(null);
  const set = (l: ReportSubreport[]) => onChange(l.length ? l : undefined);
  const where = (s: ReportSubreport) => (s.band === 'detail' ? t('subreports.underRow') : t(s.band === 'header' ? 'subreports.aboveEach' : 'subreports.belowEach', { group: spec.groups[s.group ?? 0]?.caption ?? t('subreports.group') }));
  return (
    <div className="mt-3">
      <span className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">{t('subreports.heading')}</span>
      {subs.map((s) => (
        <div key={s.id} className="mb-1 flex items-center gap-1 rounded-md border border-line px-2 py-1 text-xs">
          <FileStack size={13} className="shrink-0 text-ink-soft" />
          <span className="min-w-0 flex-1 truncate" title={s.target}>{name(s.target)} · {where(s)}</span>
          <IconButton label={t('subreports.edit')} onClick={() => setEdit(s)}><Pencil size={12} /></IconButton>
          <IconButton label={t('subreports.delete')} onClick={() => set(subs.filter((x) => x.id !== s.id))}><Trash2 size={12} /></IconButton>
        </div>
      ))}
      <Button size="sm" variant="ghost" disabled={spec.options.layout === 'crosstab'} onClick={() => setEdit('new')}><FileStack size={14} /> {t('subreports.add')}</Button>
      <SubreportDialog open={edit !== null} spec={spec} existing={edit === 'new' ? null : edit} onClose={() => setEdit(null)}
        onSave={(s) => set(subs.some((x) => x.id === s.id) ? subs.map((x) => (x.id === s.id ? s : x)) : [...subs, s])} />
    </div>
  );
}

function SubreportDialog({ open, spec, existing, onClose, onSave }: { open: boolean; spec: ReportSpec; existing: ReportSubreport | null; onClose: () => void; onSave: (s: ReportSubreport) => void }) {
  const blank = (): ReportSubreport => ({ id: uid('sub'), target: '', band: spec.groups.length ? 'footer' : 'detail', group: spec.groups.length ? spec.groups.length - 1 : undefined, params: [], pageBreak: 'none' });
  const [s, setS] = useState<ReportSubreport>(blank);
  const [browse, setBrowse] = useState(false);
  useEffect(() => {
    if (open) setS(existing ?? blank());
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, existing]);
  // the child's filters are what a parent field can set
  const child = useQuery({ queryKey: ['subreport-child', s.target], queryFn: () => readJsonFile<ReportSpec>(s.target), enabled: open && s.target.endsWith('.xtable'), retry: false });
  const filters = child.data?.filters ?? [];
  useEffect(() => {
    // a new sub-report maps each child filter to the parent field of the same column, when there is one
    if (!child.data || s.params.length) return;
    const fields = new Set([...spec.groups.map((g) => g.column), ...spec.columns.map((c) => c.column)]);
    const auto = child.data.filters.filter((f) => fields.has(f.column)).map((f) => ({ name: f.id, field: f.column }));
    if (auto.length) setS((x) => ({ ...x, params: auto }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [child.data]);
  const parentFields = [...spec.groups.map((g) => ({ value: g.column, label: g.caption })), ...spec.columns.map((c) => ({ value: c.column, label: c.caption }))];
  const places = [...spec.groups.flatMap((g, i) => [{ value: `${i}:header`, label: t('subreports.placeAbove', { group: g.caption }) }, { value: `${i}:footer`, label: t('subreports.placeBelow', { group: g.caption }) }]), { value: '-1:detail', label: t('subreports.placeUnder') }];
  const sameModel = !child.data || (child.data.domain === spec.domain);
  const problem = !s.target ? t('subreports.problems.target') : child.isError ? t('subreports.problems.unreadable') : !sameModel ? t('subreports.problems.model') : null;
  const mapped = (fid: string) => s.params.find((p) => p.name === fid)?.field ?? '';
  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title={existing ? t('subreports.editTitle') : t('subreports.addTitle')}
      description={t('subreports.description')} width={580}
      footer={<>
        <span className="mr-auto text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onSave(s); onClose(); }}>{existing ? t('common.save') : t('common.add')}</Button>
      </>}>
      <Field label={t('subreports.report')}>
        <div className="flex gap-1">
          <input className={inputCls} readOnly value={s.target} placeholder={t('subreports.choosePlaceholder')} />
          <Button size="sm" onClick={() => setBrowse(true)}>{t('common.browse')}</Button>
        </div>
      </Field>
      <div className="grid grid-cols-2 gap-2">
        <Field label={t('subreports.where')}><Select value={`${s.band === 'detail' ? -1 : s.group}:${s.band}`} onChange={(v) => { const [g, b] = v.split(':'); setS({ ...s, band: b as ReportSubreport['band'], group: b === 'detail' ? undefined : Number(g) }); }} options={places} /></Field>
        <Field label={t('subreports.pageBreak')}><Select value={s.pageBreak ?? 'none'} onChange={(pageBreak) => setS({ ...s, pageBreak: pageBreak as ReportSubreport['pageBreak'] })} options={[{ value: 'none', label: t('common.none') }, { value: 'before', label: t('subreports.before') }, { value: 'after', label: t('subreports.after') }]} /></Field>
      </div>
      <span className="mb-1 mt-2 block text-xs font-medium text-ink-soft">{t('subreports.filters')}</span>
      {filters.length === 0 && <p className="text-xs text-ink-faint">{s.target ? t('subreports.noFilters') : ''}</p>}
      {filters.map((f) => (
        <div key={f.id} className="mb-1 grid grid-cols-[1fr_auto_1fr] items-center gap-1 text-sm">
          <span className="truncate">{f.caption}</span>
          <span className="text-ink-faint">=</span>
          <Select value={mapped(f.id)} onChange={(field) => setS({ ...s, params: [...s.params.filter((p) => p.name !== f.id), ...(field ? [{ name: f.id, field }] : [])] })}
            options={[{ value: '', label: t('subreports.savedValue') }, ...parentFields]} />
        </div>
      ))}
      <FileDialog open={browse} onOpenChange={setBrowse} mode="open" extensions={['xtable']} title={t('subreports.dialogTitle')} initialPath={s.target || undefined}
        onChoose={(p) => { setS({ ...s, target: p, params: [] }); setBrowse(false); }} />
    </Modal>
  );
}
