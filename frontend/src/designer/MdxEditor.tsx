/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Lock, Plus } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { sourcesApi } from '@studio/common/lib/api';
import { ApprovedSourceSelect, CantWriteQueries, QueryPanel } from '@studio/common/report/QueryPanel';
import { fieldsApi, type DataSource, type DesignerDocument, type MdxSource, type QueryPreview } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { approvedCatalog, mdxParameter, nameReason, newMdxSource, newOlap4jSource, sqlEditOp, withMode } from './dataSources';

/**
 * The Mondrian (MDX) editor (RD-3.4, CWBA-248): an MDX data source's catalog (an approved Mondrian schema; its
 * connection follows it), its mode (banded, denormalized, legacy banded), and its queries' MDX with Parameter() for
 * the report's parameters, with a test run on the server as the signed-in user. Scripts are shown read-only.
 */
export function MdxEditor({ doc, sourceId, edit, onClose }: {
  doc: DesignerDocument;
  sourceId: string | null;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const access = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: !!sourceId, staleTime: 60_000 });
  const catalogs = (access.data?.approved.olap ?? []).map((c) => c.name);
  const mayWrite = !!access.data?.author;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState('');
  const [result, setResult] = useState<QueryPreview | null>(null);
  const [testing, setTesting] = useState(false);
  /** RD-13.3: a new source through olap4j (Mondrian's driver; the server makes the connection from the catalog). */
  const [olap4j, setOlap4j] = useState(false);
  useEffect(() => {
    if (!sourceId) return;
    const s = sourceId === 'new' ? null : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
    setResult(null);
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId) return null;
  if (!src) {
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries);
    return (
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={t('mdx.newTitle')} width={520} description={t('mdx.chooseCatalog')}>
        {access.isLoading && <p className="text-sm text-ink-soft">{t('mdx.loadingCatalogs')}</p>}
        {!access.isLoading && !catalogs.length && <p className="text-sm text-ink-soft">{t('mdx.noCatalogs')}</p>}
        <label className="mb-2 flex items-center gap-2 text-xs">
          <input type="checkbox" checked={olap4j} onChange={(e) => setOlap4j(e.target.checked)} /> {t('mdx.throughOlap4j')}
        </label>
        <div className="flex flex-col gap-1">
          {catalogs.map((c) => (
            <button key={c} className="rounded border border-line px-3 py-2 text-left text-sm hover:border-accent" disabled={!mayWrite}
              onClick={() => { const s = olap4j ? newOlap4jSource(c, taken) : newMdxSource(c, taken); setSrc(s); setActive(s.queries[0]); }}>{c}</button>
          ))}
        </div>
      </Modal>
    );
  }
  const m = src.mdx;
  if (!m) return null;
  const setM = (p: Partial<MdxSource>) => setSrc({ ...src, mdx: { ...m, ...p } });
  const setText = (t: string) => setM({ texts: { ...m.texts, [active]: t } });
  const scripted = m.globalScript ?? m.scripts[active];
  const known = approvedCatalog(m.catalog, catalogs);
  const madeHere = m.family === 'olap4j' && !!m.serverMade;
  const readOnly = !mayWrite || (m.family !== 'mondrian' && !madeHere);
  const addQuery = () => {
    let n = src.queries.length + 1;
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries).concat(src.queries);
    while (taken.includes(`Query ${n}`)) n++;
    const name = `Query ${n}`;
    setSrc({ ...src, queries: [...src.queries, name], mdx: { ...m, texts: { ...m.texts, [name]: '' } } });
    setActive(name);
  };
  const test = async () => {
    setTesting(true);
    setResult(null);
    try {
      // CWBA-1346: a source not saved yet goes with the request; the server builds it as Apply would and checks it
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: m.texts[active] ?? '',
        ...(src.id.startsWith('d') ? {} : { newSource: src }) }));
    } catch (e) {
      setResult({ query: active, notes: [], error: (e as Error).message });
    } finally {
      setTesting(false);
    }
  };
  const apply = () => {
    const why = src.queries.map((q) => nameReason(q, src.queries.filter((x) => x !== q))).find(Boolean)
      ?? (!known && m.catalog !== (r.dataSources ?? []).find((x) => x.id === src.id)?.mdx?.catalog ? t('mdx.chooseApproved') : null);
    if (why) return toast(why, 'error');
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('mdx.newTitle') : t('mdx.title', { name: src.label })} width={960}
      description={t('mdx.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply} disabled={readOnly}>{t('common.apply')}</Button></>}>
      {!access.isLoading && !mayWrite && (
        <CantWriteQueries />
      )}
      {m.family === 'olap4j' && madeHere && <p role="note" className="mb-2 text-xs text-ink-faint">{t('mdx.olap4jHere')}</p>}
      {m.family === 'olap4j' && !madeHere && <p role="note" className="mb-2 text-xs text-[#7a5300]">{t('mdx.olap4jElsewhere')}</p>}
      <div className="grid grid-cols-[220px_minmax(0,1fr)] gap-4">
        <section aria-label={t('mdx.connection')} className="flex flex-col gap-2">
          <ApprovedSourceSelect label={t('mdx.catalog')} what="catalogs" value={known ?? m.catalog ?? ''} approved={access.data?.approved.olap ?? []} loading={access.isLoading} disabled={readOnly || (m.family === 'olap4j' && !src.id.startsWith('new'))} onChange={(catalog) => setM({ catalog })} />
          {m.cubeFile && <span className="text-xs text-ink-faint">{t('mdx.schemaFile', { file: m.cubeFile })}</span>}
          {m.jndi && <span className="text-xs text-ink-faint">{t('mdx.connectionName', { name: m.jndi })}</span>}
          <fieldset className="flex flex-col gap-0.5 text-xs" aria-label={t('mdx.mode')} disabled={readOnly || (m.family === 'olap4j' && !src.id.startsWith('new'))}>
            <legend className="text-ink-soft">{t('mdx.mode')}</legend>
            {(['banded', 'denormalized', 'legacy'] as const).map((md) => (
              <label key={md} className="flex items-center gap-1"><input type="radio" name="mdx-mode" checked={m.mode === md} onChange={() => setSrc(withMode(src, md))} />
                {md === 'banded' ? t('mdx.banded') : md === 'denormalized' ? t('mdx.denormalized') : t('mdx.legacy')}</label>
            ))}
          </fieldset>
          <h3 className="mt-1 flex items-center justify-between text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('common.queries')}
            {!readOnly && <button aria-label={t('common.addQuery')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label={t('common.queries')}>
            {src.queries.map((q) => (
              <li key={q} role="option" aria-selected={q === active} onClick={() => { setActive(q); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', q === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {q}{(m.scripts[q] || m.globalScript) && <span className="ml-1 text-xs text-[#7a5300]">{t('common.script')}</span>}
              </li>
            ))}
          </ul>
        </section>
        <section aria-label={t('common.queryLabel', { name: active })} className="flex min-w-0 flex-col gap-2">
          {scripted && <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" /> {t('mdx.script', { language: scripted })}</p>}
          <QueryPanel language="MDX" text={m.texts[active] ?? ''} onChange={setText} readOnly={readOnly} rows={16} parameters={doc.parameters.map((p) => ({ name: p.name, insert: mdxParameter(p.name, p.valueType) }))}
            onRun={() => void test()} running={testing} canRun={mayWrite && !scripted && !readOnly} result={result}
            runHint={t('mdx.runHint')} />
        </section>
      </div>
    </Modal>
  );
}
