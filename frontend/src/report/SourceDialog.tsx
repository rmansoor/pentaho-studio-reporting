/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { SourcesChanged, sourcesApi, type SourcesInfo } from '@studio/common/lib/api';
import { reapplySources } from './reapplySources';
import { Button, ErrorBox, Field, IconButton, Modal, Select, Spinner, Toggle, inputCls } from '@studio/common/components/ui';
import { ApprovedSourceSelect, CantWriteQueries, QueryPanel, mdxParameter, sqlParameter } from '@studio/common/report/QueryPanel';
import type { ReportSource } from '@studio/common/lib/types';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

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
  const readOnly = !!info.data && !info.data.author;
  const problem = readOnly ? t('query.problems.readOnly') : !s.name ? t('query.problems.source') : !s.query.trim() ? t('query.problems.query') : !tested ? t('query.problems.run') : null;
  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title={t('query.title')} width={820}
      description={t('query.description')}
      footer={<>
        <span className="mr-auto text-xs text-danger">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={!!problem} onClick={() => { onSave({ ...s, columns: tested!.columns }); onClose(); }}>{t('query.use')}</Button>
      </>}>
      {info.isLoading && <Spinner label={t('query.loadingSources')} />}
      {info.error && <ErrorBox error={info.error} />}
      {readOnly && <CantWriteQueries />}
      <div className="grid grid-cols-[140px_1fr] gap-2">
        <Field label={t('query.kind')}><Select value={s.type} onChange={(type) => { setS({ ...s, type: type as ReportSource['type'], name: '' }); setTested(null); }} options={[{ value: 'sql', label: 'SQL' }, { value: 'olap', label: t('query.olap') }]} /></Field>
        <ApprovedSourceSelect heading label={s.type === 'sql' ? t('query.connection') : t('query.catalog')} what={s.type === 'sql' ? t('query.connections') : t('query.catalogs')} value={s.name} approved={approved} loading={info.isLoading} disabled={readOnly} onChange={(name) => { setS({ ...s, name }); setTested(null); }} />
      </div>
      <div className="mt-2 flex flex-col gap-2">
        <QueryPanel language={s.type === 'sql' ? 'SQL' : 'MDX'} text={s.query} onChange={(query) => { setS({ ...s, query }); setTested(null); }} rows={9} readOnly={readOnly}
          parameters={s.params.filter((p) => p.name).map((p) => ({ name: p.name, insert: s.type === 'sql' ? sqlParameter(p.name) : mdxParameter(p.name, p.type === 'NUMERIC') }))}
          placeholder={s.type === 'sql' ? 'SELECT CUSTOMERNAME, TERRITORY, CREDITLIMIT FROM CUSTOMER_W_TER WHERE TERRITORY = ${region} ORDER BY TERRITORY, CUSTOMERNAME' : 'SELECT [Measures].[Sales] ON COLUMNS, [Product].[Line].Members ON ROWS FROM [SteelWheelsSales]'}
          onRun={() => void run()} running={busy} canRun={!readOnly && !!s.name && !!s.query.trim()} runHint={t('query.runHint')}
          result={error ? { error } : tested?.rows.length ? { columns: tested.columns.map((c) => ({ name: c.name, type: c.dataType })), rows: tested.rows as (string | number | boolean | null)[][], more: tested.truncated } : null}>
          <fieldset disabled={readOnly}>
            <span className="mb-1 block text-xs font-medium text-ink-soft">{t('query.parameters')}</span>
            {s.params.map((p, i) => (
              <div key={i} className="mb-1 grid grid-cols-[120px_1fr_110px_1fr_auto_auto] items-center gap-1">
                <input className={inputCls} aria-label={t('query.name')} placeholder={t('query.namePlaceholder')} value={p.name} onChange={(e) => setParam(i, { name: e.target.value.replace(/[^A-Za-z0-9_]/g, '') })} />
                <input className={inputCls} aria-label={t('query.label')} placeholder={t('query.label')} value={p.label} onChange={(e) => setParam(i, { label: e.target.value })} />
                <Select value={p.type} onChange={(type) => setParam(i, { type: type as Param['type'] })} options={[{ value: 'STRING', label: t('common.text') }, { value: 'NUMERIC', label: t('common.number') }, { value: 'DATE', label: t('common.date') }]} />
                <input className={inputCls} aria-label={t('query.default')} placeholder={p.multi ? t('query.defaults') : t('query.default')} type={p.type === 'DATE' && !p.multi ? 'date' : 'text'} value={p.default.join(', ')}
                  onChange={(e) => setParam(i, { default: e.target.value.split(',').map((x) => x.trim()).filter(Boolean) })} />
                <Toggle label={t('query.several')} checked={!!p.multi} onChange={(multi) => setParam(i, { multi })} />
                <IconButton label={t('common.removeParameter')} onClick={() => setS({ ...s, params: s.params.filter((_, j) => j !== i) })}><Trash2 size={13} /></IconButton>
              </div>
            ))}
            <Button size="sm" variant="ghost" disabled={readOnly} onClick={() => setS({ ...s, params: [...s.params, { name: `p${s.params.length + 1}`, label: '', type: 'STRING', default: [] }] })}><Plus size={13} /> {t('common.addParameter')}</Button>
          </fieldset>
        </QueryPanel>
        {tested && <p className="text-xs text-ink-soft">{t('query.columns', { count: tested.columns.length, names: tested.columns.map((c) => c.name).join(', ') })}</p>}
      </div>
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
  const queryClient = useQueryClient();
  const [list, setList] = useState<Approved>({ sql: [], olap: [] });
  const jdbc: JdbcSetting = list.jdbc ?? { mode: 'ALLOW_LIST', schemes: JDBC_SCHEMES };
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // CWBA-1283: the list this user started from and its version; edits are saved from it, never over someone else's
  const [base, setBase] = useState<{ approved: Approved; version?: string } | null>(null);
  const [changed, setChanged] = useState<string | null>(null);
  useEffect(() => {
    if (!open) {
      setBase(null);
      setChanged(null);
    } else if (info.data && !base) {
      setList(info.data.approved as Approved);
      setBase({ approved: info.data.approved as Approved, version: info.data.version });
    }
  }, [open, info.data, base]);
  const save = async () => {
    setSaving(true);
    setError(null);
    try {
      try {
        await sourcesApi.save(list, base?.version);
      } catch (e) {
        // CWBA-1391: the save didn't name its version (428) and nobody changed the list: save once more from the one named
        const same = e instanceof SourcesChanged && e.status === 428 && e.version && base
          && JSON.stringify(e.approved) === JSON.stringify(base.approved);
        if (!same) throw e;
        await sourcesApi.save(list, (e as SourcesChanged).version);
      }
      await info.refetch();
      onClose();
    } catch (e) {
      if (e instanceof SourcesChanged && base) {
        // someone else saved meanwhile: show their list with this user's changes on top, and let them save again
        const now = await sourcesApi.list().catch(() => null);
        if (now) queryClient.setQueryData(['report-sources'], now);
        const fresh = (now?.approved ?? e.approved) as Approved;
        const { list: merged, dropped } = reapplySources(base.approved, list, fresh, now?.candidates);
        setList(merged as Approved);
        setBase({ approved: fresh, version: now?.version ?? e.version });
        setChanged([t('sources.changedNotice'), ...dropped.map((names) => t('sources.changedDropped', { names }))].join(' '));
      } else {
        setError((e as Error).message);
      }
    } finally {
      setSaving(false);
    }
  };
  const toggle = (type: 'sql' | 'olap', name: string) => setList((l) => ({ ...l, [type]: l[type].some((x) => x.name === name) ? l[type].filter((x) => x.name !== name) : [...l[type], { name, label: name }] }));
  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title={t('sources.title')} width={560}
      description={t('sources.description')}
      footer={<>
        <span className="mr-auto text-xs text-danger">{error ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={saving || !info.data?.admin} onClick={() => void save()}>{t('common.save')}</Button>
      </>}>
      {info.isLoading && <Spinner label={t('common.loading')} />}
      {changed && (
        <p role="alert" data-testid="sources-changed" className="mb-3 rounded border border-[#e0b000] bg-[#fff8e1] p-2 text-xs text-[#5c4400]">{changed}</p>
      )}
      {info.data && !info.data.admin && <p className="text-sm text-danger">{t('sources.adminOnly')}</p>}
      {(info.data as { notice?: string } | undefined)?.notice && (
        <p role="alert" className="mb-3 rounded border border-[#e0b000] bg-[#fff8e1] p-2 text-xs text-[#5c4400]">{(info.data as { notice?: string }).notice}</p>
      )}
      <div className="mb-3 rounded border border-line bg-surface p-2 text-xs text-ink-soft" role="note">
        <strong className="text-ink">{t('sources.boundaryTitle')}</strong> {t('sources.boundaryText')}
      </div>
      {info.data?.candidates && (['sql', 'olap'] as const).map((type) => (
        <div key={type} className="mb-3">
          <span className="mb-1 block text-xs font-medium text-ink-soft">{type === 'sql' ? t('sources.sql') : t('sources.olap')}</span>
          {info.data!.candidates![type].map((n) => (
            <label key={n} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={list[type].some((x) => x.name === n)} onChange={() => toggle(type, n)} />{n}</label>
          ))}
          {!info.data!.candidates![type].length && <p className="text-xs text-ink-faint">{t('sources.noneDefined')}</p>}
        </div>
      ))}
      <fieldset className="mb-1" aria-label={t('sources.jdbcLabel')}>
        <legend className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">{t('sources.jdbcLegend')}</legend>
        <p className="mb-1 text-xs text-ink-faint">{t('sources.jdbcNote')}</p>
        <label className="flex items-center gap-2 text-sm"><input type="radio" name="jdbc-mode" checked={jdbc.mode === 'ALLOW_LIST'} onChange={() => setList({ ...list, jdbc: { ...jdbc, mode: 'ALLOW_LIST' } })} /> {t('sources.allowList')}</label>
        {jdbc.mode === 'ALLOW_LIST' && (
          <div className="ml-6 grid grid-cols-3 gap-x-3">
            {JDBC_SCHEMES.map((sc) => (
              <label key={sc} className="flex items-center gap-1.5 text-sm"><input type="checkbox" checked={jdbc.schemes.includes(sc)}
                onChange={() => setList({ ...list, jdbc: { ...jdbc, schemes: jdbc.schemes.includes(sc) ? jdbc.schemes.filter((x) => x !== sc) : [...jdbc.schemes, sc] } })} /> {sc}</label>
            ))}
          </div>
        )}
        <label className="flex items-center gap-2 text-sm"><input type="radio" name="jdbc-mode" checked={jdbc.mode === 'JNDI_ONLY'} onChange={() => setList({ ...list, jdbc: { ...jdbc, mode: 'JNDI_ONLY' } })} /> {t('sources.jndiOnly')}</label>
      </fieldset>
    </Modal>
  );
}
