import { ArrowDown, ArrowUp, Lock, Play, Plus, Trash2, X } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import type { MetaColumn, ReportFilter } from '@studio/common/lib/types';
import { ReportFilterDialog } from '../report/ReportFilterDialog';
import { fieldsApi, type DataSource, type DesignerDocument, type MqlQuery, type QueryPreview } from './designerApi';
import type { Op, Edited } from './ops';
import { emptyMqlQuery, filterText, mqlReason, newMqlSource, sqlEditOp } from './dataSources';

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
  const byId = (id: string) => columns.find((c) => c.id === id);
  const label = (id: string) => byId(id)?.name ?? id;
  if (!sourceId) return null;

  // a new source: choose the model first (its domain becomes the source's)
  if (!src) {
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries);
    return (
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="New Metadata data source" width={620}
        description="Choose the business model to query; its domain becomes the data source's.">
        {models.isLoading && <p className="text-sm text-ink-soft">Loading the models…</p>}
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
    setSrc({ ...src, queries: [...src.queries, name], mql: { ...m, texts: { ...m.texts, [name]: '' }, builder: { ...m.builder, [name]: emptyMqlQuery(m.domain, domainModels[0]?.model ?? '') } } });
    setActive(name);
  };
  const test = async () => {
    setTesting(true);
    setResult(null);
    try {
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: m.texts[active] ?? '', ...(q ? { builder: q } : {}) }));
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
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? 'New Metadata data source' : `Metadata data source: ${m.domain}`} width={1040}
      description="The query builder of Quick report; the server writes the MQL. Queries run as the report's viewer, with the model's security."
      footer={<>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button onClick={apply} disabled={readOnly}>Apply</Button>
      </>}>
      {!access.isLoading && !mayWrite && (
        <p role="note" className="mb-2 flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5" /> Writing report queries needs the Write Report Queries permission; ask an administrator. The queries are shown read-only.</p>
      )}
      <div className="grid grid-cols-[200px_minmax(0,1fr)] gap-4">
        <section aria-label="Queries" className="flex flex-col gap-1">
          <h3 className="flex items-center justify-between text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Queries
            {!readOnly && <button aria-label="Add a query" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label="Queries">
            {src.queries.map((name) => (
              <li key={name} role="option" aria-selected={name === active} onClick={() => { setActive(name); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {name}{!m.builder[name] && <span className="ml-1 text-[11px] text-ink-faint">MQL</span>}{(m.scripts[name] || m.globalScript) && <span className="ml-1 text-[11px] text-[#7a5300]">script</span>}
              </li>
            ))}
          </ul>
          <p className="text-[11px] text-ink-faint">Rename and delete queries in the data sources panel.</p>
        </section>
        <section aria-label={`Query ${active}`} className="flex min-w-0 flex-col gap-2">
          {scripted && (
            <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" /> This query has a {scripted} script, which runs on the server: it is kept as it is and the designer doesn't run this query.</p>
          )}
          {q ? (
            <>
              <div className="flex items-center gap-3">
                <label className="flex items-center gap-1 text-xs text-ink-soft">Model
                  <select aria-label="Model" className={small} value={q.model} disabled={readOnly} onChange={(e) => setQ({ ...emptyMqlQuery(m.domain, e.target.value) })}>
                    {!domainModels.some((mm) => mm.model === q.model) && <option value={q.model}>{q.model}</option>}
                    {domainModels.map((mm) => <option key={mm.model} value={mm.model}>{mm.name}</option>)}
                  </select>
                </label>
                <label className="flex items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={q.distinct !== false} disabled={readOnly} onChange={(e) => patch({ distinct: e.target.checked })} /> Distinct rows</label>
                <button className="ml-auto text-xs text-accent hover:underline disabled:text-ink-faint" disabled={readOnly}
                  onClick={() => { setText(m.texts[active] ?? ''); setQ(null); }}>Edit as MQL…</button>
              </div>
              <div className="grid grid-cols-[220px_minmax(0,1fr)] gap-3">
                <div className="max-h-80 overflow-auto rounded border border-line p-1" aria-label="Fields">
                  {model.isLoading && <p className="p-1 text-xs text-ink-faint">Loading the model…</p>}
                  {(model.data?.categories ?? []).map((c) => (
                    <div key={c.id}>
                      <div className="px-1 pt-1 text-[11px] font-semibold text-ink-soft">{c.name}</div>
                      {c.columns.map((col) => (
                        <div key={col.id} className="group flex items-center gap-1 rounded px-1 py-0.5 text-xs hover:bg-sunken">
                          <span className="min-w-0 flex-1 truncate" title={col.id}>{col.name}</span>
                          <button aria-label={`Add ${col.name}`} title="Add as a column" disabled={readOnly} className="text-ink-faint hover:text-ink"
                            onClick={() => patch({ columns: [...q.columns, { column: col.id, category: c.id, aggregation: col.defaultAggregation && col.aggregations?.includes(col.defaultAggregation) ? col.defaultAggregation : 'NONE' }] })}><Plus size={12} /></button>
                          <button aria-label={`Filter on ${col.name}`} title="Add a filter" disabled={readOnly} className="text-[10px] text-ink-faint hover:text-ink"
                            onClick={() => setFilterFor({ column: { ...col, category: c.id }, index: null })}>filter</button>
                        </div>
                      ))}
                    </div>
                  ))}
                </div>
                <div className="flex min-w-0 flex-col gap-2">
                  <div aria-label="Columns">
                    <div className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Columns</div>
                    {!q.columns.length && <p className="text-xs text-ink-faint">Add columns from the model with +.</p>}
                    {q.columns.map((c, i) => {
                      const col = byId(c.column);
                      return (
                        <div key={`${c.column}-${i}`} className="flex items-center gap-1 py-0.5 text-xs">
                          <span className="min-w-0 flex-1 truncate">{label(c.column)}</span>
                          <select aria-label={`Total of ${label(c.column)}`} className={small} value={c.aggregation ?? 'NONE'} disabled={readOnly}
                            onChange={(e) => patch({ columns: q.columns.map((x, j) => (j === i ? { ...x, aggregation: e.target.value } : x)) })}>
                            <option value="NONE">(values)</option>
                            {(col?.aggregations ?? []).filter((a) => a !== 'NONE').map((a) => <option key={a} value={a}>{a}</option>)}
                            {c.aggregation && c.aggregation !== 'NONE' && !(col?.aggregations ?? []).includes(c.aggregation) && <option value={c.aggregation}>{c.aggregation}</option>}
                          </select>
                          <button aria-label="Up" disabled={readOnly || i === 0} onClick={() => patch({ columns: move(q.columns, i, -1) })}><ArrowUp size={12} /></button>
                          <button aria-label="Down" disabled={readOnly || i === q.columns.length - 1} onClick={() => patch({ columns: move(q.columns, i, 1) })}><ArrowDown size={12} /></button>
                          <button aria-label={`Remove ${label(c.column)}`} disabled={readOnly} onClick={() => patch({ columns: q.columns.filter((_, j) => j !== i) })}><X size={12} /></button>
                        </div>
                      );
                    })}
                  </div>
                  <div aria-label="Filters">
                    <div className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Filters</div>
                    {!q.filters.length && <p className="text-xs text-ink-faint">No filters.</p>}
                    {q.filters.map((f, i) => (
                      <div key={i} className="flex items-center gap-1 py-0.5 text-xs">
                        {i > 0 && <span className="text-ink-faint">{f.combine ?? 'AND'}</span>}
                        <button className="min-w-0 flex-1 truncate text-left hover:underline disabled:no-underline" disabled={readOnly || !byId(f.column)}
                          onClick={() => setFilterFor({ column: byId(f.column)!, index: i })}>{filterText(f, label)}</button>
                        <input aria-label={`Parameter for ${label(f.column)}`} className={cx(small, 'w-28')} placeholder="parameter" value={f.param ?? ''} disabled={readOnly}
                          title="Read the values from this report parameter (MQL [param:name]); the values become its default"
                          onChange={(e) => patch({ filters: q.filters.map((x, j) => (j === i ? { ...x, param: e.target.value || undefined } : x)) })} />
                        <button aria-label={`Remove the filter on ${label(f.column)}`} disabled={readOnly} onClick={() => patch({ filters: q.filters.filter((_, j) => j !== i) })}><Trash2 size={12} /></button>
                      </div>
                    ))}
                  </div>
                  <div aria-label="Sorts">
                    <div className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Sort
                      <select aria-label="Add a sort" className={small} value="" disabled={readOnly || !q.columns.length}
                        onChange={(e) => { const c = q.columns[Number(e.target.value)]; if (c) patch({ sorts: [...q.sorts, { column: c.column, category: c.category, aggregation: c.aggregation, dir: 'ASC' }] }); }}>
                        <option value="">Add…</option>
                        {q.columns.map((c, i) => <option key={i} value={i}>{label(c.column)}{c.aggregation && c.aggregation !== 'NONE' ? ` (${c.aggregation})` : ''}</option>)}
                      </select>
                    </div>
                    {q.sorts.map((s, i) => (
                      <div key={i} className="flex items-center gap-1 py-0.5 text-xs">
                        <span className="min-w-0 flex-1 truncate">{label(s.column)}{s.aggregation && s.aggregation !== 'NONE' ? ` (${s.aggregation})` : ''}</span>
                        <select aria-label={`Direction of ${label(s.column)}`} className={small} value={s.dir} disabled={readOnly}
                          onChange={(e) => patch({ sorts: q.sorts.map((x, j) => (j === i ? { ...x, dir: e.target.value as 'ASC' | 'DESC' } : x)) })}>
                          <option value="ASC">ascending</option><option value="DESC">descending</option>
                        </select>
                        <button aria-label={`Remove the sort on ${label(s.column)}`} disabled={readOnly} onClick={() => patch({ sorts: q.sorts.filter((_, j) => j !== i) })}><X size={12} /></button>
                      </div>
                    ))}
                  </div>
                </div>
              </div>
            </>
          ) : (
            <>
              <p className="text-xs text-ink-soft">This query is edited as MQL{m.texts[active] ? '' : ' (empty)'}. The server checks it against the model before saving.</p>
              <textarea aria-label="MQL" spellCheck={false} rows={16} disabled={readOnly} className={cx(input, 'h-auto py-1 font-mono text-xs')}
                value={m.texts[active] ?? ''} onChange={(e) => setText(e.target.value)} />
            </>
          )}
          <div className="flex items-center gap-2">
            <Button size="sm" disabled={!mayWrite || testing || !!scripted || !src.id.startsWith('d')} onClick={() => void test()}><Play size={13} /> {testing ? 'Running…' : 'Test'}</Button>
            <span className="text-xs text-ink-faint">{src.id.startsWith('d') ? 'Builds and runs this query as you, with the parameters’ defaults (first 100 rows).' : 'Save the report to test a new data source.'}</span>
          </div>
          {result?.error && <p role="alert" className="text-xs text-danger">{result.error}</p>}
          {result?.columns && (
            <div className="max-h-56 overflow-auto rounded border border-line">
              <table aria-label="Test rows" className="w-full border-collapse text-xs">
                <thead className="sticky top-0 bg-sunken"><tr>{result.columns.map((c) => <th key={c.name} className="border-b border-line px-2 py-1 text-left">{c.name}</th>)}</tr></thead>
                <tbody>{result.rows!.map((row, i) => <tr key={i}>{row.map((v, j) => <td key={j} className={cx('max-w-[14rem] truncate border-b border-line px-2 py-0.5', v === null && 'text-ink-faint')}>{v ?? 'null'}</td>)}</tr>)}</tbody>
              </table>
              <p className="px-2 py-1 text-[11px] text-ink-faint">{result.rows!.length} row{result.rows!.length === 1 ? '' : 's'}{result.more ? '; the query returns more' : ''}.</p>
            </div>
          )}
          {result?.mql && <details className="text-xs"><summary className="cursor-pointer text-ink-soft">The MQL the server built</summary><pre className="mt-1 max-h-40 overflow-auto whitespace-pre-wrap rounded bg-sunken p-2 text-[11px]">{result.mql}</pre></details>}
        </section>
      </div>
      {filterFor && q && (
        <ReportFilterDialog open prompts={false} domain={q.domain} model={q.model} column={filterFor.column} onClose={() => setFilterFor(null)} onSave={saveFilter}
          existing={filterFor.index === null ? null : (() => { const f = q.filters[filterFor.index!]; return { id: String(filterFor.index), column: f.column, category: f.category ?? filterFor.column.category, caption: label(f.column), dataType: filterFor.column.dataType, op: f.op as ReportFilter['op'], values: f.values, combine: f.combine, aggregation: f.aggregation }; })()} />
      )}
    </Modal>
  );
}
