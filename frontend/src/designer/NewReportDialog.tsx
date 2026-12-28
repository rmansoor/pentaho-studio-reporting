/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { FileText, LayoutTemplate, Palette, Sparkles, Table2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { DataPicker } from '@studio/common/components/DataPicker';
import { Button, ErrorBox, Modal, Spinner, cx } from '@studio/common/components/ui';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import { useCanCreateContent } from '@studio/common/lib/permissions';
import type { DataChoice } from '@studio/common/lib/dataPicker';
import type { MetaColumn, ModelRef, ReportSource } from '@studio/common/lib/types';
import { newReport } from '@studio/common/report/reportModel';
import { columnOf, sourceModel } from '../report/columns';
import { SourceDialog } from '../report/SourceDialog';
import { readableModel } from '../report/newOnModel';
import { designerApi, type DataSource } from './designerApi';
import { startMqlSource } from './dataSources';
import { quickApi } from './quickApi';
import { elementsTexts as tx } from '../i18n/elements';
import { assistantTexts as ta } from '../i18n/assistant';
import { AssistantComposer, useAssistantStatus, type Drafted } from './ReportAssistant';

type Kind = 'quick' | 'blank' | 'template' | 'describe';
type Data = { model: ModelRef } | { source: ReportSource } | null;

/**
 * New › Report (CWBA-383, screen 1b): how to start, and on which data. "Quick report" makes the .prpt from Quick's
 * settings on the server, so it opens in Quick; "Blank canvas" is today's new report, with a Metadata source when a
 * model is chosen. Either can switch modes later. "From a template" (RD-12.1) starts from one of Report Designer's
 * templates or a template in the repository's templates folder. "Describe it" (CWBA-1007) asks the report assistant for a
 * Quick report from a description, shown as a summary; Create makes it, as Quick report would.
 */
export function NewReportDialog({ open, onClose, onCreated, wanted = null }: {
  open: boolean; onClose: () => void; onCreated: (path: string, data?: { source: DataSource; model: string }) => void;
  /** The model the address asks for (a link to a new report on a model, CWBA-386); chosen when the user may read it. */
  wanted?: { domain: string; model: string } | null;
}) {
  const on = useQuery({ queryKey: ['quickEnabled'], queryFn: () => quickApi.enabled().then((r) => r.enabled, () => false), enabled: open, staleTime: Infinity });
  const models = useQuery({ queryKey: ['metaModels'], queryFn: metaApi.models, enabled: open });
  const sources = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: open });
  const assistant = useAssistantStatus(open);
  const [drafted, setDrafted] = useState<Drafted | null>(null);
  const [kind, setKind] = useState<Kind | null>(null);
  const [template, setTemplate] = useState<string | null>(null);
  const templates = useQuery({ queryKey: ['designerTemplates'], queryFn: designerApi.templates, enabled: open && kind === 'template' });
  const [data, setData] = useState<Data>(null);
  const [queryOpen, setQueryOpen] = useState(false);
  const chosen = kind ?? (on.data ? 'quick' : 'blank');
  // a Quick report is made with its first fields: the server makes no report without columns
  const model = useQuery({
    queryKey: ['metaModel', data && 'model' in data ? data.model.domain : '', data && 'model' in data ? data.model.model : ''],
    queryFn: () => metaApi.model((data as { model: ModelRef }).model.domain, (data as { model: ModelRef }).model.model),
    enabled: open && chosen === 'quick' && !!data && 'model' in data, staleTime: 600_000,
  });
  const fields: MetaColumn[] = !data ? [] : 'source' in data ? sourceModel(data.source).categories[0].columns : model.data?.categories.flatMap((c) => c.columns) ?? [];
  const [picked, setPicked] = useState<string[]>([]);
  const pick = (d: Data) => { setData(d); setPicked([]); };
  // what the data picker shows as selected: the dataset or table chosen there, or the model chosen otherwise
  const [choice, setChoice] = useState<DataChoice | null>(null);
  const dataChoice: DataChoice | null = !data || !('model' in data) ? null
    : choice && (choice.kind === 'model' ? choice.model : choice.kind === 'dataset' ? choice.model : undefined) === data.model ? choice : { kind: 'model', model: data.model };
  const [usedWanted, setUsedWanted] = useState(false);
  // CWBA-961: without Create Content no report can be made (even a blank one is a draft file): say so before anything is
  // chosen, and show a refused Create in the dialog, as a refused first Save is, until the next change
  const noCreate = useCanCreateContent() === false;
  const [refused, setRefused] = useState<string | null>(null);
  useEffect(() => setRefused(null), [kind, data, picked, template, drafted]);
  const unavailable = !!wanted && !!models.data && !readableModel(wanted, models.data);
  useEffect(() => {
    if (!open || usedWanted || !wanted || !models.data) return;
    setUsedWanted(true);
    const m = readableModel(wanted, models.data);
    if (m) pick({ model: m });
  }, [open, usedWanted, wanted, models.data]);
  const ready = chosen === 'blank' || (chosen === 'template' ? !!template : chosen === 'describe' ? !!drafted : !!data && picked.length > 0);
  // CWBA-963: Quick's field step sits under the data list, out of sight once there are a dozen tables; bring it into
  // view when the data is chosen, and say next to Create what it still needs
  const fieldsRef = useRef<HTMLDivElement>(null);
  const hasFields = fields.length > 0;
  useEffect(() => {
    if (chosen === 'quick' && data && hasFields) fieldsRef.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  }, [chosen, data, hasFields]);
  const needs = chosen === 'describe' ? (drafted ? '' : ta('createHint')) : chosen !== 'quick' || ready ? '' : !data ? tx('newReport.needData') : tx('newReport.needField');
  const title = chosen === 'template' ? templates.data?.templates.find((t) => t.id === template)?.name ?? '' : data && 'model' in data ? data.model.name : data ? tx('newReport.query') : '';
  const done = () => { setRefused(null); setData(null); setPicked([]); setKind(null); setTemplate(null); setDrafted(null); onClose(); };
  // CWBA-832: a new report opens straight away as the author's unsaved draft; its first Save asks for a name and a folder
  const [creating, setCreating] = useState(false);
  const create = async () => {
    const name = title || tx('newReport.title');
    setCreating(true);
    try {
      if (chosen === 'describe' && drafted) {
        // the draft the author read, made as Quick makes a report: nothing was created before this
        const r = await quickApi.create(null, drafted.spec);
        onCreated(r.path);
      } else if (chosen === 'template' && template) {
        const r = await designerApi.draft(name, template);
        onCreated(r.path);
      } else if (chosen === 'quick' && data) {
        const settings = 'model' in data ? newReport(data.model.domain, data.model.model, data.model.name) : { ...newReport('', '', 'Query'), source: data.source };
        const columns = picked.map((id) => columnOf(fields.find((f) => f.id === id)!));
        const r = await quickApi.create(null, { ...settings, title: name, columns });
        onCreated(r.path);
      } else {
        const r = await designerApi.draft(name);
        onCreated(r.path, data && 'model' in data ? { source: startMqlSource(data.model.domain), model: `${data.model.domain}/${data.model.model}` } : undefined);
      }
      done();
    } catch (e) {
      setRefused((e as Error).message || tx('newReport.notCreated'));
    } finally {
      setCreating(false);
    }
  };
  const option = (k: Kind, icon: React.ReactNode, name: string, text: string, off?: string) => (
    <button type="button" role="radio" aria-checked={chosen === k} disabled={!!off} title={off} onClick={() => { setKind(k); if (k === 'blank' && data && 'source' in data) pick(null); }}
      className={cx('flex flex-1 items-start gap-3 rounded-xl border p-4 text-left', chosen === k ? 'border-accent bg-accent-soft/40' : 'border-line bg-surface hover:border-accent', off && 'cursor-not-allowed opacity-50')}>
      <span className="mt-0.5 shrink-0 text-accent">{icon}</span>
      <span><b className="block text-sm">{name}</b><span className="block text-xs text-ink-soft">{off ?? text}</span></span>
    </button>
  );
  return (
    <>
      <Modal open={open && !queryOpen} onOpenChange={(o) => { if (!o) done(); }} title={tx('newReport.title')} description={tx('newReport.description')} width={640}
        footer={<>{refused
          ? <span role="alert" className="mr-auto text-xs text-danger">{refused}</span>
          : <span data-testid="create-hint" aria-live="polite" className="mr-auto text-xs text-ink-soft">{noCreate ? tx('newReport.needsCreate') : needs}</span>}
          <Button variant="ghost" onClick={done}>{tx('newReport.cancel')}</Button><Button variant="primary" disabled={!ready || creating || noCreate} title={noCreate ? tx('newReport.needsCreate') : undefined} onClick={() => void create()}>{tx('newReport.create')}</Button></>}>
        {noCreate && <p role="note" className="mb-3 rounded-md border border-line bg-accent-soft/40 px-3 py-2 text-sm text-fg">{tx('newReport.needsCreate')}</p>}
        <div role="radiogroup" aria-label={tx('newReport.howToStart')} className="flex gap-3">
          {option('quick', <Table2 size={20} />, tx('newReport.quick'), tx('newReport.quickText'), on.data === false ? tx('newReport.quickOff') : undefined)}
          {option('blank', <LayoutTemplate size={20} />, tx('newReport.blank'), tx('newReport.blankText'))}
          {option('template', <Palette size={20} />, tx('newReport.template'), tx('newReport.templateText'))}
          {assistant.data?.available && option('describe', <Sparkles size={20} />, ta('option'), ta('optionText'))}
        </div>
        {chosen === 'template' ? (
          <>
            <div className="mt-4 text-xs font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.templateHeading')}</div>
            {templates.isLoading && <Spinner label={tx('newReport.loadingTemplates')} />}
            {templates.error && <ErrorBox error={templates.error} />}
            <div role="listbox" aria-label={tx('newReport.templateHeading')} className="mt-1 grid max-h-64 gap-1 overflow-auto sm:grid-cols-2">
              {templates.data?.templates.map((t) => (
                <button key={t.id} type="button" role="option" aria-selected={template === t.id} onClick={() => setTemplate(t.id)}
                  className={cx('flex items-center gap-2 rounded-md border px-3 py-2 text-left text-sm', template === t.id ? 'border-accent bg-accent-soft/40' : 'border-line')}>
                  <Palette size={16} className="shrink-0 text-accent" /><span className="min-w-0"><span className="block truncate">{t.name}</span><span className="block truncate text-xs text-ink-soft">{t.shipped ? tx('newReport.shipped') : templates.data?.folder}</span></span>
                </button>
              ))}
            </div>
            <p className="mt-2 text-xs text-ink-soft">{tx('newReport.templateNote')}</p>
          </>
        ) : <>
        <div className="mt-4 text-xs font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.data')}</div>
        {unavailable && <p role="alert" className="mt-1 text-sm text-[#7a5300]">{tx('newReport.unavailable', { model: wanted?.model, domain: wanted?.domain })}</p>}
        {chosen === 'blank' && (
          <button type="button" aria-pressed={data === null} onClick={() => pick(null)} className={cx('mt-1 flex w-full items-center gap-2 rounded-md border px-3 py-2 text-left text-sm', data === null ? 'border-accent bg-accent-soft/40' : 'border-line')}>
            <FileText size={16} className="text-ink-soft" /> {tx('newReport.noData')}
          </button>
        )}
        {/* the data picker every Studio tool shares (CWBA-830): tables, and the datasets that publish one */}
        <div className="mt-1">
          <DataPicker open={open} onClose={() => {}} kinds={['dataset', 'model']} title={tx('newReport.data')} preview={false} value={dataChoice} onSelect={(c) => {
            const m = c.kind === 'model' ? c.model : c.kind === 'dataset' ? c.model : undefined;
            if (m) { setChoice(c); pick({ model: m }); }
          }} />
        </div>
        {chosen === 'quick' && sources.data?.author && (
          <div className="mt-2 flex items-center gap-2 text-sm">
            <Button size="sm" variant="ghost" onClick={() => setQueryOpen(true)}>{tx('newReport.onQuery')}</Button>
            {data && 'source' in data && <span className="text-ink-soft">{tx('newReport.queryChosen')}</span>}
          </div>
        )}
        {chosen === 'quick' && data && (
          <>
            <div className="mt-4 text-xs font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.fields')}</div>
            {model.isLoading && <Spinner label={tx('newReport.loadingFields')} />}
            {model.error && <ErrorBox error={model.error} />}
            <div ref={fieldsRef} role="group" aria-label={tx('newReport.fields')} className="mt-1 grid max-h-48 gap-x-4 overflow-auto sm:grid-cols-2">
              {fields.map((f) => (
                <label key={f.id} className="flex items-center gap-2 py-0.5 text-sm">
                  <input type="checkbox" checked={picked.includes(f.id)} onChange={(e) => setPicked((p) => (e.target.checked ? [...p, f.id] : p.filter((x) => x !== f.id)))} />
                  <span className="truncate">{f.name}</span>
                </label>
              ))}
            </div>
            {fields.length > 0 && picked.length === 0 && <p className="mt-1 text-xs text-ink-soft">{tx('newReport.chooseFields')}</p>}
          </>
        )}
        {chosen === 'blank' && <p className="mt-2 text-xs text-ink-soft">{tx('newReport.blankNote')}</p>}
        {chosen === 'describe' && (
          <div className="mt-4">
            <p className="mb-2 text-xs text-ink-soft">{ta('dataOptional')}</p>
            <AssistantComposer data={data && 'model' in data ? data.model : null} label={ta('describe')} placeholder={ta('placeholder')} onDraft={setDrafted} />
          </div>
        )}
        </>}
      </Modal>
      <SourceDialog open={queryOpen} onClose={() => setQueryOpen(false)} source={null} onSave={(source) => { setQueryOpen(false); pick({ source }); }} />
    </>
  );
}
