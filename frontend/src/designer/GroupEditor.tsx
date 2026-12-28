/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ArrowDown, ArrowUp, Plus, Trash2, X } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { fieldsApi, type DesignerDocument } from './designerApi';
import { groupChain, groupsReason, newGroup, regroup, specsOf, type GroupSpec } from './groups';
import { isUnsaved } from './subreports';
import type { Op, Edited } from './ops';
import { elementsTexts as t } from '../i18n/elements';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * RD-5.1 (CWBA-254): the report's groups, outermost first: add, remove and reorder them (the order is the nesting),
 * the fields each breaks on, and their header and footer options. The query sorts the rows; groups only compare.
 */
export function GroupEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const [specs, setSpecs] = useState<GroupSpec[]>([]);
  const [sel, setSel] = useState(0);
  const [adding, setAdding] = useState('');
  const active = doc.report.query ?? null;
  const fields = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), enabled: open, staleTime: Infinity, retry: false });
  useEffect(() => {
    if (open) {
      setSpecs(specsOf(doc.report));
      setSel(0);
      setAdding('');
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!open) return null;
  // RD-6.1: a new sub-report keeps its one group until the report is saved
  const unsaved = isUnsaved(doc.focus);
  const editable = !!groupChain(doc.report) && !unsaved;
  const s = specs[sel];
  const set = (patch: Partial<GroupSpec>) => setSpecs(specs.map((x, i) => (i === sel ? { ...x, ...patch } : x)));
  const move = (d: number) => {
    const j = sel + d;
    if (j < 0 || j >= specs.length) return;
    const n = [...specs];
    [n[sel], n[j]] = [n[j], n[sel]];
    setSpecs(n);
    setSel(j);
  };
  const choices = (fields.data?.fields ?? []).filter((f) => f.source !== 'environment' && !s?.fields.includes(f.name));
  const apply = () => {
    const why = groupsReason(specs);
    if (why) return toast(why, 'error');
    if (JSON.stringify(specs) === JSON.stringify(specsOf(doc.report))) return onClose();
    if (edit({ kind: 'groups', report: doc.report.id, rootGroup: regroup(doc.report, specs) }) !== false) onClose();
  };
  const check = (key: keyof GroupSpec, text: string) => s && (
    <label className="flex items-center gap-1"><input type="checkbox" checked={s[key] as boolean} onChange={(e) => set({ [key]: e.target.checked })} /> {text}</label>
  );
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={t('groups.title')} width={820}
      description={t('groups.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('groups.cancel')}</Button><Button onClick={apply} disabled={!editable}>{t('groups.apply')}</Button></>}>
      {!editable ? <p className="text-sm text-ink-soft">{unsaved ? t('groups.unsaved') : t('groups.crosstab')}</p> : (
      <div className="grid grid-cols-[230px_minmax(0,1fr)] gap-4">
        <section aria-label={t('groups.list')} className="flex flex-col gap-1">
          <div><Button size="sm" variant="ghost" onClick={() => { setSpecs([...specs, newGroup(specs.map((x) => x.name))]); setSel(specs.length); }}><Plus size={13} /> {t('groups.group')}</Button></div>
          <ul role="listbox" aria-label={t('groups.title')} className="flex flex-col">
            {specs.map((x, i) => (
              <li key={x.id} role="option" aria-selected={i === sel} onClick={() => setSel(i)} style={{ paddingLeft: 8 + i * 10 }}
                className={cx('flex cursor-pointer items-center gap-1 rounded py-1 pr-2 text-sm', i === sel ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                <span className="min-w-0 flex-1 truncate">{x.name || t('groups.noName')}</span>
                <span className="truncate text-xs text-ink-faint">{x.fields.join(', ') || t('groups.wholeReport')}</span>
              </li>
            ))}
          </ul>
          {s && (
            <div className="flex gap-1">
              <button aria-label={t('groups.moveOut')} title={t('groups.moveOutTitle')} disabled={sel === 0} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(-1)}><ArrowUp size={13} /></button>
              <button aria-label={t('groups.moveIn')} title={t('groups.moveInTitle')} disabled={sel === specs.length - 1} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(1)}><ArrowDown size={13} /></button>
              <button aria-label={t('groups.delete', { name: s.name || t('groups.theGroup') })} title={t('groups.deleteTitle')} disabled={specs.length === 1}
                className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger disabled:opacity-30"
                onClick={() => { setSpecs(specs.filter((_, i) => i !== sel)); setSel(Math.max(0, sel - 1)); }}><Trash2 size={13} /></button>
            </div>
          )}
        </section>
        {s && (
          <section aria-label={t('groups.section', { name: s.name })} className="flex flex-col gap-3">
            <label className={label}>{t('groups.name')}<input aria-label={t('groups.name')} className={input} value={s.name} onChange={(e) => set({ name: e.target.value })} /></label>
            <div className={label}>
              {t('groups.fields')}
              <ul aria-label={t('groups.groupFields')} className="flex flex-wrap gap-1">
                {s.fields.length === 0 && <li className="text-xs text-ink-faint">{t('groups.noFields')}</li>}
                {s.fields.map((f) => (
                  <li key={f} className="flex items-center gap-1 rounded border border-line px-1.5 py-0.5 font-mono text-xs text-ink">
                    {f}<button aria-label={t('groups.remove', { field: f })} className="text-ink-faint hover:text-danger" onClick={() => set({ fields: s.fields.filter((x) => x !== f) })}><X size={11} /></button>
                  </li>
                ))}
              </ul>
              <div className="flex gap-1">
                <select aria-label={t('groups.addField')} className={input} value={adding} onChange={(e) => setAdding(e.target.value)}>
                  <option value="">{fields.isLoading ? t('groups.reading') : t('groups.chooseField')}</option>
                  {choices.map((f) => <option key={f.name} value={f.name}>{f.label ? `${f.label} (${f.name})` : f.name}</option>)}
                </select>
                <Button size="sm" variant="ghost" disabled={!adding} onClick={() => { set({ fields: [...s.fields, adding] }); setAdding(''); }}><Plus size={13} /> {t('groups.add')}</Button>
              </div>
            </div>
            <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">{t('groups.header')}</legend>
              {check('repeatHeader', t('groups.repeat'))}{check('stickyHeader', t('groups.sticky'))}{check('breakBefore', t('groups.breakBefore'))}
            </fieldset>
            <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">{t('groups.footer')}</legend>
              {check('repeatFooter', t('groups.repeat'))}{check('stickyFooter', t('groups.sticky'))}{check('breakAfter', t('groups.breakAfter'))}
            </fieldset>
            <div className="text-sm">{check('keepTogether', t('groups.keepTogether'))}</div>
            {!s.id.startsWith('new:') && <p className="text-xs text-ink-faint">{t('groups.deleting')}</p>}
          </section>
        )}
      </div>
      )}
    </Modal>
  );
}
