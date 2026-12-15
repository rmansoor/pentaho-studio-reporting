import { useQuery } from '@tanstack/react-query';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Button, ErrorBox, IconButton, Modal, Spinner, cx } from '@studio/common/components/ui';
import { changeChart, changeCollector, chartFields, chartOf, chartOp, chartTypes, collectorTypes, leftBehind, partRows, type ChartDraft, type Side } from './charts';
import { fieldsApi, type DesignerDocument, type DesignerElement, type DesignerMetadata } from './designerApi';
import { ExpressionProperty } from './ExpressionProperty';
import { infoOf, withProperty } from './functions';
import { specsOf } from './groups';
import { apply, type Op } from './ops';
import { ParameterFields } from './ParameterPreview';
import { framed, newView, useReportPreview, type PreviewValues } from './previewApi';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * RD-8.1 (CWBA-263): a chart's data and its look, with the report drawn beside them as it would be with the dialog's
 * changes. The preview is the dialog's own (it doesn't stop the main one), and refusals show there before Apply.
 * Apply is one undo step.
 *
 * @param doc what the designer shows: the report, or a sub-report in its own tab (the preview runs the whole report)
 */
export function ChartEditor({ doc, el, md, edit, onClose }: {
  doc: DesignerDocument; el: DesignerElement; md: DesignerMetadata | undefined; edit: (op: Op) => boolean | void; onClose: () => void;
}) {
  const [start] = useState(() => chartOf(el));
  const [draft, setDraft] = useState<ChartDraft | null>(start);
  const [tab, setTab] = useState<'data' | 'chart'>('data');
  const [expert, setExpert] = useState(false);
  const [search, setSearch] = useState('');
  const active = doc.report.query ?? null;
  const fields = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), staleTime: Infinity, retry: false });
  const fieldNames = useMemo(() => [...new Set([
    ...(fields.data?.fields ?? []).filter((x) => x.source !== 'expression').map((x) => x.name),
    ...(doc.report.expressions ?? []).flatMap((x) => (x.name ? [x.name] : [])),
  ])], [fields.data, doc.report.expressions]);
  const columns = useMemo(() => chartFields(fields.data?.fields ?? []), [fields.data]);
  const groupNames = useMemo(() => specsOf(doc.report).map((g) => g.name).filter(Boolean), [doc.report]);
  const op = useMemo(() => (draft ? chartOp(el, draft) : null), [el, draft]);
  const whole = doc.whole ?? doc;
  const changed = useMemo(() => (op ? apply(whole, op).doc : whole), [whole, op]);

  if (!draft || !start) {
    return (
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Chart" footer={<Button onClick={onClose}>Close</Button>}>
        <p className="text-sm">This chart has no chart type. Edit it in Report Designer.</p>
      </Modal>
    );
  }
  const info = infoOf(md, draft.chart.class);
  const collectors = collectorTypes(md, draft.chart.class);
  const notes = leftBehind(start, draft);
  const script = !!draft.chart.properties?.postProcessingScript;
  const done = () => {
    if (!op || edit(op) !== false) onClose();
  };

  const data = (side: Side, title: string) => {
    const part = draft[side];
    const partInfo = part ? infoOf(md, part.class) : undefined;
    const set = (next: ChartDraft[Side]) => setDraft({ ...draft, [side]: next });
    return (
      <div key={side} className="flex flex-col gap-3">
        <label className={label}>{title}
          <select aria-label={title} className={input} value={part?.class ?? ''} onChange={(e) => setDraft(changeCollector(draft, side, e.target.value || null, md, columns))}>
            <option value="">(none)</option>
            {part && !collectors.some((x) => x.class === part.class) && <option value={part.class}>{partInfo?.label ?? part.class.split('.').pop()}</option>}
            {collectors.map((x) => <option key={x.class} value={x.class}>{x.label}</option>)}
          </select>
        </label>
        {part && partRows(partInfo, expert).map(([g, rows]) => (
          <Group key={g} name={g}>
            {rows.map((p) => (
              <ExpressionProperty key={`${part.class}-${p.name}`} id={`chart-${side}-${p.name}`} p={p} value={part.properties?.[p.name]} put={(v) => set(withProperty(part, p.name, v))} fields={fieldNames} groups={groupNames} />
            ))}
          </Group>
        ))}
      </div>
    );
  };

  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Chart" width={1200}
      description="What the chart draws and how it looks. The preview shows the report with your changes; nothing is saved until you save the report."
      footer={<>
        <label className="mr-auto flex items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={expert} onChange={(e) => setExpert(e.target.checked)} /> Show expert properties</label>
        <Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={done}>Apply</Button>
      </>}>
      <div className="grid h-[62vh] grid-cols-[minmax(0,5fr)_minmax(0,6fr)] gap-4">
        <div className="flex min-h-0 flex-col gap-3">
          <label className={label}>Chart type
            <select aria-label="Chart type" className={input} value={draft.chart.class} onChange={(e) => setDraft(changeChart(draft, e.target.value, md, columns))}>
              {!info && <option value={draft.chart.class}>{draft.chart.class.split('.').pop()}</option>}
              {chartTypes(md).map((x) => <option key={x.class} value={x.class}>{x.label}</option>)}
            </select>
          </label>
          {notes.map((n) => <p key={n} role="status" className="text-xs text-[#7a5300]">{n}</p>)}
          {script && <p className="text-xs text-ink-soft">This chart has a script. It is kept; edit it in Report Designer.</p>}
          <div role="tablist" aria-label="Chart parts" className="flex gap-2 border-b border-line">
            {(['data', 'chart'] as const).map((t) => (
              <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
                className={cx('border-b-2 px-2 py-1 text-sm', tab === t ? 'border-accent font-medium text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>{t === 'data' ? 'Data' : 'Look'}</button>
            ))}
          </div>
          <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-auto pr-2">
            {tab === 'data' ? <>
              {fields.error && <p role="alert" className="text-xs text-danger">The report's fields couldn't be read: {(fields.error as Error).message}. Type their names instead.</p>}
              {data('primary', info?.secondData ? 'Data for the first plot' : 'Data')}
              {info?.secondData && data('secondary', 'Data for the second plot')}
            </> : <>
              <input aria-label="Find a property" placeholder="Find a property" className={cx(input, 'shrink-0')} value={search} onChange={(e) => setSearch(e.target.value)} />
              {!info && <p className="text-sm text-ink-soft">This server doesn't offer this type of chart, so its look can't be edited here.</p>}
              {partRows(info, expert, search).map(([g, rows]) => (
                <Group key={g} name={g}>
                  {rows.map((p) => (
                    <ExpressionProperty key={`${draft.chart.class}-${p.name}`} id={`chart-look-${p.name}`} p={p} value={draft.chart.properties?.[p.name]}
                      put={(v) => setDraft({ ...draft, chart: withProperty(draft.chart, p.name, v) })} fields={fieldNames} groups={groupNames} />
                  ))}
                </Group>
              ))}
            </>}
          </div>
        </div>
        <ChartPreview doc={changed} />
      </div>
    </Modal>
  );
}

function Group({ name, children }: { name: string; children: ReactNode }) {
  return (
    <fieldset className="min-w-0">
      <legend className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{name}</legend>
      <div className="grid grid-cols-2 gap-3">{children}</div>
    </fieldset>
  );
}

function ChartPreview({ doc }: { doc: DesignerDocument }) {
  const [view] = useState(() => newView('chart'));
  const [values, setValues] = useState<PreviewValues>({});
  const [page, setPage] = useState(0);
  const q = useReportPreview({ doc, values, page, view });
  const data = q.data;
  const pages = data?.pages ?? 0;
  const shown = data?.page ?? page;
  return (
    <section aria-label="Chart preview" aria-busy={q.isFetching} className="flex min-h-0 flex-col rounded-lg border border-line">
      <header className="flex items-center gap-1 border-b border-line px-2 py-1 text-xs text-ink-soft">
        <span className="font-semibold text-ink">Preview</span>
        <IconButton label="Previous page" disabled={shown <= 0} onClick={() => setPage(shown - 1)}><ChevronLeft size={14} /></IconButton>
        Page {pages ? shown + 1 : 0} of {pages}
        <IconButton label="Next page" disabled={shown >= pages - 1} onClick={() => setPage(shown + 1)}><ChevronRight size={14} /></IconButton>
        {q.isFetching && <Spinner label="Running the report…" />}
      </header>
      {data && data.notes.length > 0 && <div role="status" className="max-h-16 overflow-auto bg-[#fdf3d8] px-2 py-1 text-xs text-[#7a5300]">{data.notes.map((n) => <p key={n}>{n}</p>)}</div>}
      {data?.parameters.some((p) => !p.hidden) && (
        <details open={data.html === undefined || undefined} className="max-h-48 overflow-auto border-b border-line px-2 py-1 text-xs">
          <summary className="cursor-pointer text-ink-soft">Parameters</summary>
          <ParameterFields panel={data} onChange={(name, v) => setValues((old) => ({ ...old, [name]: v }))} />
        </details>
      )}
      <div className="relative min-h-0 flex-1 bg-[#e9ecf2]">
        {q.error ? <div className="p-3"><ErrorBox error={q.error as Error} /></div>
          : !data ? <div className="flex h-full items-center justify-center"><Spinner label="Running the report…" /></div>
            : data.html === undefined ? <p className="p-3 text-sm text-ink-soft">Give the marked parameters a valid value to run the report.</p>
              : <iframe title="Chart preview" sandbox="" srcDoc={framed(data.html, 0.75)} className={cx('h-full w-full border-0', q.isFetching && 'opacity-60')} />}
      </div>
    </section>
  );
}
