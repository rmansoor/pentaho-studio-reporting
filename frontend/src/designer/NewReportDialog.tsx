import { useQuery } from '@tanstack/react-query';
import { Database, FileText, LayoutTemplate, Palette, Table2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, ErrorBox, Modal, Spinner, cx, toast } from '@studio/common/components/ui';
import { metaApi, sourcesApi } from '@studio/common/lib/api';
import type { MetaColumn, ModelRef, ReportSource } from '@studio/common/lib/types';
import { newReport } from '@studio/common/report/reportModel';
import { columnOf, sourceModel } from '../report/columns';
import { SourceDialog } from '../report/SourceDialog';
import { readableModel } from '../report/newOnModel';
import { designerApi, type DataSource } from './designerApi';
import { startMqlSource } from './dataSources';
import { quickApi } from './quickApi';
import { elementsTexts as tx } from '../i18n/elements';

type Kind = 'quick' | 'blank' | 'template';
type Data = { model: ModelRef } | { source: ReportSource } | null;

/**
 * New › Report (CWBA-383, screen 1b): how to start, and on which data. "Quick report" makes the .prpt from Quick's
 * settings on the server, so it opens in Quick; "Blank canvas" is today's new report, with a Metadata source when a
 * model is chosen. Either can switch modes later. "From a template" (RD-12.1) starts from one of Report Designer's
 * templates or a template in the repository's templates folder.
 */
export function NewReportDialog({ open, onClose, onCreated, wanted = null }: {
  open: boolean; onClose: () => void; onCreated: (path: string, data?: { source: DataSource; model: string }) => void;
  /** The model the address asks for (a link to a new report on a model, CWBA-386); chosen when the user may read it. */
  wanted?: { domain: string; model: string } | null;
}) {
  const on = useQuery({ queryKey: ['quickEnabled'], queryFn: () => quickApi.enabled().then((r) => r.enabled, () => false), enabled: open, staleTime: Infinity });
  const models = useQuery({ queryKey: ['metaModels'], queryFn: metaApi.models, enabled: open });
  const sources = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, enabled: open });
  const [kind, setKind] = useState<Kind | null>(null);
  const [template, setTemplate] = useState<string | null>(null);
  const templates = useQuery({ queryKey: ['designerTemplates'], queryFn: designerApi.templates, enabled: open && kind === 'template' });
  const [data, setData] = useState<Data>(null);
  const [queryOpen, setQueryOpen] = useState(false);
  const [naming, setNaming] = useState(false);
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
  const [usedWanted, setUsedWanted] = useState(false);
  const unavailable = !!wanted && !!models.data && !readableModel(wanted, models.data);
  useEffect(() => {
    if (!open || usedWanted || !wanted || !models.data) return;
    setUsedWanted(true);
    const m = readableModel(wanted, models.data);
    if (m) pick({ model: m });
  }, [open, usedWanted, wanted, models.data]);
  const ready = chosen === 'blank' || (chosen === 'template' ? !!template : !!data && picked.length > 0);
  const title = chosen === 'template' ? templates.data?.templates.find((t) => t.id === template)?.name ?? '' : data && 'model' in data ? data.model.name : data ? tx('newReport.query') : '';
  const done = () => { setNaming(false); setData(null); setPicked([]); setKind(null); setTemplate(null); onClose(); };
  const create = async (path: string) => {
    setNaming(false);
    try {
      if (chosen === 'template' && template) {
        const r = await designerApi.create(path, template);
        onCreated(r.path);
      } else if (chosen === 'quick' && data) {
        const name = path.split('/').pop()!.replace(/\.prpt$/i, '');
        const settings = 'model' in data ? newReport(data.model.domain, data.model.model, data.model.name) : { ...newReport('', '', 'Query'), source: data.source };
        const columns = picked.map((id) => columnOf(fields.find((f) => f.id === id)!));
        const r = await quickApi.create(path, { ...settings, title: name, columns });
        onCreated(r.path);
      } else {
        const r = await designerApi.create(path);
        onCreated(r.path, data && 'model' in data ? { source: startMqlSource(data.model.domain), model: `${data.model.domain}/${data.model.model}` } : undefined);
      }
      done();
    } catch (e) {
      toast((e as Error).message, 'error');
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
      <Modal open={open && !naming && !queryOpen} onOpenChange={(o) => { if (!o) done(); }} title={tx('newReport.title')} description={tx('newReport.description')} width={640}
        footer={<><Button variant="ghost" onClick={done}>{tx('newReport.cancel')}</Button><Button variant="primary" disabled={!ready} onClick={() => setNaming(true)}>{tx('newReport.create')}</Button></>}>
        <div role="radiogroup" aria-label={tx('newReport.howToStart')} className="flex gap-3">
          {option('quick', <Table2 size={20} />, tx('newReport.quick'), tx('newReport.quickText'), on.data === false ? tx('newReport.quickOff') : undefined)}
          {option('blank', <LayoutTemplate size={20} />, tx('newReport.blank'), tx('newReport.blankText'))}
          {option('template', <Palette size={20} />, tx('newReport.template'), tx('newReport.templateText'))}
        </div>
        {chosen === 'template' ? (
          <>
            <div className="mt-4 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.templateHeading')}</div>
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
        <div className="mt-4 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.data')}</div>
        {unavailable && <p role="alert" className="mt-1 text-sm text-[#7a5300]">{tx('newReport.unavailable', { model: wanted?.model, domain: wanted?.domain })}</p>}
        <div role="listbox" aria-label={tx('newReport.data')} className="mt-1 grid max-h-64 gap-1 overflow-auto sm:grid-cols-2">
          {chosen === 'blank' && (
            <button type="button" role="option" aria-selected={data === null} onClick={() => pick(null)} className={cx('flex items-center gap-2 rounded-md border px-3 py-2 text-left text-sm', data === null ? 'border-accent bg-accent-soft/40' : 'border-line')}>
              <FileText size={16} className="text-ink-soft" /> {tx('newReport.noData')}
            </button>
          )}
          {models.isLoading && <Spinner label={tx('newReport.loadingModels')} />}
          {models.error && <ErrorBox error={models.error} />}
          {models.data?.map((m) => {
            const sel = !!data && 'model' in data && data.model.domain === m.domain && data.model.model === m.model;
            return (
              <button key={`${m.domain}/${m.model}`} type="button" role="option" aria-selected={sel} onClick={() => pick({ model: m })}
                className={cx('flex items-center gap-2 rounded-md border px-3 py-2 text-left text-sm', sel ? 'border-accent bg-accent-soft/40' : 'border-line')}>
                <Database size={16} className="shrink-0 text-ok" /><span className="min-w-0"><span className="block truncate">{m.name}</span><span className="block truncate text-xs text-ink-soft">{m.description || m.domain}</span></span>
              </button>
            );
          })}
        </div>
        {chosen === 'quick' && sources.data?.author && (
          <div className="mt-2 flex items-center gap-2 text-sm">
            <Button size="sm" variant="ghost" onClick={() => setQueryOpen(true)}>{tx('newReport.onQuery')}</Button>
            {data && 'source' in data && <span className="text-ink-soft">{tx('newReport.queryChosen')}</span>}
          </div>
        )}
        {chosen === 'quick' && data && (
          <>
            <div className="mt-4 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{tx('newReport.fields')}</div>
            {model.isLoading && <Spinner label={tx('newReport.loadingFields')} />}
            {model.error && <ErrorBox error={model.error} />}
            <div role="group" aria-label={tx('newReport.fields')} className="mt-1 grid max-h-48 gap-x-4 overflow-auto sm:grid-cols-2">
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
        </>}
      </Modal>
      <SourceDialog open={queryOpen} onClose={() => setQueryOpen(false)} source={null} onSave={(source) => { setQueryOpen(false); pick({ source }); }} />
      <FileDialog open={naming} onOpenChange={(o) => { if (!o) setNaming(false); }} mode="save" extensions={['prpt']} title={tx('newReport.saveTitle')} defaultName={`${title || tx('newReport.title')}.prpt`} onChoose={(p) => void create(p)} />
    </>
  );
}
