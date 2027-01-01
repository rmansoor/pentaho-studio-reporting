/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Sparkles } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Button, ErrorBox, Spinner, cx, inputCls } from '@studio/common/components/ui';
import { assistantTexts as t } from '../i18n/assistant';
import { assistantApi, type FormulaMode, type SqlAnswer } from './assistantApi';
import { useAssistantStatus } from './ReportAssistant';
import { SavedReportNotice } from './saveState';

/**
 * The SQL editor's assistant (CWBA-1010): writes a query from a sentence, explains the one in the editor, or fixes it
 * after a failed Run query. The server reads the saved source's tables and columns (never rows) as the author, and offers
 * only a query that passes the read-only rules and names the connection's own tables. "Use this query" only puts it in
 * the editor: nothing runs until the author's Run query, and nothing is saved until Apply and Save.
 */
export function SqlAssistant({ path, source, sql, failure, parameters, onUse }: {
  path: string;
  /** CWBA-1448: the report's parameter names as the editor has them, saved or not, so a new one may be used at once. */
  parameters: string[];
  /** The saved source's id (d0, d1…). */
  source: string;
  sql: string;
  /** The error of the author's last run of this query, if it failed: offer Fix. */
  failure: string | null;
  onUse: (sql: string) => void;
}) {
  const status = useAssistantStatus();
  const [request, setRequest] = useState('');
  const [busy, setBusy] = useState<FormulaMode | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [answer, setAnswer] = useState<SqlAnswer | null>(null);
  const abort = useRef<AbortController | null>(null);
  useEffect(() => () => abort.current?.abort(), []);
  if (!status.data?.available) return null;
  const empty = !sql.trim();

  const ask = async (mode: FormulaMode) => {
    abort.current?.abort();
    const ctl = new AbortController();
    abort.current = ctl;
    setBusy(mode);
    setError(null);
    setAnswer(null);
    try {
      const r = await assistantApi.sql(mode, path, source, mode === 'write' ? request : '', mode === 'write' ? '' : sql, mode === 'fix' ? failure : null, parameters, ctl.signal);
      if (!ctl.signal.aborted) setAnswer(r.answer);
    } catch (e) {
      if (!ctl.signal.aborted) setError(e);
    } finally {
      if (abort.current === ctl) setBusy(null);
    }
  };
  return (
    <section aria-label={t('sqlTitle')} className="rounded-lg border border-line bg-sunken/40 p-3">
      <SavedReportNotice />
      <label className="block">
        <span className="mb-1 flex items-center gap-1 text-xs font-semibold uppercase tracking-wide text-ink-soft"><Sparkles size={13} aria-hidden="true" /> {t('sqlAsk')}</span>
        <input className={inputCls} value={request} maxLength={1000} placeholder={t('sqlPlaceholder')}
          onChange={(e) => setRequest(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && request.trim() && !busy) { e.preventDefault(); void ask('write'); } }} />
      </label>
      <div className="mt-2 flex flex-wrap items-center gap-2">
        <Button size="sm" variant="primary" disabled={!request.trim() || !!busy} onClick={() => void ask('write')}>{busy === 'write' ? t('working') : t('write')}</Button>
        <Button size="sm" variant="ghost" disabled={empty || !!busy} onClick={() => void ask('explain')}>{busy === 'explain' ? t('working') : t('explain')}</Button>
        {failure && !empty && <Button size="sm" variant="ghost" disabled={!!busy} onClick={() => void ask('fix')}>{busy === 'fix' ? t('working') : t('fix')}</Button>}
        {busy && <Spinner />}
        <span className="ml-auto text-xs text-ink-soft">{t('sqlNoRows')}</span>
      </div>
      {error != null && <div className="mt-2"><ErrorBox error={error} /></div>}
      {answer?.action === 'ask' && (
        <p role="status" className="mt-2 text-sm"><b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('asks')}</b>{answer.question}</p>
      )}
      {answer?.action === 'explain' && (
        <div role="status" className="mt-2 text-sm"><b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('explanation')}</b><p className="m-0 whitespace-pre-line">{answer.explanation}</p></div>
      )}
      {(answer?.action === 'sql' || answer?.action === 'unchecked') && (
        <div role="status" className="mt-2 text-sm">
          <b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('sqlProposal')}</b>
          <code aria-label={t('sqlProposal')} className={cx('mt-1 block max-h-48 overflow-auto whitespace-pre-wrap break-all rounded-md border bg-surface px-2 py-1 font-mono text-xs', answer.action === 'unchecked' ? 'border-danger' : 'border-line')}>{answer.sql}</code>
          {answer.explanation && <p className="mb-0 mt-1">{answer.explanation}</p>}
          {answer.action === 'unchecked'
            ? <p role="alert" className="mb-0 mt-1 text-danger">{t('sqlUnchecked', { error: answer.error })}</p>
            : <div className="mt-2 flex items-center gap-2">
                <Button size="sm" variant="primary" onClick={() => { onUse(answer.sql); setAnswer(null); }}>{t('useSql')}</Button>
                <span className="text-xs text-ink-soft">{t('useSqlHint')}</span>
              </div>}
        </div>
      )}
    </section>
  );
}
