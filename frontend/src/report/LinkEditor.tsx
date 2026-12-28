/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Link2, Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Field, IconButton, Modal, Select, inputCls } from '@studio/common/components/ui';
import type { DrillLink, ReportSpec } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

const EXT: Record<DrillLink['type'], string[]> = { studio: ['xtable', 'xview', 'xboard'], prpt: ['prpt'], url: [] };

/** CWBA-101: a "Link…" button that edits a column's or group's drill link. */
export function LinkButton({ spec, link, onChange, defaultField }: { spec: ReportSpec; link?: DrillLink; onChange: (l: DrillLink | undefined) => void; defaultField: string }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button size="sm" variant="ghost" onClick={() => setOpen(true)}><Link2 size={14} /> {link ? t('link.edit') : t('link.link')}</Button>
      <LinkDialog open={open} onClose={() => setOpen(false)} spec={spec} link={link} onChange={onChange} defaultField={defaultField} />
    </>
  );
}

function LinkDialog({ open, onClose, spec, link, onChange, defaultField }: { open: boolean; onClose: () => void; spec: ReportSpec; link?: DrillLink; onChange: (l: DrillLink | undefined) => void; defaultField: string }) {
  const fields = [...spec.groups.map((g) => ({ value: g.column, label: g.caption })), ...spec.columns.map((c) => ({ value: c.column, label: c.caption }))];
  const [l, setL] = useState<DrillLink>({ type: 'studio', target: '', params: [] });
  const [browse, setBrowse] = useState(false);
  useEffect(() => {
    // a new link passes this field under its own name: a Studio report filters on it
    if (open) setL(link ?? { type: 'studio', target: '', params: [{ name: defaultField, field: defaultField }] });
  }, [open, link, defaultField]);
  const params = l.params ?? [];
  const setParam = (i: number, p: Partial<{ name: string; field: string }>) => setL({ ...l, params: params.map((x, j) => (j === i ? { ...x, ...p } : x)) });
  const problem = !l.target.trim() ? t('link.problems.target')
    : l.type === 'url' && !/^https?:\/\/.+/i.test(l.target.trim()) ? t('link.problems.url')
      : params.some((p) => !p.name.trim()) ? t('link.problems.name') : null;
  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={t('link.title')}
      description={t('link.description')}
      width={560}
      footer={<>
        {link && <Button variant="ghost" className="mr-auto" onClick={() => { onChange(undefined); onClose(); }}>{t('link.remove')}</Button>}
        <span className="text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onChange({ ...l, target: l.target.trim(), params: params.length ? params : undefined }); onClose(); }}>{t('common.save')}</Button>
      </>}
    >
      <div className="grid grid-cols-[160px_1fr] gap-2">
        <Field label={t('link.opens')}><Select value={l.type} onChange={(type) => setL({ ...l, type, target: '' })} options={[{ value: 'studio', label: t('link.studio') }, { value: 'prpt', label: t('link.prpt') }, { value: 'url', label: t('link.url') }]} /></Field>
        <Field label={l.type === 'url' ? t('link.urlLabel') : t('link.file')}>
          <div className="flex gap-1">
            <input className={inputCls} value={l.target} placeholder={l.type === 'url' ? 'https://…' : '/home/…'} onChange={(e) => setL({ ...l, target: e.target.value })} />
            {l.type !== 'url' && <Button size="sm" onClick={() => setBrowse(true)}>{t('common.browse')}</Button>}
          </div>
        </Field>
      </div>
      <span className="mb-1 mt-2 block text-xs font-medium text-ink-soft">{t('link.fromRow')}</span>
      {params.map((p, i) => (
        <div key={i} className="mb-1 flex items-center gap-1">
          <input className={inputCls} aria-label={t('link.parameterName')} value={p.name} onChange={(e) => setParam(i, { name: e.target.value })} />
          <span className="text-ink-faint">=</span>
          <Select value={p.field} onChange={(field) => setParam(i, { field })} options={fields} />
          <IconButton label={t('common.removeParameter')} onClick={() => setL({ ...l, params: params.filter((_, j) => j !== i) })}><Trash2 size={13} /></IconButton>
        </div>
      ))}
      <Button size="sm" variant="ghost" onClick={() => setL({ ...l, params: [...params, { name: defaultField, field: defaultField }] })}><Plus size={13} /> {t('common.addParameter')}</Button>
      <p className="mt-2 text-xs text-ink-faint">
        {l.type === 'studio'
          ? t('link.studioHint')
          : l.type === 'prpt' ? t('link.prptHint') : t('link.urlHint')}
      </p>
      <FileDialog open={browse} onOpenChange={setBrowse} mode="open" extensions={EXT[l.type]} title={t('link.linkTo')} initialPath={l.target || undefined} onChoose={(p) => { setL({ ...l, target: p }); setBrowse(false); }} />
    </Modal>
  );
}
