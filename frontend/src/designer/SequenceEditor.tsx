/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { afterEdit } from './dataChange';
import type { DataSource, DesignerDocument, SequenceQuery } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { MAX_SEQUENCE_ROWS, defaultSequence, newSequenceSource, sequenceReason, sqlEditOp } from './dataSources';

const field = 'h-8 w-full rounded border border-line px-2 text-sm';

/**
 * The sequence data source editor (RD-13.3, CWBA-276): generated rows for each query: numbers (start, step, how many,
 * at most 10,000), true and false (with their texts), or the values of an array parameter.
 */
export function SequenceEditor({ doc, sourceId, edit, onClose }: {
  doc: DesignerDocument;
  sourceId: string | null;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState('');
  useEffect(() => {
    if (!sourceId) return;
    const s = sourceId === 'new' ? newSequenceSource((r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.sequence) return null;
  const seq = src.sequence;
  const q: SequenceQuery = seq.queries[active] ?? defaultSequence('number');
  const setQ = (next: SequenceQuery) => setSrc({ ...src, sequence: { queries: { ...seq.queries, [active]: next } } });
  const why = sequenceReason(q);
  const readOnly = q.kind === 'other';
  const apply = () => {
    for (const name of src.queries) {
      const w = sequenceReason(seq.queries[name] ?? defaultSequence('number'));
      if (w && seq.queries[name]?.kind !== 'other') {
        setActive(name);
        return toast(t('common.named', { name, problem: w }), 'error');
      }
    }
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('sequence.newTitle') : t('sequence.title', { name: src.label })} width={560}
      description={t('sequence.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply}>{t('common.apply')}</Button></>}>
      {src.queries.length > 1 && (
        <div role="tablist" aria-label={t('common.queries')} className="mb-2 flex flex-wrap gap-1">
          {src.queries.map((name) => (
            <button key={name} role="tab" aria-selected={name === active} onClick={() => setActive(name)}
              className={cx('rounded px-2 py-1 text-xs', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{name}</button>
          ))}
        </div>
      )}
      {readOnly ? <p role="note" className="text-xs text-[#7a5300]">{t('sequence.other', { name: active })}</p> : (
        <>
          <label className="mb-1 block text-xs font-medium" htmlFor="seq-kind">{t('sequence.rowsOf', { name: active })}</label>
          <select id="seq-kind" className={field} value={q.kind} onChange={(e) => setQ(defaultSequence(e.target.value as 'number' | 'boolean' | 'array'))}>
            <option value="number">{t('sequence.numbers')}</option>
            <option value="boolean">{t('sequence.booleans')}</option>
            <option value="array">{t('sequence.array')}</option>
          </select>
          {q.kind === 'number' && (
            <div className="mt-2 grid grid-cols-3 gap-2">
              <label className="text-xs">{t('sequence.start')}<input id="seq-start" className={field} value={q.start ?? ''} onChange={(e) => setQ({ ...q, start: e.target.value })} /></label>
              <label className="text-xs">{t('sequence.step')}<input id="seq-step" className={field} value={q.step ?? ''} onChange={(e) => setQ({ ...q, step: e.target.value })} /></label>
              <label className="text-xs">{t('sequence.howMany', { max: MAX_SEQUENCE_ROWS })}<input id="seq-limit" type="number" min={1} max={MAX_SEQUENCE_ROWS} className={field}
                value={q.limit ?? ''} onChange={(e) => setQ({ ...q, limit: Number(e.target.value) })} /></label>
              <label className="col-span-3 flex items-center gap-2 text-xs">
                <input type="checkbox" checked={q.ascending !== false} onChange={(e) => setQ({ ...q, ascending: e.target.checked })} /> {t('sequence.countUp')}
              </label>
            </div>
          )}
          {q.kind === 'boolean' && (
            <div className="mt-2 grid grid-cols-2 gap-2">
              <label className="text-xs">{t('sequence.trueText')}<input id="seq-true" className={field} value={q.trueText ?? ''} onChange={(e) => setQ({ ...q, trueText: e.target.value })} /></label>
              <label className="text-xs">{t('sequence.falseText')}<input id="seq-false" className={field} value={q.falseText ?? ''} onChange={(e) => setQ({ ...q, falseText: e.target.value })} /></label>
              <label className="col-span-2 flex items-center gap-2 text-xs">
                <input type="checkbox" checked={q.trueFirst !== false} onChange={(e) => setQ({ ...q, trueFirst: e.target.checked })} /> {t('sequence.trueFirst')}
              </label>
            </div>
          )}
          {q.kind === 'array' && (
            <div className="mt-2 grid grid-cols-2 gap-2">
              <label className="text-xs">{t('sequence.parameter')}
                <select id="seq-column" className={field} value={q.column ?? ''} onChange={(e) => setQ({ ...q, column: e.target.value })}>
                  <option value="">{t('sequence.choose')}</option>
                  {doc.parameters.map((p) => <option key={p.name} value={p.name}>{p.name}</option>)}
                </select>
              </label>
              <label className="text-xs">{t('sequence.columnName')}<input id="seq-label" className={field} value={q.label ?? ''} placeholder={q.column || ''} onChange={(e) => setQ({ ...q, label: e.target.value || null })} /></label>
            </div>
          )}
          <p className={cx('mt-2 text-xs', why ? 'text-danger' : 'text-ink-faint')}>{why ?? t('sequence.hint')}</p>
        </>
      )}
    </Modal>
  );
}
