/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Sparkles } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Button, ErrorBox, Modal, Spinner, Toggle, cx, inputCls, toast } from '@studio/common/components/ui';
import { metaApi } from '@studio/common/lib/api';
import type { MetaModel, ModelRef, ReportSpec } from '@studio/common/lib/types';
import { assistantTexts as t, en } from '../i18n/assistant';
import { assistantApi, type ScheduledSummaries } from './assistantApi';
import { fieldOf, previousOfDraft, previousOfSpec, specFromDraft, type DraftRef, type ReportDraft } from './assistantDraft';

/**
 * The report assistant (CWBA-1007). The author describes a report; the server drafts it from the names of the data the
 * author may see, and the draft is shown here to read. Nothing is created or changed until the author chooses Create
 * (New report) or Apply (Quick), and an applied draft is one undo step.
 */

/** Whether to offer the assistant; nothing is shown while it's unknown, off, or the server is older. */
export function useAssistantStatus(enabled = true) {
  return useQuery({ queryKey: ['assistantStatus'], queryFn: () => assistantApi.status().catch(() => null), enabled, staleTime: 60_000 });
}

/** A ready draft: Quick's settings for it, on this model. */
export interface Drafted { spec: ReportSpec; model: MetaModel; draft: ReportDraft }

/** The draft in words, for the author to read before Create or Apply. */
export function DraftSummary({ draft, model }: { draft: ReportDraft; model: MetaModel }) {
  const name = (r: DraftRef) => fieldOf(model, r)?.name ?? r.id;
  const agg = (a: string) => (a in en.aggregations ? t(`aggregations.${a}` as 'aggregations.SUM') : '');
  const rows: [string, string[]][] = [
    [t('data'), [model.name]],
    [t('title'), [draft.title]],
    [t('groups'), draft.groups.map((g) => (g.totals ? t('withSubtotals', { name: name(g) }) : name(g)))],
    [t('columns'), draft.columns.map((c) => {
      const label = agg(c.aggregation) ? t('columnWith', { name: name(c), aggregation: agg(c.aggregation) }) : name(c);
      return c.sort ? t('sorted', { name: label, direction: t(c.sort === 'DESC' ? 'descending' : 'ascending') }) : label;
    })],
    [t('filters'), draft.filters.map((f) => t('filter', { name: name(f), op: t(`ops.${f.op}` as 'ops.EQUAL'), values: f.values.join(', ') }).trim())],
    [t('totals'), [!draft.detailRows ? t('totalsOnly') : '', draft.grandTotal ? t('grandTotal') : t('noGrandTotal')].filter(Boolean)],
    [t('page'), draft.page ? [t('pageValue', { size: draft.page.size, orientation: t(draft.page.orientation) })] : []],
    [t('chart'), draft.chart ? [t('chartValue', { type: t(`chartTypes.${draft.chart.type}` as 'chartTypes.bar'), measures: draft.chart.measures.map(name).join(', '), category: name(draft.chart.category) })] : []],
  ];
  return (
    <section aria-label={t('heading')} className="mt-3 rounded-lg border border-line bg-sunken/40 p-3 text-sm">
      <h3 className="m-0 mb-2 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('heading')}</h3>
      <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1">
        {rows.map(([label, values]) => (
          <div key={label} className="contents">
            <dt className="text-ink-soft">{label}</dt>
            <dd className="m-0">{values.length ? values.join('; ') : <span className="text-ink-faint">{t('none')}</span>}</dd>
          </div>
        ))}
        {draft.notes && <div className="contents"><dt className="text-ink-soft">{t('left')}</dt><dd className="m-0">{draft.notes}</dd></div>}
      </dl>
    </section>
  );
}

/**
 * The description box and its answer: a draft (shown as a summary) or the assistant's question. `base` is the open
 * report in Quick, which a draft changes; `data` the data chosen, or null to let the assistant pick.
 */
export function AssistantComposer({ data, base, label, placeholder, onDraft }: {
  data: Pick<ModelRef, 'domain' | 'model'> | null; base?: ReportSpec; label: string; placeholder: string;
  onDraft: (d: Drafted | null) => void;
}) {
  const queries = useQueryClient();
  const [request, setRequest] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [question, setQuestion] = useState<string | null>(null);
  const [drafted, setDrafted] = useState<Drafted | null>(null);
  const abort = useRef<AbortController | null>(null);
  useEffect(() => () => abort.current?.abort(), []);
  // other data means another draft
  const key = data ? `${data.domain}|${data.model}` : '';
  const lastKey = useRef(key);
  useEffect(() => {
    if (lastKey.current === key) return;
    lastKey.current = key;
    setDrafted(null);
    setQuestion(null);
    onDraft(null);
  }, [key, onDraft]);

  const ask = async () => {
    abort.current?.abort();
    const ctl = new AbortController();
    abort.current = ctl;
    setBusy(true);
    setError(null);
    setQuestion(null);
    try {
      // a draft shown is what "Change the draft" changes; in Quick, the open report is
      const previous = drafted ? previousOfDraft(drafted.draft) : base ? previousOfSpec(base) : undefined;
      const r = await assistantApi.draft(request.trim(), data ?? (base ? { domain: base.domain, model: base.model } : null), previous, ctl.signal);
      if (ctl.signal.aborted) return;
      if (r.answer.action === 'ask') {
        setQuestion(r.answer.question);
        return;
      }
      const on = r.data ?? data ?? { domain: base!.domain, model: base!.model };
      const model = await queries.fetchQuery({ queryKey: ['metaModel', on.domain, on.model], queryFn: () => metaApi.model(on.domain, on.model), staleTime: 600_000 });
      const d: Drafted = { spec: specFromDraft(r.answer, model, base), model, draft: r.answer };
      setDrafted(d);
      onDraft(d);
    } catch (e) {
      if (!ctl.signal.aborted) setError(e);
    } finally {
      if (abort.current === ctl) setBusy(false);
    }
  };
  const discard = () => {
    setDrafted(null);
    setQuestion(null);
    setRequest('');
    onDraft(null);
  };
  return (
    <div>
      <label className="block">
        <span className="mb-1 block text-xs font-semibold uppercase tracking-wide text-ink-soft">{label}</span>
        <textarea className={cx(inputCls, 'h-20 resize-y py-1.5')} value={request} maxLength={1000} placeholder={placeholder}
          onChange={(e) => setRequest(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter' && (e.metaKey || e.ctrlKey) && request.trim() && !busy) void ask(); }} />
      </label>
      <div className="mt-2 flex items-center gap-2">
        <Button size="sm" variant={drafted ? 'ghost' : 'primary'} disabled={!request.trim() || busy} onClick={() => void ask()}>
          <Sparkles size={14} /> {busy ? t('drafting') : drafted ? t('again') : t('draft')}
        </Button>
        {(drafted || question) && <Button size="sm" variant="ghost" onClick={discard}>{t('discard')}</Button>}
        {busy && <Spinner />}
        <span className="ml-auto text-xs text-ink-soft">{t('noRows')}</span>
      </div>
      {error != null && <div className="mt-2"><ErrorBox error={error} /></div>}
      {question && (
        <p role="status" className="mt-3 rounded-lg border border-line bg-accent-soft/30 p-3 text-sm">
          <b className="block text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('asks')}</b>{question}
        </p>
      )}
      {drafted && <DraftSummary draft={drafted.draft} model={drafted.model} />}
    </div>
  );
}

/** Quick: change the open report from a description. Apply hands the whole change over at once: one undo step. */
export function AssistantQuickDialog({ open, spec, onClose, onApply }: { open: boolean; spec: ReportSpec; onClose: () => void; onApply: (next: ReportSpec) => void }) {
  const [drafted, setDrafted] = useState<Drafted | null>(null);
  const close = () => { setDrafted(null); onClose(); };
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) close(); }} title={t('quickTitle')} width={600}
      footer={<>
        <span className="mr-auto text-xs text-ink-soft">{t('applyHint')}</span>
        <Button variant="ghost" onClick={close}>{t('close')}</Button>
        <Button variant="primary" disabled={!drafted} onClick={() => { if (drafted) { onApply(drafted.spec); close(); } }}>{t('apply')}</Button>
      </>}>
      {open && <AssistantComposer data={null} base={spec} label={t('quickDescribe')} placeholder={t('quickPlaceholder')} onDraft={setDrafted} />}
    </Modal>
  );
}

/** Administrators: the on/off switch, the shared provider it uses, and the recent requests. */
export function AssistantSettingsDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const queries = useQueryClient();
  const settings = useQuery({ queryKey: ['assistantSettings'], queryFn: assistantApi.settings, enabled: open });
  const [offset, setOffset] = useState(0);
  const [user, setUser] = useState('');
  const [filter, setFilter] = useState('');
  useEffect(() => { const id = setTimeout(() => { setFilter(user.trim()); setOffset(0); }, 300); return () => clearTimeout(id); }, [user]);
  const audit = useQuery({ queryKey: ['assistantAudit', offset, filter], queryFn: () => assistantApi.audit(offset, filter), enabled: open });
  const [saving, setSaving] = useState(false);
  const turn = async (on: boolean) => {
    setSaving(true);
    try {
      queries.setQueryData(['assistantSettings'], await assistantApi.turn(on));
      void queries.invalidateQueries({ queryKey: ['assistantStatus'] });
      toast(on ? t('turnedOn') : t('turnedOff'));
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setSaving(false);
    }
  };
  const s = settings.data;
  const when = (at: number) => new Date(at).toLocaleString();
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('settings')} width={760}
      footer={<Button variant="ghost" onClick={onClose}>{t('close')}</Button>}>
      {settings.isLoading && <Spinner />}
      {settings.error != null && <ErrorBox error={settings.error} />}
      {s && (
        <>
          <div className={cx(saving && 'opacity-60')}><Toggle checked={s.enabled} onChange={(on) => { if (!saving) void turn(on); }} label={t('turnOn')} /></div>
          <p className="mt-1 text-xs text-ink-soft">{t('turnOnHelp')}</p>
          <p className="mt-2 text-sm">{s.provider?.ready ? t('provider', { name: [s.provider.label ?? s.provider.provider, s.provider.model].filter(Boolean).join(', ') }) : t('noProvider')}</p>
        </>
      )}
      <ScheduledSummariesSection open={open} />
      <h3 className="mb-1 mt-4 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('audit')}</h3>
      <input className={cx(inputCls, 'mb-2 max-w-xs')} aria-label={t('auditFilter')} placeholder={t('auditFilter')} value={user} maxLength={200} onChange={(e) => setUser(e.target.value)} />
      {audit.error != null && <ErrorBox error={audit.error} />}
      {audit.data && (audit.data.entries.length === 0 ? <p className="text-sm text-ink-soft">{t('auditEmpty')}</p> : (
        <div className="max-h-72 overflow-auto">
          <table className="w-full text-left text-xs">
            <thead><tr className="text-ink-soft">
              <th className="py-1 pr-2 font-medium">{t('auditWhen')}</th><th className="pr-2 font-medium">{t('auditUser')}</th><th className="pr-2 font-medium">{t('auditData')}</th>
              <th className="pr-2 font-medium">{t('auditRequest')}</th><th className="pr-2 font-medium">{t('auditOutcome')}</th><th className="font-medium">{t('auditCost')}</th>
            </tr></thead>
            <tbody>
              {audit.data.entries.map((e, i) => (
                <tr key={`${e.at}-${i}`} className="border-t border-line align-top">
                  <td className="whitespace-nowrap py-1 pr-2">{when(e.at)}</td>
                  <td className="pr-2">{e.user}</td>
                  <td className="pr-2">{e.data}</td>
                  <td className="pr-2">{e.request}</td>
                  <td className="pr-2" title={e.detail ?? undefined}>{e.outcome in en.outcomes ? t(`outcomes.${e.outcome}` as 'outcomes.draft') : e.outcome}</td>
                  <td className="whitespace-nowrap">{e.calls}, {e.inputTokens}/{e.outputTokens}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ))}
      {audit.data && (
        <div className="mt-2 flex items-center gap-2 text-xs text-ink-soft">
          <Button size="sm" variant="ghost" disabled={offset === 0} onClick={() => setOffset((o) => Math.max(0, o - 50))}>{t('newer')}</Button>
          <Button size="sm" variant="ghost" disabled={offset + 50 >= audit.data.matching} onClick={() => setOffset((o) => o + 50)}>{t('older')}</Button>
          <span className="ml-auto">{t('auditKept', { count: audit.data.kept })}</span>
        </div>
      )}
    </Modal>
  );
}

/**
 * CWBA-1011: administrators tick the Quick report schedules that get a summary of their totals, and the server's daily
 * limit. Owner and report come from the scheduler on the server; a changed schedule drops off the list there.
 */
function ScheduledSummariesSection({ open }: { open: boolean }) {
  const queries = useQueryClient();
  const loaded = useQuery({ queryKey: ['assistantSummaries'], queryFn: assistantApi.summaries, enabled: open });
  const [draft, setDraft] = useState<ScheduledSummaries | null>(null);
  const [cap, setCap] = useState('');
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    if (loaded.data) {
      setDraft(loaded.data);
      setCap(String(loaded.data.dailyCap));
    }
  }, [loaded.data]);
  const set = (lineage: string, change: { summary?: boolean; groupNames?: boolean }) =>
    setDraft((d) => d && {
      ...d,
      schedules: d.schedules.map((r) => {
        if (r.lineage !== lineage) return r;
        const next = { ...r, ...change };
        return next.summary ? next : { ...next, groupNames: false };
      }),
    });
  const capValue = /^\d{1,5}$/.test(cap.trim()) ? Number(cap.trim()) : NaN;
  const save = async () => {
    if (!draft || Number.isNaN(capValue)) return;
    setSaving(true);
    try {
      const saved = await assistantApi.saveSummaries(capValue, draft.schedules.filter((r) => r.summary).map((r) => ({ lineage: r.lineage, groupNames: r.groupNames })));
      queries.setQueryData(['assistantSummaries'], saved);
      toast(t('summariesSaved'));
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setSaving(false);
    }
  };
  return (
    <section aria-labelledby="assistant-summaries">
      <h3 id="assistant-summaries" className="mb-1 mt-4 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('summaries')}</h3>
      <p className="mb-2 text-xs text-ink-soft">{t('summariesHelp')}</p>
      {loaded.isLoading && <Spinner />}
      {loaded.error != null && <ErrorBox error={loaded.error} />}
      {draft && (
        <>
          <label className="mb-2 flex items-center gap-2 text-sm">
            {t('summariesCap')}
            <input className={cx(inputCls, 'w-24')} inputMode="numeric" value={cap} maxLength={5} aria-invalid={Number.isNaN(capValue)}
              onChange={(e) => setCap(e.target.value)} />
            <span className="text-xs text-ink-soft">{t('summariesUsed', { count: draft.usedToday })}</span>
          </label>
          {draft.schedules.length === 0 ? <p className="text-sm text-ink-soft">{t('summariesEmpty')}</p> : (
            <div className="max-h-56 overflow-auto">
              <table className="w-full text-left text-xs">
                <thead><tr className="text-ink-soft">
                  <th className="py-1 pr-2 font-medium">{t('summarySchedule')}</th><th className="pr-2 font-medium">{t('summaryOwner')}</th>
                  <th className="pr-2 font-medium">{t('summaryReport')}</th><th className="pr-2 font-medium">{t('summaryOn')}</th>
                  <th className="font-medium" title={t('summaryGroupsHint')}>{t('summaryGroups')}</th>
                </tr></thead>
                <tbody>
                  {draft.schedules.map((r) => (
                    <tr key={r.lineage} className="border-t border-line align-top">
                      <td className="py-1 pr-2">{r.name}</td>
                      <td className="pr-2">{r.owner}</td>
                      <td className="break-all pr-2">{r.path}</td>
                      <td className="pr-2">
                        <input type="checkbox" checked={r.summary} aria-label={`${t('summaryOn')}: ${r.name}`} onChange={(e) => set(r.lineage, { summary: e.target.checked })} />
                      </td>
                      <td>
                        <input type="checkbox" checked={r.groupNames} disabled={!r.summary} title={t('summaryGroupsHint')}
                          aria-label={`${t('summaryGroups')}: ${r.name}`} onChange={(e) => set(r.lineage, { groupNames: e.target.checked })} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <p className="mt-1 text-xs text-ink-soft">{t('summaryGroupsHint')}</p>
          <div className="mt-2"><Button size="sm" disabled={saving || Number.isNaN(capValue)} onClick={() => void save()}>{t('summariesSave')}</Button></div>
        </>
      )}
    </section>
  );
}
