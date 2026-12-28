/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { afterEdit } from './dataChange';
import type { CdaQuery, DataSource, DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { cdaIdReason, cdaPathReason, newCdaSource, nameReason, sqlEditOp } from './dataSources';

const field = 'h-8 w-full rounded border px-2 text-sm';

/**
 * The CDA data source editor (RD-13.3, CWBA-276): a CDA file in the repository and, per query, the file's query id
 * and the report fields given to its parameters. The server's own CDA plugin runs it as the signed-in user; a source
 * that calls another server is shown read-only.
 */
export function CdaEditor({ doc, sourceId, edit, onClose }: {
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
    const s = sourceId === 'new' ? newCdaSource('', (r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.cda) return null;
  const cda = src.cda;
  const remote = !!cda.remote;
  const q: CdaQuery = cda.queries[active] ?? { id: '', parameters: [] };
  const setQ = (next: CdaQuery) => setSrc({ ...src, cda: { ...cda, queries: { ...cda.queries, [active]: next } } });
  const why = cdaPathReason(cda.path);
  const apply = () => {
    if (why) return toast(why, 'error');
    for (const name of src.queries) {
      const e = cda.queries[name] ?? { id: '', parameters: [] };
      const w = cdaIdReason(e.id) ?? e.parameters.map((p) => nameReason(p.field, []) ?? cdaIdReason(p.name)).find(Boolean) ?? null;
      if (w) {
        setActive(name);
        return toast(t('common.named', { name, problem: w }), 'error');
      }
    }
    afterEdit(edit(sqlEditOp(r, { ...src, cda: { ...cda, path: cda.path.trim() } }, {})), onClose);
  };
  const setParam = (i: number, p: { field: string; name: string }) => setQ({ ...q, parameters: q.parameters.map((x, j) => (j === i ? p : x)) });
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('cda.newTitle') : t('cda.title', { name: src.label })} width={720}
      description={t('cda.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply} disabled={remote}>{t('common.apply')}</Button></>}>
      {remote && <p role="note" className="mb-2 text-xs text-[#7a5300]">{t('cda.remote')}</p>}
      <fieldset disabled={remote}>
        <label className="mb-1 block text-xs font-medium" htmlFor="cda-path">{t('cda.file')}</label>
        <input id="cda-path" aria-invalid={!!why} className={cx(field, why ? 'border-danger' : 'border-line')} value={cda.path ?? ''} placeholder="/public/sales/orders.cda"
          onChange={(e) => setSrc({ ...src, cda: { ...cda, path: e.target.value } })} />
        <p className={cx('mb-3 mt-1 text-xs', why ? 'text-danger' : 'text-ink-faint')}>{why ?? t('cda.fileHint')}</p>
        {src.queries.length > 1 && (
          <div role="tablist" aria-label={t('common.queries')} className="mb-2 flex flex-wrap gap-1">
            {src.queries.map((name) => (
              <button key={name} type="button" role="tab" aria-selected={name === active} onClick={() => setActive(name)}
                className={cx('rounded px-2 py-1 text-xs', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{name}</button>
            ))}
          </div>
        )}
        <label className="mb-1 block text-xs font-medium" htmlFor="cda-id">{t('cda.queryId', { name: active })}</label>
        <input id="cda-id" className={cx(field, 'border-line')} value={q.id} placeholder="1" onChange={(e) => setQ({ ...q, id: e.target.value })} />
        <h4 className="mb-1 mt-3 flex items-center justify-between text-xs font-medium">{t('cda.parameters')}
          <button type="button" className="text-xs text-ink-faint hover:text-ink" onClick={() => setQ({ ...q, parameters: [...q.parameters, { field: '', name: '' }] })}>{t('cda.addParameter')}</button>
        </h4>
        {q.parameters.length === 0 && <p className="text-xs text-ink-faint">{t('cda.noParameters')}</p>}
        {q.parameters.map((p, i) => (
          <div key={i} className="mb-1 grid grid-cols-[1fr_1fr_auto] gap-2">
            <input aria-label={t('cda.parameterName', { n: i + 1 })} className={cx(field, 'border-line')} value={p.name} placeholder={t('cda.cdaParameter')} onChange={(e) => setParam(i, { ...p, name: e.target.value })} />
            <input aria-label={t('cda.parameterField', { n: i + 1 })} className={cx(field, 'border-line')} value={p.field} placeholder={t('cda.reportField')} list="cda-fields"
              onChange={(e) => setParam(i, { ...p, field: e.target.value })} />
            <button type="button" aria-label={t('cda.removeParameter', { n: i + 1 })} className="text-xs text-ink-faint hover:text-danger" onClick={() => setQ({ ...q, parameters: q.parameters.filter((_, j) => j !== i) })}>{t('cda.remove')}</button>
          </div>
        ))}
        <datalist id="cda-fields">{doc.parameters.map((p) => <option key={p.name} value={p.name} />)}</datalist>
      </fieldset>
    </Modal>
  );
}
