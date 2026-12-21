import { Lock, Play, Plus } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { sourcesApi } from '@studio/common/lib/api';
import { fieldsApi, type DataSource, type DesignerDocument, type MdxSource, type QueryPreview } from './designerApi';
import type { Op, Edited } from './ops';
import { approvedCatalog, mdxParameter, nameReason, newMdxSource, sqlEditOp, withMode } from './dataSources';

const small = 'h-7 rounded border border-line bg-surface px-1 text-xs';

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
  const text = useRef<HTMLTextAreaElement | null>(null);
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
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="New OLAP (Mondrian) data source" width={520} description="Choose an approved catalog; its connection comes with it.">
        {access.isLoading && <p className="text-sm text-ink-soft">Loading the catalogs…</p>}
        {!access.isLoading && !catalogs.length && <p className="text-sm text-ink-soft">No catalogs are approved for reports; an administrator approves them.</p>}
        <div className="flex flex-col gap-1">
          {catalogs.map((c) => (
            <button key={c} className="rounded border border-line px-3 py-2 text-left text-sm hover:border-accent" disabled={!mayWrite}
              onClick={() => { const s = newMdxSource(c, taken); setSrc(s); setActive(s.queries[0]); }}>{c}</button>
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
  const readOnly = !mayWrite || m.family !== 'mondrian';
  const insert = (snippet: string) => {
    const el = text.current;
    const cur = m.texts[active] ?? '';
    const at = el ? el.selectionStart : cur.length;
    setText(`${cur.slice(0, at)}${snippet}${cur.slice(el ? el.selectionEnd : at)}`);
    requestAnimationFrame(() => el?.focus());
  };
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
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: m.texts[active] ?? '' }));
    } catch (e) {
      setResult({ query: active, notes: [], error: (e as Error).message });
    } finally {
      setTesting(false);
    }
  };
  const apply = () => {
    const why = src.queries.map((q) => nameReason(q, src.queries.filter((x) => x !== q))).find(Boolean)
      ?? (!known && m.catalog !== (r.dataSources ?? []).find((x) => x.id === src.id)?.mdx?.catalog ? 'Choose an approved catalog' : null);
    if (why) return toast(why, 'error');
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? 'New OLAP (Mondrian) data source' : `OLAP data source: ${src.label}`} width={960}
      description="MDX runs as the report's viewer on the catalog's connection; use Parameter(&quot;name&quot;, TYPE, default) for the report's parameters."
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply} disabled={readOnly}>Apply</Button></>}>
      {!access.isLoading && !mayWrite && (
        <p role="note" className="mb-2 flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5" /> Writing report queries needs the Write Report Queries permission; ask an administrator.</p>
      )}
      {m.family === 'olap4j' && <p role="note" className="mb-2 text-xs text-[#7a5300]">An olap4j source is edited in Report Designer; its queries are shown read-only.</p>}
      <div className="grid grid-cols-[220px_minmax(0,1fr)] gap-4">
        <section aria-label="Connection" className="flex flex-col gap-2">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Catalog
            <select aria-label="Catalog" className={small} value={known ?? m.catalog ?? ''} disabled={readOnly} onChange={(e) => setM({ catalog: e.target.value })}>
              {!known && <option value={m.catalog ?? ''}>{m.catalog ?? '(none)'} (not approved)</option>}
              {catalogs.map((c) => <option key={c} value={c}>{c}</option>)}
            </select>
            {m.cubeFile && <span className="text-[11px] text-ink-faint">Report Designer's schema file: {m.cubeFile}</span>}
            {m.jndi && <span className="text-[11px] text-ink-faint">Connection: {m.jndi}</span>}
          </label>
          <fieldset className="flex flex-col gap-0.5 text-xs" aria-label="Mode" disabled={readOnly}>
            <legend className="text-ink-soft">Mode</legend>
            {(['banded', 'denormalized', 'legacy'] as const).map((md) => (
              <label key={md} className="flex items-center gap-1"><input type="radio" name="mdx-mode" checked={m.mode === md} onChange={() => setSrc(withMode(src, md))} />
                {md === 'banded' ? 'Banded (one row per member)' : md === 'denormalized' ? 'Denormalized (flat rows)' : 'Legacy banded'}</label>
            ))}
          </fieldset>
          <h3 className="mt-1 flex items-center justify-between text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Queries
            {!readOnly && <button aria-label="Add a query" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label="Queries">
            {src.queries.map((q) => (
              <li key={q} role="option" aria-selected={q === active} onClick={() => { setActive(q); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', q === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {q}{(m.scripts[q] || m.globalScript) && <span className="ml-1 text-[11px] text-[#7a5300]">script</span>}
              </li>
            ))}
          </ul>
        </section>
        <section aria-label={`Query ${active}`} className="flex min-w-0 flex-col gap-2">
          {scripted && <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" /> This query has a {scripted} script, which runs on the server; the designer doesn't run it.</p>}
          <textarea ref={text} aria-label="MDX" spellCheck={false} rows={16} disabled={readOnly}
            className="min-h-[16rem] w-full rounded-md border border-line bg-surface p-2 font-mono text-xs text-ink disabled:bg-sunken"
            value={m.texts[active] ?? ''} onChange={(e) => setText(e.target.value)} />
          {doc.parameters.length > 0 && (
            <div className="flex flex-wrap items-center gap-1 text-xs text-ink-soft">Insert a parameter:
              {doc.parameters.map((p) => (
                <button key={p.name} disabled={readOnly} className="rounded border border-line px-1.5 py-0.5 font-mono text-[11px] hover:bg-sunken disabled:opacity-40"
                  onClick={() => insert(mdxParameter(p.name, p.valueType))}>{p.name}</button>
              ))}
            </div>
          )}
          <div className="flex items-center gap-2">
            <Button size="sm" disabled={!mayWrite || testing || !!scripted || !src.id.startsWith('d') || readOnly} onClick={() => void test()}><Play size={13} /> {testing ? 'Running…' : 'Test'}</Button>
            <span className="text-xs text-ink-faint">{src.id.startsWith('d') ? 'Runs this MDX on the saved catalog with the parameters’ defaults (first 100 rows).' : 'Save the report to test a new data source.'}</span>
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
        </section>
      </div>
    </Modal>
  );
}
