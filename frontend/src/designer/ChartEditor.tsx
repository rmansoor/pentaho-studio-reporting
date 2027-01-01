/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useMemo, useState, type ReactNode } from 'react';
import { Button, Modal, cx } from '@studio/common/components/ui';
import { changeChart, changeCollector, chartFields, chartFormulas, chartOf, chartOp, chartTypes, collectorTypes, formulaAllowed, leftBehind, partRows, withChartFormula, type ChartDraft, type Side } from './charts';
import { DialogPreview } from './DialogPreview';
import { fieldsApi, type DesignerDocument, type DesignerElement, type DesignerMetadata } from './designerApi';
import { ExpressionProperty } from './ExpressionProperty';
import { FormulaEditor } from './FormulaEditor';
import { infoOf, withProperty } from './functions';
import { useFieldNames } from './fieldNames';
import { specsOf } from './groups';
import { apply, type Op, type Edited } from './ops';
import { elementsTexts as tx } from '../i18n/elements';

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
  doc: DesignerDocument; el: DesignerElement; md: DesignerMetadata | undefined; edit: (op: Op) => Edited; onClose: () => void;
}) {
  const [start] = useState(() => chartOf(el));
  const [draft, setDraft] = useState<ChartDraft | null>(start);
  const [tab, setTab] = useState<'data' | 'chart'>('data');
  const [expert, setExpert] = useState(false);
  const [search, setSearch] = useState('');
  // RD-8.4: the chart property whose formula is being written
  const [writing, setWriting] = useState<{ name: string; label: string } | null>(null);
  const active = doc.report.query ?? null;
  const fields = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), staleTime: Infinity, retry: false });
  // CWBA-1442: the report's columns first, by the names people read; report.date, parameters, env:: values after them
  const listed = useMemo(() => (fields.data?.fields ?? []).filter((x) => x.source !== 'expression'), [fields.data]);
  const fieldNames = useMemo(() => [...new Set([
    ...listed.filter((x) => x.source === 'table').map((x) => x.name),
    ...listed.map((x) => x.name),
    ...(doc.report.expressions ?? []).flatMap((x) => (x.name ? [x.name] : [])),
  ])], [listed, doc.report.expressions]);
  const columnSet = useMemo(() => new Set(listed.filter((x) => x.source === 'table').map((x) => x.name)), [listed]);
  const others = useMemo(() => new Set(fieldNames.filter((x) => !columnSet.has(x))), [fieldNames, columnSet]);
  const names = useFieldNames(doc, fields.data?.fields);
  const columns = useMemo(() => chartFields(fields.data?.fields ?? []), [fields.data]);
  const groupNames = useMemo(() => specsOf(doc.report).map((g) => g.name).filter(Boolean), [doc.report]);
  const op = useMemo(() => (draft ? chartOp(el, draft) : null), [el, draft]);
  const whole = doc.whole ?? doc;
  const changed = useMemo(() => (op ? apply(whole, op).doc : whole), [whole, op]);

  if (!draft || !start) {
    return (
      <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={tx('charts.title')} footer={<Button onClick={onClose}>{tx('charts.close')}</Button>}>
        <p className="text-sm">{tx('charts.noType')}</p>
      </Modal>
    );
  }
  const info = infoOf(md, draft.chart.class);
  const collectors = collectorTypes(md, draft.chart.class);
  const notes = leftBehind(start, draft);
  const script = !!draft.chart.properties?.postProcessingScript;
  const formulas = chartFormulas(draft.chart);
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
            <option value="">{tx('charts.none')}</option>
            {part && !collectors.some((x) => x.class === part.class) && <option value={part.class}>{partInfo?.label ?? part.class.split('.').pop()}</option>}
            {collectors.map((x) => <option key={x.class} value={x.class}>{x.label}</option>)}
          </select>
        </label>
        {part && partRows(partInfo, expert).map(([g, rows]) => (
          <Group key={g} name={g}>
            {rows.map((p) => (
              <ExpressionProperty key={`${part.class}-${p.name}`} id={`chart-${side}-${p.name}`} p={p} value={part.properties?.[p.name]} put={(v) => set(withProperty(part, p.name, v))} fields={fieldNames} groups={groupNames} names={names} others={others} />
            ))}
          </Group>
        ))}
      </div>
    );
  };

  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={tx('charts.title')} width={1200}
      description={tx('charts.description')}
      footer={<>
        <label className="mr-auto flex items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={expert} onChange={(e) => setExpert(e.target.checked)} /> {tx('charts.expert')}</label>
        <Button variant="ghost" onClick={onClose}>{tx('charts.cancel')}</Button><Button onClick={done}>{tx('charts.apply')}</Button>
      </>}>
      <div className="grid h-[62vh] grid-cols-[minmax(0,5fr)_minmax(0,6fr)] gap-4">
        <div className="flex min-h-0 flex-col gap-3">
          <label className={label}>{tx('charts.type')}
            <select aria-label={tx('charts.type')} className={input} value={draft.chart.class} onChange={(e) => setDraft(changeChart(draft, e.target.value, md, columns))}>
              {!info && <option value={draft.chart.class}>{draft.chart.class.split('.').pop()}</option>}
              {chartTypes(md).map((x) => <option key={x.class} value={x.class}>{x.label}</option>)}
            </select>
          </label>
          {notes.map((n) => <p key={n} role="status" className="text-xs text-[#7a5300]">{n}</p>)}
          {script && <p className="text-xs text-ink-soft">{tx('charts.script')}</p>}
          <div role="tablist" aria-label={tx('charts.parts')} className="flex gap-2 border-b border-line">
            {(['data', 'chart'] as const).map((t) => (
              <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
                className={cx('border-b-2 px-2 py-1 text-sm', tab === t ? 'border-accent font-medium text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>{t === 'data' ? tx('charts.data') : tx('charts.look')}</button>
            ))}
          </div>
          <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-auto pr-2">
            {tab === 'data' ? <>
              {fields.error && <p role="alert" className="text-xs text-danger">{tx('charts.fieldsError', { error: (fields.error as Error).message })}</p>}
              {data('primary', info?.secondData ? tx('charts.firstPlot') : tx('charts.data'))}
              {info?.secondData && data('secondary', tx('charts.secondPlot'))}
            </> : <>
              <input aria-label={tx('charts.find')} placeholder={tx('charts.find')} className={cx(input, 'shrink-0')} value={search} onChange={(e) => setSearch(e.target.value)} />
              {!info && <p className="text-sm text-ink-soft">{tx('charts.noLook')}</p>}
              {partRows(info, expert, search).map(([g, rows]) => (
                <Group key={g} name={g}>
                  {rows.map((p) => (
                    <div key={`${draft.chart.class}-${p.name}`} className="flex min-w-0 flex-col gap-1">
                      <ExpressionProperty id={`chart-look-${p.name}`} p={p} value={draft.chart.properties?.[p.name]}
                        put={(v) => setDraft({ ...draft, chart: withProperty(draft.chart, p.name, v) })} fields={fieldNames} groups={groupNames} names={names} others={others} />
                      {p.name in formulas ? (
                        <button type="button" aria-label={tx('charts.formulaFor', { label: p.label })} title={formulas[p.name]} onClick={() => setWriting({ name: p.name, label: p.label })}
                          className="truncate text-left font-mono text-xs text-accent hover:underline">ƒ {formulas[p.name] || tx('charts.empty')}</button>
                      ) : formulaAllowed(p) && (
                        <button type="button" aria-label={tx('charts.addFormulaFor', { label: p.label })} onClick={() => setWriting({ name: p.name, label: p.label })}
                          className="self-start text-xs text-ink-soft hover:text-ink">ƒ {tx('charts.addFormula')}</button>
                      )}
                    </div>
                  ))}
                </Group>
              ))}
            </>}
          </div>
        </div>
        <DialogPreview title={tx('charts.preview')} kind="chart" doc={changed} />
      </div>
      {writing && <FormulaEditor open title={tx('charts.formulaFor', { label: writing.label })} formula={formulas[writing.name] ?? ''}
        path={doc.path} fileVersion={doc.fileVersion ?? null}
        onCancel={() => setWriting(null)}
        onRemove={writing.name in formulas ? () => { setDraft({ ...draft, chart: withChartFormula(draft.chart, writing.name, undefined) }); setWriting(null); } : undefined}
        onSave={(text) => { setDraft({ ...draft, chart: withChartFormula(draft.chart, writing.name, text) }); setWriting(null); }} />}
    </Modal>
  );
}

function Group({ name, children }: { name: string; children: ReactNode }) {
  return (
    <fieldset className="min-w-0">
      <legend className="mb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{name}</legend>
      <div className="grid grid-cols-2 gap-3">{children}</div>
    </fieldset>
  );
}
