/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Lock, Plus } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { sourcesApi } from '@studio/common/lib/api';
import { CantWriteQueries, QueryPanel, sqlParameter } from '@studio/common/report/QueryPanel';
import { fieldsApi, type DataSource, type DesignerDocument, type QueryPreview, type SqlConnection } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as t } from '../i18n/sources';
import { SourcesAdminDialog } from '../report/SourceDialog';
import { SqlAssistant } from './SqlAssistant';
import { ServerConnections, type SourcesWithTypes } from './ServerConnections';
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
  const mayWrite = !!access.data?.author;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState<string>('');
  const [limit, setLimit] = useState('');
  const [timeout, setTimeoutText] = useState('');
  const [replacing, setReplacing] = useState(false);
  // CWBA-1280: the custom (JDBC) connection is folded away unless the source has one
  const [customOpen, setCustomOpen] = useState(false);
  // CWBA-806: with Quick reports the model picker (and its button) isn't shown, so administrators approve connections here
  const [approving, setApproving] = useState(false);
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
    setCustomOpen(s?.sql?.connection.kind === 'jdbc');
    setResult(null);
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.sql) return null;
  const sql = src.sql;
  const c = sql.connection;
  const storedSrc = stored?.find((x) => x.id === src.id);
  // a test runs on the saved connection: not one that is new or changed (or has a new password)
  const { password: newPassword, ...shown } = c;
  const connectionChanged = !storedSrc || JSON.stringify(storedSrc.sql?.connection) !== JSON.stringify(shown) || !!newPassword;
  // CWBA-1282: a server connection runs before saving (the server checks it is approved); a JDBC one once saved
  const unsavedServer = connectionChanged && c.kind === 'jndi' && !!c.name;
  const saveFirst = connectionChanged && !unsavedServer;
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
      setResult(await fieldsApi.test({ path: doc.path, source: src.id, query: active, text: sql.texts[active] ?? '',
        ...(unsavedServer ? { connection: { kind: 'jndi' as const, name: c.name ?? '' } } : {}) }));
    } catch (e) {
      setResult({ query: active, notes: [], error: (e as Error).message });
    } finally {
      setTesting(false);
    }
  };
  const apply = () => {
    const why = connectionReason(c) ?? src.queries.map((q) => nameReason(q, src.queries.filter((x) => x !== q))).find(Boolean)
      ?? (src.queries.some((q) => (sql.texts[q] ?? '').length > MAX_TEXT) ? t('sql.tooLong', { max: String(MAX_TEXT) }) : null);
    const lim = limit.trim() === '' ? 0 : Number(limit);
    const to = timeout.trim() === '' ? 0 : Number(timeout);
    if (why) return toast(why, 'error');
    if (!Number.isInteger(lim) || lim < 0 || lim > 1_000_000) return toast(t('sql.badLimit'), 'error');
    if (!Number.isInteger(to) || to < 0 || to > 3600) return toast(t('sql.badTimeout'), 'error');
    const limits: { queryLimit?: number; queryTimeout?: number } = {};
    if (lim !== Math.max(0, r.queryLimit ?? 0)) limits.queryLimit = lim;
    if (to !== Math.max(0, r.queryTimeout ?? 0)) limits.queryTimeout = to;
    const op = sqlEditOp(r, src, limits);
    afterEdit(edit(op), onClose);
  };
  const scheme = schemeOf(c.url);
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? t('sql.newTitle') : t('sql.title', { name: src.label })} width={980}
      description={t('sql.description', { example: '${name}' })}
      footer={<>
        <span className="mr-auto text-xs text-ink-faint">{t('sql.rowLimit')} <input aria-label={t('sql.rowLimit')} inputMode="numeric" className="ml-1 h-7 w-24 rounded border border-line px-1" placeholder={t('sql.none')} value={limit} onChange={(e) => setLimit(e.target.value)} disabled={readOnly} />
          <span className="ml-3">{t('sql.timeout')}</span> <input aria-label={t('sql.queryTimeout')} inputMode="numeric" className="ml-1 h-7 w-20 rounded border border-line px-1" placeholder={t('sql.none')} value={timeout} onChange={(e) => setTimeoutText(e.target.value)} disabled={readOnly} /></span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button onClick={apply} disabled={readOnly}>{t('common.apply')}</Button>
      </>}>
      {!access.isLoading && !mayWrite && (
        <CantWriteQueries />
      )}
      <div className="grid grid-cols-[260px_minmax(0,1fr)] gap-4">
        <section aria-label={t('sql.connection')} className="flex flex-col gap-2">
          <h3 className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('sql.connection')}</h3>
          {c.kind === 'other' ? <p className="text-xs text-ink-soft">{t('sql.otherConnection', { name: c.class })}</p> : (
            <>
              {/* CWBA-1280: the server's connections first; a JDBC connection of the report's own is the advanced choice */}
              <h4 className="text-sm font-medium text-ink">{t('sql.serverConnection')}</h4>
              <ServerConnections info={access.data as SourcesWithTypes | undefined} loading={access.isLoading} disabled={readOnly}
                value={c.kind === 'jndi' ? c.name ?? '' : ''}
                onPick={(name) => setSrc({ ...src, sql: { ...sql, connection: { kind: 'jndi', name } } })} />
              {access.data?.admin && (
                <Button size="sm" variant="ghost" className="self-start" onClick={() => setApproving(true)}>{t('sql.approveConnections')}</Button>
              )}
              <details className="mt-1 flex flex-col gap-2 rounded-md border border-line px-2 py-1" open={customOpen}
                onToggle={(e) => setCustomOpen((e.target as HTMLDetailsElement).open)}>
                <summary className="cursor-pointer text-sm text-ink-soft">{t('sql.customConnection')}</summary>
                <p className="mt-1 text-xs text-ink-faint">{t('sql.customHint')}</p>
                {c.kind !== 'jdbc' && (
                  <Button size="sm" variant="ghost" className="mt-1 self-start" disabled={readOnly}
                    onClick={() => setSrc({ ...src, sql: { ...sql, connection: { kind: 'jdbc', url: '', driver: null, user: '' } } })}>{t('sql.useCustom')}</Button>
                )}
              {c.kind === 'jdbc' && (
                <>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('sql.url')}
                    <input aria-label={t('sql.jdbcUrl')} className={input} value={c.url ?? ''} disabled={readOnly} placeholder="jdbc:postgresql://host:5432/db" onChange={(e) => setConn({ url: e.target.value, urlHidden: undefined })} />
                    {c.urlHidden && <span className="text-xs text-ink-faint">{t('sql.urlHidden')}</span>}
                  </label>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('sql.driver')}
                    <select aria-label={t('sql.jdbcDriver')} className={input} value={c.driver ?? ''} disabled={readOnly} onChange={(e) => setConn({ driver: e.target.value || null })}>
                      <option value="">{t('sql.fromUrl')}</option>
                      {(scheme && DRIVERS[scheme] ? DRIVERS[scheme] : Object.values(DRIVERS).flat()).map((d) => <option key={d} value={d}>{d}</option>)}
                      {c.driver && !Object.values(DRIVERS).flat().includes(c.driver) && <option value={c.driver}>{t('sql.notAllowed', { name: c.driver })}</option>}
                    </select>
                  </label>
                  <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('sql.user')}
                    <input aria-label={t('sql.user')} className={input} value={c.user ?? ''} disabled={readOnly} onChange={(e) => setConn({ user: e.target.value })} />
                  </label>
                  <div className="flex flex-col gap-1 text-xs text-ink-soft">{t('sql.password')}
                    {c.passwordSaved && !replacing ? (
                      <span className="flex items-center gap-2 text-sm text-ink"><span aria-label={t('sql.passwordSaved')}>{t('sql.saved')}</span>
                        <Button size="sm" variant="ghost" disabled={readOnly} onClick={() => setReplacing(true)}>{t('sql.replace')}</Button></span>
                    ) : (
                      <input aria-label={t('sql.newPassword')} type="password" autoComplete="new-password" className={input} disabled={readOnly} value={c.password ?? ''}
                        placeholder={c.passwordSaved ? t('sql.newPasswordPlaceholder') : ''} onChange={(e) => setConn({ password: e.target.value })} />
                    )}
                  </div>
                  <p className="text-xs text-ink-faint">{t('sql.refusedOptions')}</p>
                </>
              )}
              </details>
            </>
          )}
          <h3 className="mt-2 flex items-center justify-between text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('common.queries')}
            {!readOnly && <button aria-label={t('common.addQuery')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={addQuery}><Plus size={13} /></button>}
          </h3>
          <ul role="listbox" aria-label={t('common.queries')} className="flex flex-col">
            {src.queries.map((q) => (
              <li key={q} role="option" aria-selected={q === active} onClick={() => { setActive(q); setResult(null); }}
                className={cx('cursor-pointer truncate rounded px-2 py-1 text-sm', q === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                {q}{(sql.scripts[q] || sql.globalScript) && <span className="ml-1 text-xs text-[#7a5300]">{t('common.script')}</span>}
              </li>
            ))}
          </ul>
          <p className="text-xs text-ink-faint">{t('common.renameHint')}</p>
        </section>
        <section aria-label={t('common.queryLabel', { name: active })} className="flex min-w-0 flex-col gap-2">
          {scripted && (
            <p role="note" className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" />
              {sql.globalScript ? t('sql.sourceScript', { language: sql.globalScript }) : t('sql.queryScript', { language: scripted })}</p>
          )}
          {mayWrite && !readOnly && !scripted && !connectionChanged && src.id.startsWith('d') && (
            <SqlAssistant path={doc.path} source={src.id} sql={sql.texts[active] ?? ''} failure={result?.query === active ? result.error ?? null : null} parameters={params}
              onUse={(text) => { setText(active, text); setResult(null); }} />
          )}
          <QueryPanel language="SQL" text={sql.texts[active] ?? ''} onChange={(t) => setText(active, t)} readOnly={readOnly} parameters={params.map((name) => ({ name, insert: sqlParameter(name) }))}
            onRun={() => void test()} running={testing} canRun={mayWrite && !scripted && !saveFirst} result={result}
            runHint={saveFirst ? t('sql.saveToRun') : t('sql.runHint')} />
        </section>
      </div>
      <SourcesAdminDialog open={approving} onClose={() => setApproving(false)} />
    </Modal>
  );
}
