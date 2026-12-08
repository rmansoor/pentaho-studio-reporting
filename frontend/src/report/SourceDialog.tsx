import { useQuery } from '@tanstack/react-query';
import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { sourcesApi, type SourcesInfo } from '@studio/common/lib/api';
import { Button, ErrorBox, Field, IconButton, Modal, Select, Spinner, Toggle, cx, inputCls } from '@studio/common/components/ui';
import type { ReportSource } from '@studio/common/lib/types';

type Param = ReportSource['params'][number];

/**
 * CWBA-104: a report's query on an approved source. SQL uses ${name} for parameters and MDX Mondrian's
 * Parameter("name", ...): the values are bound by the engine, never pasted into the query.
 */
export function SourceDialog({ open, onClose, source, onSave }: { open: boolean; onClose: () => void; source: ReportSource | null; onSave: (s: ReportSource) => void }) {
  const info = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: open });
  const [s, setS] = useState<ReportSource>({ type: 'sql', name: '', query: '', params: [], columns: [] });
  const [tested, setTested] = useState<{ columns: ReportSource['columns']; rows: unknown[][]; truncated: boolean } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (!open) return;
    setS(source ?? { type: 'sql', name: '', query: '', params: [], columns: [] });
    setTested(source ? { columns: source.columns, rows: [], truncated: false } : null);
    setError(null);
  }, [open, source]);
  const approved = info.data?.approved[s.type] ?? [];
  const setParam = (i: number, p: Partial<Param>) => setS({ ...s, params: s.params.map((x, j) => (j === i ? { ...x, ...p } : x)) });
  const run = async () => {
    setBusy(true);
    setError(null);
    try {
      const r = await sourcesApi.query({ source: s, params: Object.fromEntries(s.params.map((p) => [p.name, p.default])), limit: 20 });
      setTested(r);
    } catch (e) {
      setTested(null);
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };
  const problem = !s.name ? 'Choose an approved source.' : !s.query.trim() ? 'Write the query.' : !tested ? 'Run the query once to read its columns.' : null;
  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title="Report query" width={820}
      description="A query on a connection or cube your administrator approved. Parameters are bound safely and become the report's prompts."
      footer={<>
        <span className="mr-auto text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onSave({ ...s, columns: tested!.columns }); onClose(); }}>Use this query</Button>
      </>}>
      {info.isLoading && <Spinner label="Loading approved sources…" />}
      {info.error && <ErrorBox error={info.error} />}
      {info.data && !info.data.author && <p className="mb-2 text-sm text-danger">Writing report queries needs the Write Report Queries permission. Ask an administrator.</p>}
      <div className="grid grid-cols-[140px_1fr] gap-2">
        <Field label="Kind"><Select value={s.type} onChange={(type) => { setS({ ...s, type: type as ReportSource['type'], name: '' }); setTested(null); }} options={[{ value: 'sql', label: 'SQL' }, { value: 'olap', label: 'OLAP (MDX)' }]} /></Field>
        <Field label="Approved source">
          <Select value={s.name} onChange={(name) => { setS({ ...s, name }); setTested(null); }} options={[{ value: '', label: approved.length ? 'Choose…' : 'None approved yet — ask an administrator' }, ...approved.map((a) => ({ value: a.name, label: a.label || a.name }))]} />
        </Field>
      </div>
      <Field label={s.type === 'sql' ? 'SQL (one SELECT; parameters as ${name})' : 'MDX (one SELECT; parameters as Parameter("name", type, default))'}>
        <textarea className={cx(inputCls, 'h-40 font-mono text-xs')} spellCheck={false} value={s.query} onChange={(e) => { setS({ ...s, query: e.target.value }); setTested(null); }}
          placeholder={s.type === 'sql' ? 'SELECT CUSTOMERNAME, TERRITORY, CREDITLIMIT FROM CUSTOMER_W_TER WHERE TERRITORY = ${region} ORDER BY TERRITORY, CUSTOMERNAME' : 'SELECT [Measures].[Sales] ON COLUMNS, [Product].[Line].Members ON ROWS FROM [SteelWheelsSales]'} />
      </Field>
      <span className="mb-1 block text-xs font-medium text-ink-soft">Parameters (become prompts)</span>
      {s.params.map((p, i) => (
        <div key={i} className="mb-1 grid grid-cols-[120px_1fr_110px_1fr_auto_auto] items-center gap-1">
          <input className={inputCls} aria-label="Name" placeholder="name" value={p.name} onChange={(e) => setParam(i, { name: e.target.value.replace(/[^A-Za-z0-9_]/g, '') })} />
          <input className={inputCls} aria-label="Label" placeholder="Label" value={p.label} onChange={(e) => setParam(i, { label: e.target.value })} />
          <Select value={p.type} onChange={(type) => setParam(i, { type: type as Param['type'] })} options={[{ value: 'STRING', label: 'Text' }, { value: 'NUMERIC', label: 'Number' }, { value: 'DATE', label: 'Date' }]} />
          <input className={inputCls} aria-label="Default" placeholder={p.multi ? 'Defaults, comma-separated' : 'Default'} type={p.type === 'DATE' && !p.multi ? 'date' : 'text'} value={p.default.join(', ')}
            onChange={(e) => setParam(i, { default: e.target.value.split(',').map((x) => x.trim()).filter(Boolean) })} />
          <Toggle label="Several" checked={!!p.multi} onChange={(multi) => setParam(i, { multi })} />
          <IconButton label="Remove parameter" onClick={() => setS({ ...s, params: s.params.filter((_, j) => j !== i) })}><Trash2 size={13} /></IconButton>
        </div>
      ))}
      <div className="flex items-center gap-2">
        <Button size="sm" variant="ghost" onClick={() => setS({ ...s, params: [...s.params, { name: `p${s.params.length + 1}`, label: '', type: 'STRING', default: [] }] })}><Plus size={13} /> Add parameter</Button>
        <span className="flex-1" />
        <Button size="sm" onClick={run} disabled={busy || !s.name || !s.query.trim()}>{busy ? 'Running…' : 'Run query'}</Button>
      </div>
      {error && <p className="mt-2 rounded-md border border-danger/40 bg-danger/5 p-2 text-xs text-danger" role="alert">{error}</p>}
      {tested && tested.rows.length > 0 && (
        <div className="mt-2 max-h-44 overflow-auto rounded-md border border-line text-xs">
          <table className="w-full"><thead><tr>{tested.columns.map((c) => <th key={c.name} className="px-2 py-1 text-left">{c.name}</th>)}</tr></thead>
            <tbody>{tested.rows.map((r, i) => <tr key={i}>{r.map((v, j) => <td key={j} className="px-2">{String(v ?? '')}</td>)}</tr>)}</tbody></table>
        </div>
      )}
      {tested && <p className="mt-1 text-xs text-ink-soft">{tested.columns.length} columns: {tested.columns.map((c) => c.name).join(', ')}</p>}
    </Modal>
  );
}

/** CWBA-298: the schemes an administrator may allow for embedded JDBC connections (the server's known drivers). */
export const JDBC_SCHEMES = ['db2', 'h2', 'hsqldb', 'mariadb', 'mysql', 'oracle', 'postgresql', 'redshift', 'snowflake', 'sqlserver', 'vertica'];
interface JdbcSetting { mode: 'ALLOW_LIST' | 'JNDI_ONLY'; schemes: string[] }
type Approved = SourcesInfo['approved'] & { jdbc?: JdbcSetting };

/** CWBA-104: administrators choose the connections and catalogs reports may query; CWBA-298: embedded JDBC. */
export function SourcesAdminDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const info = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: open });
  const [list, setList] = useState<Approved>({ sql: [], olap: [] });
  const jdbc: JdbcSetting = list.jdbc ?? { mode: 'ALLOW_LIST', schemes: JDBC_SCHEMES };
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (info.data) setList(info.data.approved as Approved);
  }, [info.data]);
  const toggle = (type: 'sql' | 'olap', name: string) => setList((l) => ({ ...l, [type]: l[type].some((x) => x.name === name) ? l[type].filter((x) => x.name !== name) : [...l[type], { name, label: name }] }));
  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title="Report data sources" width={560}
      description="Connections and cubes that people with the Write Report Queries permission may write queries on."
      footer={<>
        <span className="mr-auto text-xs text-danger">{error ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button variant="primary" disabled={saving || !info.data?.admin} onClick={async () => {
          setSaving(true);
          setError(null);
          try { await sourcesApi.save(list); await info.refetch(); onClose(); } catch (e) { setError((e as Error).message); } finally { setSaving(false); }
        }}>Save</Button>
      </>}>
      {info.isLoading && <Spinner label="Loading…" />}
      {info.data && !info.data.admin && <p className="text-sm text-danger">Only administrators can change this list.</p>}
      {(info.data as { notice?: string } | undefined)?.notice && (
        <p role="alert" className="mb-3 rounded border border-[#e0b000] bg-[#fff8e1] p-2 text-xs text-[#5c4400]">{(info.data as { notice?: string }).notice}</p>
      )}
      <div className="mb-3 rounded border border-line bg-surface p-2 text-xs text-ink-soft" role="note">
        <strong className="text-ink">The database account is the security boundary.</strong> Everyone with the Write Report Queries permission
        can read everything a checked connection&apos;s account can see, so use a read-only account limited to that data. Studio&apos;s query checks
        (one SELECT, bound parameters) are an extra safeguard: they can&apos;t stop a database function with side effects inside a SELECT.
        Assign the permission to roles in Administration &gt; Users &amp; Roles.
      </div>
      {info.data?.candidates && (['sql', 'olap'] as const).map((type) => (
        <div key={type} className="mb-3">
          <span className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">{type === 'sql' ? 'Database connections (SQL)' : 'Mondrian catalogs (MDX)'}</span>
          {info.data!.candidates![type].map((n) => (
            <label key={n} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={list[type].some((x) => x.name === n)} onChange={() => toggle(type, n)} />{n}</label>
          ))}
          {!info.data!.candidates![type].length && <p className="text-xs text-ink-faint">None defined on the server.</p>}
        </div>
      ))}
      <fieldset className="mb-1" aria-label="Embedded JDBC connections">
        <legend className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">Embedded JDBC connections in reports</legend>
        <p className="mb-1 text-xs text-ink-faint">Reports can carry their own JDBC connection. Some driver options run code or read files on the server, so they are always refused (for example H2 INIT, PostgreSQL socketFactory, MySQL allowLoadLocalInfile), as are unknown driver classes and SQL run on connect.</p>
        <label className="flex items-center gap-2 text-sm"><input type="radio" name="jdbc-mode" checked={jdbc.mode === 'ALLOW_LIST'} onChange={() => setList({ ...list, jdbc: { ...jdbc, mode: 'ALLOW_LIST' } })} /> Allow these databases</label>
        {jdbc.mode === 'ALLOW_LIST' && (
          <div className="ml-6 grid grid-cols-3 gap-x-3">
            {JDBC_SCHEMES.map((sc) => (
              <label key={sc} className="flex items-center gap-1.5 text-sm"><input type="checkbox" checked={jdbc.schemes.includes(sc)}
                onChange={() => setList({ ...list, jdbc: { ...jdbc, schemes: jdbc.schemes.includes(sc) ? jdbc.schemes.filter((x) => x !== sc) : [...jdbc.schemes, sc] } })} /> {sc}</label>
            ))}
          </div>
        )}
        <label className="flex items-center gap-2 text-sm"><input type="radio" name="jdbc-mode" checked={jdbc.mode === 'JNDI_ONLY'} onChange={() => setList({ ...list, jdbc: { ...jdbc, mode: 'JNDI_ONLY' } })} /> Only the server&apos;s JNDI connections</label>
      </fieldset>
    </Modal>
  );
}
