import { Lock, Plus } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { sourcesApi } from '@studio/common/lib/api';
import { ApprovedSourceSelect, CantWriteQueries, QueryPanel, sqlParameter } from '@studio/common/report/QueryPanel';
import { fieldsApi, type DataSource, type DesignerDocument, type QueryPreview, type SqlConnection } from './designerApi';
import type { Op, Edited } from './ops';
import { DRIVERS, MAX_TEXT, connectionReason, nameReason, newSqlSource, schemeOf, sqlEditOp } from './dataSources';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink disabled:bg-sunken disabled:text-ink-soft';

/**
 * The SQL / JNDI editor (RD-3.2, CWBA-246): an SQL data source's connection (an approved JNDI connection, or an
 * embedded JDBC one within the server's policy, CWBA-298; passwords are never shown, only replaced), its queries with
 * ${parameter} placeholders and a test run on the saved connection, and the report's row limit and timeout. Scripts
 * are shown read-only. The server checks everything again on save.
 */
export function SqlEditor({ doc, sourceId, stored, edit, onClose }: {
  doc: DesignerDocument;
  /** The source to edit, or 'new' for a new SQL data source. */
  sourceId: string | null;
  stored: DataSource[] | undefined;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const access = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: !!sourceId, staleTime: 60_000 });
  const approved = access.data?.approved.sql ?? [];
  const mayWrite = !!access.data?.author;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState<string>('');
  const [limit, setLimit] = useState('');
  const [timeout, setTimeoutText] = useState('');
  const [replacing, setReplacing] = useState(false);
  const [result, setResult] = useState<QueryPreview | null>(null);
  const [testing, setTesting] = useState(false);
  useEffect(() => {
    if (!sourceId) return;
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries);
    const s = sourceId === 'new' ? newSqlSource({ kind: 'jndi', name: '' }, taken) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
    setLimit(r.queryLimit !== undefined && r.queryLimit > 0 ? String(r.queryLimit) : '');
    setTimeoutText(r.queryTimeout !== undefined && r.queryTimeout > 0 ? String(r.queryTimeout) : '');
    setReplacing(false);
    setResult(null);
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.sql) return null;
  const sql = src.sql;
  const c = sql.connection;
  const storedSrc = stored?.find((x) => x.id === src.id);
  // a test runs on the saved connection: not one that is new or changed (or has a new password)
  const { password: newPassword, ...shown } = c;
  const connectionChanged = !storedSrc || JSON.stringify(storedSrc.sql?.connection) !== JSON.stringify(shown) || !!newPassword;
  const setConn = (next: Partial<SqlConnection>) => setSrc({ ...src, sql: { ...sql, connection: { ...c, ...next } } });
  const setText = (q: string, t: string) => setSrc({ ...src, sql: { ...sql, texts: { ...sql.texts, [q]: t } } });
  const scripted = sql.globalScript ?? sql.scripts[active];
  const params = doc.parameters.map((p) => p.name);
  const readOnly = !mayWrite || c.kind === 'other';
  const addQuery = () => {
    let n = src.queries.length + 1;
    const taken = (r.dataSources ?? []).flatMap((s) => s.queries).concat(src.queries);
    while (taken.includes(`Query ${n}`)) n++;
    const q = `Query ${n}`;
    setSrc({ ...src, queries: [...src.queries, q], sql: { ...sql, texts: { ...sql.texts, [q]: '' } } });
    setActive(q);
  };
  const test = async () => {
    setTesting(true);
    setResult(null);
    try {
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: sql.texts[active] ?? '' }));
    } catch (e) {
      setResult({ query: active, notes: [], error: (e as Error).message });
    } finally {
      setTesting(false);
    }
  };
  const apply = () => {
    const why = connectionReason(c) ?? src.queries.map((q) => nameReason(q, src.queries.filter((x) => x !== q))).find(Boolean)
      ?? (src.queries.some((q) => (sql.texts[q] ?? '').length > MAX_TEXT) ? `A query is at most ${MAX_TEXT} characters` : null);
    const lim = limit.trim() === '' ? 0 : Number(limit);
    const to = timeout.trim() === '' ? 0 : Number(timeout);
    if (why) return toast(why, 'error');
    if (!Number.isInteger(lim) || lim < 0 || lim > 1_000_000) return toast('The row limit is a whole number up to 1,000,000 (empty: none)', 'error');
    if (!Number.isInteger(to) || to < 0 || to > 3600) return toast('The timeout is a whole number of seconds up to 3,600 (empty: none)', 'error');
    const limits: { queryLimit?: number; queryTimeout?: number } = {};
    if (lim !== Math.max(0, r.queryLimit ?? 0)) limits.queryLimit = lim;
    if (to !== Math.max(0, r.queryTimeout ?? 0)) limits.queryTimeout = to;
    const op = sqlEditOp(r, src, limits);
    afterEdit(edit(op), onClose);
  };
  const scheme = schemeOf(c.url);
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? 'New SQL data source' : `SQL data source: ${src.label}`} width={980}
      description="Queries run as the report's viewer on the connection; ${name} placeholders are bound as parameters."
      footer={<>
        <span className="mr-auto text-xs text-ink-faint">Row limit <input aria-label="Row limit" inputMode="numeric" className="ml-1 h-7 w-24 rounded border border-line px-1" placeholder="none" value={limit} onChange={(e) => setLimit(e.target.value)} disabled={readOnly} />
          <span className="ml-3">Timeout (s)</span> <input aria-label="Query timeout" inputMode="numeric" className="ml-1 h-7 w-20 rounded border border-line px-1" placeholder="none" value={timeout} onChange={(e) => setTimeoutText(e.target.value)} disabled={readOnly} /></span>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button onClick={apply} disabled={readOnly}>Apply</Button>
      </>}>
      {!access.isLoading && !mayWrite && (
        <CantWriteQueries />
      )}
      <div className="grid grid-cols-[260px_minmax(0,1fr)] gap-4">
        <section aria-label="Connection" className="flex flex-col gap-2">
          <h3 className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Connection</h3>
          {c.kind === 'other' ? <p className="text-xs text-ink-soft">This connection ({c.class}) is edited in Report Designer.</p> : (
            <>
              <div className="flex gap-3 text-sm">
                <label className="flex items-center gap-1"><input type="radio" name="kind" checked={c.kind === 'jndi'} disabled={readOnly} onChange={() => setSrc({ ...src, sql: { ...sql, connection: { kind: 'jndi', name: approved[0]?.name ?? '' } } })} /> Server (JNDI)</label>
                <label className="flex items-center gap-1"><input type="radio" name="kind" checked={c.kind === 'jdbc'} disabled={readOnly} onChange={() => setSrc({ ...src, sql: { ...sql, connection: { kind: 'jdbc', url: '', driver: null, user: '' } } })} /> JDBC</label>
              </div>
              {c.kind === 'jndi' && (
                <ApprovedSourceSelect label="JNDI connection" what="connections" value={c.name ?? ''} approved={approved} loading={access.isLoading} disabled={readOnly} onChange={(name) => setConn({ name })} />
              )}
              {c.kind === 'jdbc' && (
                <>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">URL
                    <input aria-label="JDBC URL" className={input} value={c.url ?? ''} disabled={readOnly} placeholder="jdbc:postgresql://host:5432/db" onChange={(e) => setConn({ url: e.target.value, urlHidden: undefined })} />
                    {c.urlHidden && <span className="text-[11px] text-ink-faint">Secrets in the URL are hidden (********); changing the URL means typing them again.</span>}
                  </label>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">Driver
                    <select aria-label="JDBC driver" className={input} value={c.driver ?? ''} disabled={readOnly} onChange={(e) => setConn({ driver: e.target.value || null })}>
                      <option value="">(from the URL)</option>
                      {(scheme && DRIVERS[scheme] ? DRIVERS[scheme] : Object.values(DRIVERS).flat()).map((d) => <option key={d} value={d}>{d}</option>)}
                      {c.driver && !Object.values(DRIVERS).flat().includes(c.driver) && <option value={c.driver}>{c.driver} (not allowed)</option>}
                    </select>
                  </label>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">User
                    <input aria-label="User" className={input} value={c.user ?? ''} disabled={readOnly} onChange={(e) => setConn({ user: e.target.value })} />
                  </label>
                  <div className="flex flex-col gap-1 text-xs text-ink-soft">Password
                    {c.passwordSaved && !replacing ? (
                      <span className="flex items-center gap-2 text-sm text-ink"><span aria-label="Password saved">saved</span>
                        <Button size="sm" variant="ghost" disabled={readOnly} onClick={() => setReplacing(true)}>Replace…</Button></span>
                    ) : (
                      <input aria-label="New password" type="password" autoComplete="new-password" className={input} disabled={readOnly} value={c.password ?? ''}
                        placeholder={c.passwordSaved ? 'A new password' : ''} onChange={(e) => setConn({ password: e.target.value })} />
                    )}
                  </div>
                  <p className="text-[11px] text-ink-faint">The server refuses options that run code or read files (for example H2 INIT, PostgreSQL socketFactory, MySQL allowLoadLocalInfile) and drivers it doesn't know.</p>
                </>
              )}
            </>
          )}
          <h3 className="mt-2 flex items-center justify-between text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Queries
            {!readOnly && <button aria-label="Add a query" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label="Queries" className="flex flex-col">
            {src.queries.map((q) => (
              <li key={q} role="option" aria-selected={q === active} onClick={() => { setActive(q); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', q === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {q}{(sql.scripts[q] || sql.globalScript) && <span className="ml-1 text-[11px] text-[#7a5300]">script</span>}
              </li>
            ))}
          </ul>
          <p className="text-[11px] text-ink-faint">Rename and delete queries in the data sources panel.</p>
        </section>
        <section aria-label={`Query ${active}`} className="flex min-w-0 flex-col gap-2">
          {scripted && (
            <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" />
              {sql.globalScript ? `The data source has a ${sql.globalScript} script` : `This query has a ${scripted} script`}, which runs on the server: it is kept as it is, can't be changed on the web, and the designer doesn't run this query. Edit it in Report Designer.</p>
          )}
          <QueryPanel language="SQL" text={sql.texts[active] ?? ''} onChange={(t) => setText(active, t)} readOnly={readOnly} parameters={params.map((name) => ({ name, insert: sqlParameter(name) }))}
            onRun={() => void test()} running={testing} canRun={mayWrite && !scripted && !connectionChanged && src.id.startsWith('d')} result={result}
            runHint={!src.id.startsWith('d') || connectionChanged ? 'Save the report to run the query on a new or changed connection.' : 'Runs this text on the saved connection with the parameters’ defaults (first 100 rows).'} />
        </section>
      </div>
    </Modal>
  );
}
