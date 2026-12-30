/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ArrowDown, ArrowUp, Lock, Plus, Trash2, X } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import { QueryRows, QueryRun } from '@studio/common/report/QueryPanel';
import type { MetaColumn, ReportFilter } from '@studio/common/lib/types';
import { ReportFilterDialog } from '../report/ReportFilterDialog';
import { fieldsApi, type DataSource, type DesignerDocument, type MqlQuery, type QueryPreview } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { emptyMqlQuery, filterText, mqlReason, newMqlSource, sqlEditOp, startModel } from './dataSources';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink disabled:bg-sunken disabled:text-ink-soft';
const small = 'h-7 rounded border border-line bg-surface px-1 text-xs';

/**
 * The Metadata (MQL) editor (RD-3.3, CWBA-247): Quick report's query builder for a Metadata data source's queries
 * (model, columns with totals, filters with values or a parameter, sorts), which the server turns into MQL, or the
 * raw MQL for queries the builder can't show. A test run builds and runs the query on the server as the signed-in
 * user. Scripts are shown read-only; the source's domain stays as it is.
 */
export function MqlEditor({ doc, sourceId, edit, onClose }: {
  doc: DesignerDocument;
  /** The source to edit, or 'new' for a new Metadata data source. */
  sourceId: string | null;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const access = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: !!sourceId, staleTime: 60_000 });
  const models = useQuery({ queryKey: ['metaModels'], queryFn: metaApi.models, enabled: !!sourceId, staleTime: 600_000 });
  const mayWrite = !!access.data?.author;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState('');
  const [result, setResult] = useState<(QueryPreview & { mql?: string }) | null>(null);
  const [testing, setTesting] = useState(false);
  const [filterFor, setFilterFor] = useState<{ column: MetaColumn; index: number | null } | null>(null);
  useEffect(() => {
    if (!sourceId) return;
    const s = sourceId === 'new' ? null : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    // a source with no query yet (a blank canvas on a model): its first query, on the model the report was started on
    if (s?.mql && s.queries.length === 0) {
      const taken = (r.dataSources ?? []).flatMap((x) => x.queries);
      let n = 1;
      while (taken.includes(`Query ${n}`)) n++;
      const name = `Query ${n}`;
      s.queries = [name];
      s.mql = { ...s.mql, texts: { [name]: '' }, builder: { [name]: emptyMqlQuery(s.mql.domain, startModel(r, s.mql.domain) ?? '') } };
    }
    // CWBA-1272: a query with nothing in it yet (one added in the data sources panel) opens in the builder, not as MQL
    if (s?.mql) {
      const empty = s.queries.filter((name) => !s.mql!.builder[name] && !(s.mql!.texts[name] ?? '').trim());
      if (empty.length) {
        const builder = { ...s.mql.builder };
        for (const name of empty) builder[name] = emptyMqlQuery(s.mql.domain, startModel(r, s.mql.domain) ?? '');
        s.mql = { ...s.mql, builder };
      }
    }
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
    setResult(null);
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  const m = src?.mql;
  const q: MqlQuery | null = m && active ? m.builder[active] ?? null : null;
  const model = useQuery({
    queryKey: ['metaModel', q?.domain, q?.model], queryFn: () => metaApi.model(q!.domain, q!.model), enabled: !!q?.model, staleTime: 600_000,
  });
  const columns = useMemo(() => (model.data?.categories ?? []).flatMap((c) => c.columns.map((col) => ({ ...col, category: c.id }))), [model.data]);
  // a builder query with no model yet: the domain's only model, when it has just one (CWBA-1272)
  const onlyModel = m ? (models.data ?? []).filter((mm) => mm.domain === m.domain) : [];
  const fillModel = q && !q.model && onlyModel.length === 1 ? onlyModel[0].model : null;
  useEffect(() => {
    if (!fillModel || !src?.mql) return;
    setSrc({ ...src, mql: { ...src.mql, builder: { ...src.mql.builder, [active]: emptyMqlQuery(src.mql.domain, fillModel) } } });
  }, [fillModel, active]); // eslint-disable-line react-hooks/exhaustive-deps
  const byId = (id: string) => columns.find((c) => c.id === id);
  const label = (id: string) => byId(id)?.name ?? id;
  if (!sourceId) return null;

  // a new source: choose the model first (its domain becomes the source's)
  if (!src) {
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries);
    return (
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={t('mql.newTitle')} width={620}
        description={t('mql.chooseModel')}>
        {models.isLoading && <p className="text-sm text-ink-soft">{t('mql.loadingModels')}</p>}
        <div className="grid gap-2 sm:grid-cols-2">
          {models.data?.map((mm) => (
            <button key={`${mm.domain}/${mm.model}`} className="rounded-lg border border-line p-3 text-left hover:border-accent"
              onClick={() => { const s = newMqlSource(mm.domain, mm.model, taken); setSrc(s); setActive(s.queries[0]); }}>
              <span className="block font-medium">{mm.name}</span><span className="block text-xs text-ink-soft">{mm.domain}</span>
            </button>
          ))}
        </div>
      </Modal>
    );
  }
  if (!m) return null;
  const setQ = (next: MqlQuery | null) => setSrc({ ...src, mql: { ...m, builder: { ...m.builder, [active]: next } } });
  const patch = (p: Partial<MqlQuery>) => q && setQ({ ...q, ...p });
  const setText = (t: string) => setSrc({ ...src, mql: { ...m, texts: { ...m.texts, [active]: t } } });
  const scripted = m.globalScript ?? m.scripts[active];
  const readOnly = !mayWrite;
  const domainModels = (models.data ?? []).filter((mm) => mm.domain === m.domain);
  const move = <T,>(list: T[], i: number, d: number) => { const l = [...list]; const [x] = l.splice(i, 1); l.splice(i + d, 0, x); return l; };
  const addQuery = () => {
    let n = src.queries.length + 1;
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries).concat(src.queries);
    while (taken.includes(`Query ${n}`)) n++;
    const name = `Query ${n}`;
    setSrc({ ...src, queries: [...src.queries, name], mql: { ...m, texts: { ...m.texts, [name]: '' }, builder: { ...m.builder, [name]: emptyMqlQuery(m.domain, startModel(r, m.domain) ?? domainModels[0]?.model ?? '') } } });
    setActive(name);
  };
  const test = async () => {
    setTesting(true);
    setResult(null);
    try {
      // CWBA-1346: a source not saved yet goes with the request; the server builds it as Apply would and checks it
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: m.texts[active] ?? '', ...(q ? { builder: q } : {}),
        ...(src.id.startsWith('d') ? {} : { newSource: src }) }));
    } catch (e) {
      setResult({ query: active, notes: [], error: (e as Error).message });
    } finally {
      setTesting(false);
    }
  };
  const apply = () => {
    const why = src.queries.map((name) => mqlReason(m.builder[name] ?? null, m.texts[name] ?? '')).find(Boolean);
    if (why) return toast(why, 'error');
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  const saveFilter = (f: ReportFilter) => {
    if (!q || !filterFor) return;
    const old = filterFor.index === null ? undefined : q.filters[filterFor.index];
    const next = { column: f.column, category: f.category, op: f.op, values: f.values, combine: f.combine ?? 'AND', aggregation: f.aggregation ?? 'NONE', ...(old?.param ? { param: old.param } : {}) };
    patch({ filters: filterFor.index === null ? [...q.filters, next] : q.filters.map((x, i) => (i === filterFor.index ? next : x)) });
    setFilterFor(null);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('mql.newTitle') : t('mql.title', { name: m.domain })} width={1040}
      description={t('mql.description')}
      footer={<>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button onClick={apply} disabled={readOnly}>{t('common.apply')}</Button>
      </>}>
      {!access.isLoading && !mayWrite && (
        <p role="note" className="mb-2 flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5" /> {t('mql.cantWrite')}</p>
      )}
      <div className="grid grid-cols-[200px_minmax(0,1fr)] gap-4">
        <section aria-label={t('common.queries')} className="flex flex-col gap-1">
          <h3 className="flex items-center justify-between text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('common.queries')}
            {!readOnly && <button aria-label={t('common.addQuery')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label={t('common.queries')}>
            {src.queries.map((name) => (
              <li key={name} role="option" aria-selected={name === active} onClick={() => { setActive(name); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {name}{!m.builder[name] && <span className="ml-1 text-xs text-ink-faint">MQL</span>}{(m.scripts[name] || m.globalScript) && <span className="ml-1 text-xs text-[#7a5300]">{t('common.script')}</span>}
              </li>
            ))}
          </ul>
          <p className="text-xs text-ink-faint">{t('common.renameHint')}</p>
        </section>
        <section aria-label={t('common.queryLabel', { name: active })} className="flex min-w-0 flex-col gap-2">
          {scripted && (
            <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" /> {t('mql.script', { language: scripted })}</p>
          )}
          {q ? (
            <>
              <div className="flex items-center gap-3">
                <label className="flex items-center gap-1 text-xs text-ink-soft">{t('mql.model')}
                  <select aria-label={t('mql.model')} className={small} value={q.model} disabled={readOnly} onChange={(e) => setQ({ ...emptyMqlQuery(m.domain, e.target.value) })}>
                    {!domainModels.some((mm) => mm.model === q.model) && <option value={q.model}>{q.model}</option>}
                    {domainModels.map((mm) => <option key={mm.model} value={mm.model}>{mm.name}</option>)}
                  </select>
                </label>
                <label className="flex items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={q.distinct !== false} disabled={readOnly} onChange={(e) => patch({ distinct: e.target.checked })} /> {t('mql.distinct')}</label>
                <button className="ml-auto text-xs text-accent hover:underline disabled:text-ink-faint" disabled={readOnly}
                  onClick={() => { setText(m.texts[active] ?? ''); setQ(null); }}>{t('mql.editAsMql')}</button>
              </div>
              <div className="grid grid-cols-[220px_minmax(0,1fr)] gap-3">
                <div className="max-h-80 overflow-auto rounded border border-line p-1" aria-label={t('mql.fields')}>
                  {model.isLoading && <p className="p-1 text-xs text-ink-faint">{t('mql.loadingModel')}</p>}
                  {(model.data?.categories ?? []).map((c) => (
                    <div key={c.id}>
                      <div className="px-1 pt-1 text-xs font-semibold text-ink-soft">{c.name}</div>
                      {c.columns.map((col) => (
                        <div key={col.id} className="group flex items-center gap-1 rounded px-1 py-0.5 text-xs hover:bg-sunken">
                          <span className="min-w-0 flex-1 truncate" title={col.id}>{col.name}</span>
                          <button aria-label={t('mql.add', { name: col.name })} title={t('mql.addTitle')} disabled={readOnly} className="text-ink-faint hover:text-ink"
                            onClick={() => patch({ columns: [...q.columns, { column: col.id, category: c.id, aggregation: col.defaultAggregation && col.aggregations?.includes(col.defaultAggregation) ? col.defaultAggregation : 'NONE' }] })}><Plus size={12} /></button>
                          <button aria-label={t('mql.filterOn', { name: col.name })} title={t('mql.filterTitle')} disabled={readOnly} className="text-xs text-ink-faint hover:text-ink"
                            onClick={() => setFilterFor({ column: { ...col, category: c.id }, index: null })}>{t('mql.filter')}</button>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                  <div aria-label={t('mql.columns')}>
                    <div className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('mql.columns')}</div>
                    {!q.columns.length && <p className="text-xs text-ink-faint">{t('mql.noColumns')}</p>}
                    {q.columns.map((c, i) => {
                      const col = byId(c.column);
                      return (
                        <div key={`${c.column}-${i}`} className="flex items-center gap-1 py-0.5 text-xs">
                          <span className="min-w-0 flex-1 truncate">{label(c.column)}</span>
                          <select aria-label={t('mql.totalOf', { name: label(c.column) })} className={small} value={c.aggregation ?? 'NONE'} disabled={readOnly}
                            onChange={(e) => patch({ columns: q.columns.map((x, j) => (j === i ? { ...x, aggregation: e.target.value } : x)) })}>
                            <option value="NONE">{t('mql.values')}</option>
                            {(col?.aggregations ?? []).filter((a) => a !== 'NONE').map((a) => <option key={a} value={a}>{a}</option>)}
                            {c.aggregation && c.aggregation !== 'NONE' && !(col?.aggregations ?? []).includes(c.aggregation) && <option value={c.aggregation}>{c.aggregation}</option>}
                          </select>
                          <button aria-label={t('mql.up')} disabled={readOnly || i === 0} onClick={() => patch({ columns: move(q.columns, i, -1) })}><ArrowUp size={12} /></button>
                          <button aria-label={t('mql.down')} disabled={readOnly || i === q.columns.length - 1} onClick={() => patch({ columns: move(q.columns, i, 1) })}><ArrowDown size={12} /></button>
                          <button aria-label={t('mql.remove', { name: label(c.column) })} disabled={readOnly} onClick={() => patch({ columns: q.columns.filter((_, j) => j !== i) })}><X size={12} /></button>
                        </div>
                      );
                    })}
                  </div>
                  <div aria-label={t('mql.filters')}>
                    <div className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('mql.filters')}</div>
                    {!q.filters.length && <p className="text-xs text-ink-faint">{t('mql.noFilters')}</p>}
                    {q.filters.map((f, i) => (
                      <div key={i} className="flex items-center gap-1 py-0.5 text-xs">
                        {i > 0 && <span className="text-ink-faint">{f.combine ?? 'AND'}</span>}
                        <button className="min-w-0 flex-1 truncate text-left hover:underline disabled:no-underline" disabled={readOnly || !byId(f.column)}
                          onClick={() => setFilterFor({ column: byId(f.column)!, index: i })}>{filterText(f, label)}</button>
                        <input aria-label={t('mql.parameterFor', { name: label(f.column) })} className={cx(small, 'w-28')} placeholder={t('mql.parameter')} value={f.param ?? ''} disabled={readOnly}
                          title={t('mql.parameterTitle')}
                          onChange={(e) => patch({ filters: q.filters.map((x, j) => (j === i ? { ...x, param: e.target.value || undefined } : x)) })} />
                        <button aria-label={t('mql.removeFilter', { name: label(f.column) })} disabled={readOnly} onClick={() => patch({ filters: q.filters.filter((_, j) => j !== i) })}><Trash2 size={12} /></button>
                      </div>
                    ))}
                  </div>
                  <div aria-label={t('mql.sorts')}>
                    <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('mql.sort')}
                      <select aria-label={t('mql.addSort')} className={small} value="" disabled={readOnly || !q.columns.length}
                        onChange={(e) => { const c = q.columns[Number(e.target.value)]; if (c) patch({ sorts: [...q.sorts, { column: c.column, category: c.category, aggregation: c.aggregation, dir: 'ASC' }] }); }}>
                        <option value="">{t('mql.addChoice')}</option>
                        {q.columns.map((c, i) => <option key={i} value={i}>{label(c.column)}{c.aggregation && c.aggregation !== 'NONE' ? ` (${c.aggregation})` : ''}</option>)}
                      </select>
                    </div>
                    {q.sorts.map((s, i) => (
                      <div key={i} className="flex items-center gap-1 py-0.5 text-xs">
                        <span className="min-w-0 flex-1 truncate">{label(s.column)}{s.aggregation && s.aggregation !== 'NONE' ? ` (${s.aggregation})` : ''}</span>
                        <select aria-label={t('mql.directionOf', { name: label(s.column) })} className={small} value={s.dir} disabled={readOnly}
                          onChange={(e) => patch({ sorts: q.sorts.map((x, j) => (j === i ? { ...x, dir: e.target.value as 'ASC' | 'DESC' } : x)) })}>
                          <option value="ASC">{t('mql.ascending')}</option><option value="DESC">{t('mql.descending')}</option>
                        </select>
                        <button aria-label={t('mql.removeSort', { name: label(s.column) })} disabled={readOnly} onClick={() => patch({ sorts: q.sorts.filter((_, j) => j !== i) })}><X size={12} /></button>
                      </div>
                    ))}
                  </div>
                </div>
              </div>
            </>
          ) : (
            <>
              <p className="text-xs text-ink-soft">{m.texts[active] ? t('mql.asMql') : t('mql.asMqlEmpty')}</p>
              <textarea aria-label="MQL" spellCheck={false} rows={16} disabled={readOnly} className={cx(input, 'h-auto py-1 font-mono text-xs')}
                value={m.texts[active] ?? ''} onChange={(e) => setText(e.target.value)} />
            </>
          )}
          <QueryRun onRun={() => void test()} running={testing} canRun={mayWrite && !scripted}
            hint={t('mql.runHint')} />
          <QueryRows result={result} />
          {result?.mql && <details className="text-xs"><summary className="cursor-pointer text-ink-soft">{t('mql.built')}</summary><pre className="mt-1 max-h-40 overflow-auto whitespace-pre-wrap rounded bg-sunken p-2 text-xs">{result.mql}</pre></details>}
        </section>
      </div>
      {filterFor && q && (
        <ReportFilterDialog open prompts={false} domain={q.domain} model={q.model} column={filterFor.column} onClose={() => setFilterFor(null)} onSave={saveFilter}
          existing={filterFor.index === null ? null : (() => { const f = q.filters[filterFor.index!]; return { id: String(filterFor.index), column: f.column, category: f.category ?? filterFor.column.category, caption: label(f.column), dataType: filterFor.column.dataType, op: f.op as ReportFilter['op'], values: f.values, combine: f.combine, aggregation: f.aggregation }; })()} />
      )}
    </Modal>
  );
}
