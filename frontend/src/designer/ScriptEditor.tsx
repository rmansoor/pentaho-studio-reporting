/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { afterEdit } from './dataChange';
import type { DataSource, DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { newScriptSource, scriptReason, sqlEditOp } from './dataSources';

/**
 * The scriptable data source editor (RD-13.4, CWBA-277): for administrators, while scripting is allowed on the server.
 * The language (JavaScript or Groovy), the start and end scripts and each query's script. The web designer never runs
 * them; they run when the report is viewed, so preview in Report Designer.
 */
export function ScriptEditor({ doc, sourceId, edit, onClose }: {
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
    const s = sourceId === 'new' ? newScriptSource((r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.script) return null;
  const sc = src.script;
  const set = (p: Partial<typeof sc>) => setSrc({ ...src, script: { ...sc, ...p } });
  const why = scriptReason(sc);
  const lang = (sc.language ?? '').toLowerCase();
  const apply = () => {
    if (why) return toast(why, 'error');
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  const area = 'w-full rounded border border-line p-2 font-mono text-xs';
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('script.newTitle') : t('script.title', { name: src.label })} width={860}
      description={t('script.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply}>{t('common.apply')}</Button></>}>
      <p role="note" className="mb-2 text-xs text-[#7a5300]">{t('script.adminOnly')}</p>
      <label className="mb-1 block text-xs font-medium" htmlFor="script-language">{t('script.language')}</label>
      <select id="script-language" className={cx('h-8 rounded border px-2 text-sm', why ? 'border-danger' : 'border-line')} value={lang === 'javascript' || lang === 'groovy' ? lang : ''}
        onChange={(e) => set({ language: e.target.value })}>
        {lang !== 'javascript' && lang !== 'groovy' && <option value="">{t('script.chooseAnother', { name: sc.language ?? t('script.none') })}</option>}
        <option value="javascript">JavaScript</option>
        <option value="groovy">Groovy</option>
      </select>
      {why && <p className="mt-1 text-xs text-danger">{why}</p>}
      {src.queries.length > 1 && (
        <div role="tablist" aria-label={t('common.queries')} className="mb-2 mt-3 flex flex-wrap gap-1">
          {src.queries.map((name) => (
            <button key={name} role="tab" aria-selected={name === active} onClick={() => setActive(name)}
              className={cx('rounded px-2 py-1 text-xs', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{name}</button>
          ))}
        </div>
      )}
      <label className="mb-1 mt-3 block text-xs font-medium" htmlFor="script-query">{t('script.scriptOf', { name: active })}</label>
      <textarea id="script-query" className={cx(area, 'h-48')} spellCheck={false} value={sc.queries[active] ?? ''}
        onChange={(e) => set({ queries: { ...sc.queries, [active]: e.target.value } })} />
      <details className="mt-2 text-xs">
        <summary className="cursor-pointer text-ink-soft">{t('script.startEnd')}</summary>
        <label className="mb-1 mt-2 block font-medium" htmlFor="script-init">{t('script.init')}</label>
        <textarea id="script-init" className={cx(area, 'h-24')} spellCheck={false} value={sc.init ?? ''} onChange={(e) => set({ init: e.target.value || null })} />
        <label className="mb-1 mt-2 block font-medium" htmlFor="script-shutdown">{t('script.shutdown')}</label>
        <textarea id="script-shutdown" className={cx(area, 'h-24')} spellCheck={false} value={sc.shutdown ?? ''} onChange={(e) => set({ shutdown: e.target.value || null })} />
      </details>
    </Modal>
  );
}
