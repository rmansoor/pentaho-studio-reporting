/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Sparkles } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Button, ErrorBox, Spinner, inputCls } from '@studio/common/components/ui';
import { assistantTexts as t } from '../i18n/assistant';
import { assistantApi, type ParameterAnswer, type ProposedParameter } from './assistantApi';
import type { DesignerDocument } from './designerApi';
import { draftFor, type DraftNote } from './parameterDraft';
import { useAssistantStatus } from './ReportAssistant';
import { SavedReportNotice } from './saveState';

const OP_TEXT: Record<NonNullable<ProposedParameter['filter']>['op'], string> = { '=': '=', '>=': '≥', '<=': '≤', in: '∈' };

/** One line on what a proposed parameter is and does. */
function describe(p: ProposedParameter): string {
  const parts = [t(`paramTypes.${p.type}`) + (p.multi ? ` · ${t('paramMulti')}` : '')];
  if (p.values) parts.push(t('paramValuesOf', { column: p.values }));
  if (p.default) parts.push(t('paramDefault', { value: p.default }));
  if (p.defaultFormula) parts.push(t('paramDefault', { value: p.defaultFormula }));
  if (p.filter) parts.push(t('paramFilter', { column: p.filter.column, op: OP_TEXT[p.filter.op], name: p.name }));
  if (p.mandatory) parts.push(t('paramRequired'));
  return parts.join(' · ');
}

const noteText = (n: DraftNote) => (n.kind === 'notSql' ? t('paramNotSql') : n.kind === 'column' ? t('paramColumnQuoted', n)
  : n.kind === 'notWired' ? t('paramNotWired', n) : t('paramPlainInstead', n));

/**
 * The parameter editor's assistant (CWBA-1009): proposes parameters from a description. The server checks each one
 * against the stored report; "Add to the list" puts them in the editor with their lists of values and the query's
 * filter, to review there. Nothing changes in the report until the editor's Apply, as one step.
 */
export function ParameterAssistant({ doc, taken, onAdd }: {
  doc: DesignerDocument;
  /** The names the editor's list has now: a proposal with one of them can't be added. */
  taken: string[];
  onAdd: (proposed: ProposedParameter[]) => void;
}) {
  const status = useAssistantStatus();
  const [request, setRequest] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [answer, setAnswer] = useState<ParameterAnswer | null>(null);
  const abort = useRef<AbortController | null>(null);
  useEffect(() => () => abort.current?.abort(), []);
  if (!status.data?.available) return null;

  const ask = async () => {
    abort.current?.abort();
    const ctl = new AbortController();
    abort.current = ctl;
    setBusy(true);
    setError(null);
    setAnswer(null);
    try {
      const r = await assistantApi.parameters(doc.path, request, ctl.signal);
      if (!ctl.signal.aborted) setAnswer(r.answer);
    } catch (e) {
      if (!ctl.signal.aborted) setError(e);
    } finally {
      if (abort.current === ctl) setBusy(false);
    }
  };
  const proposal = answer && answer.action !== 'ask' ? answer : null;
  const clash = proposal ? proposal.parameters.filter((p) => taken.includes(p.name)).map((p) => p.name) : [];
  const notes = proposal?.action === 'parameters' ? draftFor(doc, proposal.parameters).notes : [];
  return (
    <section aria-label={t('paramTitle')} className="mb-3 rounded-lg border border-line bg-sunken/40 p-3">
      <SavedReportNotice />
      <label className="block">
        <span className="mb-1 flex items-center gap-1 text-xs font-semibold uppercase tracking-wide text-ink-soft"><Sparkles size={13} aria-hidden="true" /> {t('paramAsk')}</span>
        <input className={inputCls} value={request} maxLength={1000} placeholder={t('paramPlaceholder')}
          onChange={(e) => setRequest(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && request.trim() && !busy) { e.preventDefault(); void ask(); } }} />
      </label>
      <div className="mt-2 flex flex-wrap items-center gap-2">
        <Button size="sm" variant="primary" disabled={!request.trim() || busy} onClick={() => void ask()}>{busy ? t('working') : t('paramPropose')}</Button>
        {busy && <Spinner />}
        <span className="ml-auto text-xs text-ink-soft">{t('noRows')}</span>
      </div>
      {error != null && <div className="mt-2"><ErrorBox error={error} /></div>}
      {answer?.action === 'ask' && (
        <p role="status" className="mt-2 text-sm"><b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('asks')}</b>{answer.question}</p>
      )}
      {proposal && (
        <div role="status" className="mt-2 text-sm">
          <b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('paramProposal')}</b>
          <ul aria-label={t('paramProposal')} className="m-0 mt-1 flex list-none flex-col gap-1 p-0">
            {proposal.parameters.map((p) => (
              <li key={p.name} className="rounded-md border border-line bg-surface px-2 py-1">
                <span className="font-medium">{p.label}</span> <code className="text-xs text-ink-soft">{p.name}</code>
                <div className="text-xs text-ink-soft">{describe(p)}</div>
              </li>
            ))}
          </ul>
          {proposal.explanation && <p className="mb-0 mt-1">{proposal.explanation}</p>}
          {notes.map((n, i) => <p key={i} className="mb-0 mt-1 text-xs text-accent-strong">{noteText(n)}</p>)}
          {proposal.action === 'unchecked'
            ? <p role="alert" className="mb-0 mt-1 text-danger">{t('paramUnchecked', { errors: proposal.errors.join('; ') })}</p>
            : clash.length
              ? <p role="alert" className="mb-0 mt-1 text-danger">{t('paramClash', { names: clash.join(', ') })}</p>
              : <div className="mt-2 flex items-center gap-2">
                  <Button size="sm" variant="primary" onClick={() => { onAdd(proposal.parameters); setAnswer(null); setRequest(''); }}>{t('paramAdd')}</Button>
                  <span className="text-xs text-ink-soft">{t('paramAddHint')}</span>
                </div>}
        </div>
      )}
    </section>
  );
}
