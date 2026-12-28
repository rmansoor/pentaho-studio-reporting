/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Plus, X } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { afterEdit } from './dataChange';
import type { DataSource, DesignerDocument, PdiQuery } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { newPdiSource, pdiPathReason, sqlEditOp } from './dataSources';

const field = 'h-8 w-full rounded border border-line px-2 text-sm';

/**
 * The PDI data source editor (RD-13.1, CWBA-274), for administrators: per query, a transformation in the repository,
 * the step whose rows the report reads, and the values the transformation is given: arguments and named parameters,
 * each a field ([CUSTOMER]) or a formula. Applying approves the transformation's current version; the server checks
 * the transformation policy (the administrators' folder, administrator-only permissions, no code steps unless allowed).
 */
export function PdiEditor({ doc, sourceId, edit, onClose }: {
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
    const s = sourceId === 'new' ? newPdiSource('', (r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.pdi) return null;
  const pdi = src.pdi;
  const q: PdiQuery = pdi.queries[active] ?? { kind: 'file', file: '', step: '', arguments: [], parameters: [] };
  const setQ = (next: PdiQuery) => setSrc({ ...src, pdi: { queries: { ...pdi.queries, [active]: next } } });
  const why = pdiPathReason(q.file ?? '');
  const args = q.arguments ?? [];
  const params = q.parameters ?? [];
  const apply = () => {
    for (const name of src.queries) {
      const each = pdi.queries[name] ?? { kind: 'file' };
      const problem = pdiPathReason(each.file ?? '') ?? (!(each.step ?? '').trim() ? t('pdi.chooseStep') : null)
        ?? ((each.arguments ?? []).some((a) => !a.trim()) || (each.parameters ?? []).some((p) => !p.name.trim() || !p.formula.trim()) ? t('pdi.giveValues') : null);
      if (problem) {
        setActive(name);
        return toast(t('common.named', { name, problem }), 'error');
      }
    }
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('pdi.newTitle') : t('pdi.title', { name: src.label })} width={760}
      description={t('pdi.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply}>{t('common.apply')}</Button></>}>
      {src.queries.length > 1 && (
        <div role="tablist" aria-label={t('common.queries')} className="mb-2 flex flex-wrap gap-1">
          {src.queries.map((name) => (
            <button key={name} role="tab" aria-selected={name === active} onClick={() => setActive(name)}
              className={cx('rounded px-2 py-1 text-xs', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{name}</button>
          ))}
        </div>
      )}
      <label className="mb-1 block text-xs font-medium" htmlFor="pdi-file">{t('pdi.transformation')}</label>
      <input id="pdi-file" aria-invalid={!!why} className={cx(field, why && 'border-danger')} value={q.file ?? ''} placeholder="/public/datasets/transformations/sales.ktr"
        onChange={(e) => setQ({ ...q, file: e.target.value })} />
      <p className={cx('mb-3 mt-1 text-xs', why ? 'text-danger' : 'text-ink-faint')}>{why ?? t('pdi.fileHint')}</p>
      <label className="mb-1 block text-xs font-medium" htmlFor="pdi-step">{t('pdi.step')}</label>
      <input id="pdi-step" className={field} value={q.step ?? ''} placeholder="Output" onChange={(e) => setQ({ ...q, step: e.target.value })} />
      <p className="mb-3 mt-1 text-xs text-ink-faint">{t('pdi.stepHint')}</p>

      <h4 className="mb-1 text-xs font-medium">{t('pdi.arguments')}</h4>
      {args.map((a, i) => (
        <div key={i} className="mb-1 flex items-center gap-1">
          <input aria-label={t('pdi.argument', { n: i + 1 })} className={field} value={a} placeholder={t('pdi.argumentExample', { field: '[CUSTOMER]', formula: '=[YEAR] + 1' })}
            onChange={(e) => setQ({ ...q, arguments: args.map((x, j) => (j === i ? e.target.value : x)) })} />
          <button aria-label={t('pdi.removeArgument', { n: i + 1 })} className="text-ink-faint hover:text-danger" onClick={() => setQ({ ...q, arguments: args.filter((_, j) => j !== i) })}><X size={13} /></button>
        </div>
      ))}
      <Button size="sm" variant="ghost" onClick={() => setQ({ ...q, arguments: [...args, ''] })}><Plus size={13} /> {t('pdi.addArgument')}</Button>

      <h4 className="mb-1 mt-3 text-xs font-medium">{t('pdi.parameters')}</h4>
      {params.map((p, i) => (
        <div key={i} className="mb-1 flex items-center gap-1">
          <input aria-label={t('pdi.parameterName', { n: i + 1 })} className={cx(field, 'w-1/3')} value={p.name} placeholder="REGION"
            onChange={(e) => setQ({ ...q, parameters: params.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} />
          <input aria-label={t('pdi.parameterValue', { n: i + 1 })} className={field} value={p.formula} placeholder="[Region]"
            onChange={(e) => setQ({ ...q, parameters: params.map((x, j) => (j === i ? { ...x, formula: e.target.value } : x)) })} />
          <button aria-label={t('pdi.removeParameter', { n: i + 1 })} className="text-ink-faint hover:text-danger" onClick={() => setQ({ ...q, parameters: params.filter((_, j) => j !== i) })}><X size={13} /></button>
        </div>
      ))}
      <Button size="sm" variant="ghost" onClick={() => setQ({ ...q, parameters: [...params, { name: '', formula: '' }] })}><Plus size={13} /> {t('pdi.addParameter')}</Button>
    </Modal>
  );
}
