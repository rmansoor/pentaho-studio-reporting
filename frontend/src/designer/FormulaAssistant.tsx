/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Sparkles } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Button, ErrorBox, Spinner, cx, inputCls } from '@studio/common/components/ui';
import { assistantTexts as t } from '../i18n/assistant';
import { assistantApi, type FormulaAnswer, type FormulaMode, type QuickFormulaField } from './assistantApi';
import { useAssistantStatus } from './ReportAssistant';

/**
 * The formula editor's assistant (CWBA-1008): writes a formula from a sentence, explains the one in the editor, or
 * fixes it when it fails. The server checks every proposal with the report engine before it is offered; "Use this
 * formula" only puts it in the editor, and nothing is saved until the editor's Save.
 */
export function FormulaAssistant({ path, quickFields, formula, failing, onUse }: {
  /** The stored report: its fields are read on the server, as the author. */
  path?: string;
  /** CWBA-1015: instead, a quick report's fields (its calculated-column dialog). */
  quickFields?: QuickFormulaField[];
  formula: string;
  /** The editor's own check fails: offer Fix. */
  failing: boolean;
  onUse: (formula: string) => void;
}) {
  const status = useAssistantStatus();
  const [request, setRequest] = useState('');
  const [busy, setBusy] = useState<FormulaMode | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [answer, setAnswer] = useState<FormulaAnswer | null>(null);
  const abort = useRef<AbortController | null>(null);
  useEffect(() => () => abort.current?.abort(), []);
  if (!status.data?.available) return null;
  const empty = !formula.trim() || formula.trim() === '=';

  const ask = async (mode: FormulaMode) => {
    abort.current?.abort();
    const ctl = new AbortController();
    abort.current = ctl;
    setBusy(mode);
    setError(null);
    setAnswer(null);
    try {
      const r = quickFields
        ? await assistantApi.quickFormula(mode, quickFields, request, formula, ctl.signal)
        : await assistantApi.formula(mode, path ?? '', request, formula, ctl.signal);
      if (!ctl.signal.aborted) setAnswer(r.answer);
    } catch (e) {
      if (!ctl.signal.aborted) setError(e);
    } finally {
      if (abort.current === ctl) setBusy(null);
    }
  };
  return (
    <section aria-label={t('formulaTitle')} className="mb-3 rounded-lg border border-line bg-sunken/40 p-3">
      <label className="block">
        <span className="mb-1 flex items-center gap-1 text-xs font-semibold uppercase tracking-wide text-ink-soft"><Sparkles size={13} aria-hidden="true" /> {t('formulaAsk')}</span>
        <input className={inputCls} value={request} maxLength={1000} placeholder={t('formulaPlaceholder')}
          onChange={(e) => setRequest(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && request.trim() && !busy) { e.preventDefault(); void ask('write'); } }} />
      </label>
      <div className="mt-2 flex flex-wrap items-center gap-2">
        <Button size="sm" variant="primary" disabled={!request.trim() || !!busy} onClick={() => void ask('write')}>{busy === 'write' ? t('working') : t('write')}</Button>
        <Button size="sm" variant="ghost" disabled={empty || !!busy} onClick={() => void ask('explain')}>{busy === 'explain' ? t('working') : t('explain')}</Button>
        {failing && !empty && <Button size="sm" variant="ghost" disabled={!!busy} onClick={() => void ask('fix')}>{busy === 'fix' ? t('working') : t('fix')}</Button>}
        {busy && <Spinner />}
        <span className="ml-auto text-xs text-ink-soft">{t('noRows')}</span>
      </div>
      {error != null && <div className="mt-2"><ErrorBox error={error} /></div>}
      {answer?.action === 'ask' && (
        <p role="status" className="mt-2 text-sm"><b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('asks')}</b>{answer.question}</p>
      )}
      {answer?.action === 'explain' && (
        <div role="status" className="mt-2 text-sm"><b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('explanation')}</b><p className="m-0 whitespace-pre-line">{answer.explanation}</p></div>
      )}
      {(answer?.action === 'formula' || answer?.action === 'unfixed') && (
        <div role="status" className="mt-2 text-sm">
          <b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('proposal')}</b>
          <code aria-label={t('proposal')} className={cx('mt-1 block whitespace-pre-wrap break-all rounded-md border bg-surface px-2 py-1 font-mono text-xs', answer.action === 'unfixed' ? 'border-danger' : 'border-line')}>{answer.formula}</code>
          {answer.explanation && <p className="mb-0 mt-1">{answer.explanation}</p>}
          {answer.action === 'unfixed'
            ? <p role="alert" className="mb-0 mt-1 text-danger">{t('unfixed', { error: answer.error.message })}</p>
            : <div className="mt-2 flex items-center gap-2">
                <Button size="sm" variant="primary" onClick={() => { onUse(answer.formula); setAnswer(null); }}>{t('useFormula')}</Button>
                <span className="text-xs text-ink-soft">{t(quickFields ? 'useHintQuick' : 'useHint')}</span>
              </div>}
        </div>
      )}
    </section>
  );
}
