import { useQuery } from '@tanstack/react-query';
import { afterEdit } from './dataChange';
import { ArrowDown, ArrowUp, X } from 'lucide-react';
import { useMemo, useState, type ReactNode } from 'react';
import { Button, IconButton, Modal, cx } from '@studio/common/components/ui';
import { addDimension, addMeasure, addOther, change, changeMeasure, columnsOf, crosstabOp, crosstabQueries, crosstabReason, emptyCrosstab, kindOf, newCrosstab, swap, useOf, without, type Axis, type Kind } from './crosstab';
import { fieldsApi, type CrosstabColumn, type DesignerDocument, type DesignerElement, type DesignerMetadata } from './designerApi';
import { DialogPreview } from './DialogPreview';
import { PRESETS } from '@studio/common/report/formatPatterns';
import { apply, type Op, type Edited } from './ops';

const input = 'h-8 w-full min-w-0 rounded-md border border-line bg-surface px-2 text-sm text-ink';

/**
 * RD-9.1 (CWBA-266): a crosstab's fields, totals and measures, with the report drawn beside them as it would be with
 * the dialog's changes. Fields are added with a button each; a field is a row, a column or another group, and can also
 * be a measure. Apply is one undo step.
 *
 * @param el the crosstab to change, or null for a new one in `band`
 * @param doc what the designer shows: the report, or a sub-report in its own tab (the preview runs the whole report)
 */
export function CrosstabEditor({ doc, el, band, md, edit, onClose }: {
  doc: DesignerDocument; el: DesignerElement | null; band: DesignerElement | null; md: DesignerMetadata | undefined; edit: (op: Op) => Edited; onClose: (added?: string) => void;
}) {
  const queries = useMemo(() => crosstabQueries(doc), [doc]);
  const [query, setQuery] = useState(() => el?.query ?? (doc.report.query && queries.includes(doc.report.query) ? doc.report.query : queries[0] ?? ''));
  const [draft, setDraft] = useState(() => (el?.crosstab ? structuredClone(el.crosstab) : emptyCrosstab()));
  const [typed, setTyped] = useState('');
  const read = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, query, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, query, doc.focus), staleTime: Infinity, retry: false, enabled: !!query });
  const fields = useMemo(() => columnsOf(read.data?.fields ?? []), [read.data]);
  const missing = useMemo(() => (fields.length
    ? [...new Set([...draft.rows, ...draft.columns, ...draft.measures].map((x) => x.field).concat(draft.others))].filter((f) => !fields.some((x) => x.name === f)) : []), [draft, fields]);
  const problem = crosstabReason(draft, query);
  // a new crosstab keeps its id while the dialog is open, so the preview and Apply are about the same one
  const [fresh] = useState(() => newCrosstab('', emptyCrosstab()).id);
  const op = useMemo(() => {
    if (problem) return null;
    const o = crosstabOp(el, band, query, draft);
    return o?.kind === 'insert' ? { ...o, element: { ...o.element, id: fresh } } : o;
  }, [band, draft, el, fresh, problem, query]);
  const whole = doc.whole ?? doc;
  const changed = useMemo(() => (op ? apply(whole, op).doc : whole), [whole, op]);
  const aggregations = md?.aggregations ?? [];
  const done = () => {
    if (!op) return onClose();
    afterEdit(edit(op), () => onClose(el ? undefined : fresh));
  };
  const kind = (field: string): Kind => kindOf(fields.find((f) => f.name === field)?.type);
  const name = typed.trim();

  const add = (field: string) => (
    <span className="flex shrink-0 gap-1">
      {([['Row', 'rows'], ['Column', 'columns']] as const).map(([t, axis]) => (
        <Add key={t} label={`Add ${field} to the ${axis}`} on={useOf(draft, field) === t.toLowerCase()} onClick={() => setDraft(addDimension(draft, axis, field, kind(field)))}>{t}</Add>
      ))}
      <Add label={`Add ${field} to the measures`} on={draft.measures.some((m) => m.field === field)} onClick={() => setDraft(addMeasure(draft, field, kind(field), md))}>Measure</Add>
      <Add label={`Make a crosstab for each ${field}`} on={useOf(draft, field) === 'other'} onClick={() => setDraft(addOther(draft, field))}>Each</Add>
    </span>
  );

  const dimensions = (axis: Axis, title: string, hint: string) => (
    <Section name={title} empty={!draft[axis].length} hint={hint}>
      {draft[axis].map((d, i) => (
        <Item key={d.field} field={d.field} onUp={i > 0 ? () => setDraft({ ...draft, [axis]: swap(draft[axis], i, -1) }) : undefined}
          onDown={i < draft[axis].length - 1 ? () => setDraft({ ...draft, [axis]: swap(draft[axis], i, 1) }) : undefined} onRemove={() => setDraft(without(draft, d.field))}>
          <Text label={`Title of ${d.field}`} show="Title" value={d.title ?? ''} onChange={(title) => setDraft(change(draft, axis, i, { title }))} />
          <label className="flex items-center gap-1.5 whitespace-nowrap text-xs text-ink-soft">
            <input type="checkbox" aria-label={`Totals for ${d.field}`} checked={d.totals} onChange={(e) => setDraft(change(draft, axis, i, totals(d, e.target.checked)))} /> Totals
          </label>
          {d.totals && <Text label={`Totals title of ${d.field}`} show="Totals title" value={d.totalsTitle ?? ''} onChange={(totalsTitle) => setDraft(change(draft, axis, i, { totalsTitle }))} />}
        </Item>
      ))}
    </Section>
  );

  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={el ? 'Crosstab' : 'New crosstab'} width={1280}
      description="Rows and columns, and what is added up where they meet. The preview shows the report with your changes; nothing is saved until you save the report."
      footer={<>
        {problem && <span role="status" className="mr-auto text-xs text-[#7a5300]">{problem}.</span>}
        <Button variant="ghost" onClick={() => onClose()}>Cancel</Button><Button disabled={!!problem} onClick={done}>{el ? 'Apply' : 'Add crosstab'}</Button>
      </>}>
      <div className="grid h-[64vh] grid-cols-[minmax(0,6fr)_minmax(0,5fr)] gap-4">
        <div className="flex min-h-0 flex-col gap-3 overflow-auto pr-2">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Query
            <select aria-label="Query" className={input} value={query} onChange={(e) => setQuery(e.target.value)}>
              {!query && <option value="">(choose a query)</option>}
              {query && !queries.includes(query) && <option value={query}>{query}</option>}
              {queries.map((q) => <option key={q} value={q}>{q}</option>)}
            </select>
          </label>
          {!queries.length && <p className="text-xs text-[#7a5300]">This report has no query yet. Add a data source in the Data tab first.</p>}
          <section aria-label="Fields" className="rounded-lg border border-line">
            <div className="max-h-44 overflow-auto p-1">
              {read.isLoading && <p className="p-1 text-xs text-ink-faint">Reading the query's fields…</p>}
              {(read.error || read.data?.error) && <p role="alert" className="p-1 text-xs text-danger">The query's fields couldn't be read: {read.data?.error ?? (read.error as Error).message}. Type their names instead.</p>}
              {fields.map((f) => (
                <div key={f.name} className="flex items-center gap-2 rounded px-1.5 py-0.5 text-sm hover:bg-sunken">
                  <span className="min-w-0 flex-1 truncate" title={f.name}>{f.label ?? f.name}</span><span className="text-[11px] text-ink-faint">{kindOf(f.type)}</span>{add(f.name)}
                </div>
              ))}
            </div>
            {!fields.length && !read.isLoading && (
              <div className="flex items-center gap-2 border-t border-line p-1.5">
                <input aria-label="Field name" placeholder="Field name" className={input} value={typed} onChange={(e) => setTyped(e.target.value)} />{name && add(name)}
              </div>
            )}
          </section>
          {missing.length > 0 && <p role="status" className="text-xs text-[#7a5300]">The query has no {missing.join(', ')}.</p>}
          {dimensions('rows', 'Rows', 'Each value of these fields is a row.')}
          {dimensions('columns', 'Columns', 'Each value of these fields is a column.')}
          <Section name="Measures" empty={!draft.measures.length} hint="What each cell shows, added up.">
            {draft.measures.map((m, i) => (
              <Item key={m.field} field={m.field} onUp={i > 0 ? () => setDraft({ ...draft, measures: swap(draft.measures, i, -1) }) : undefined}
                onDown={i < draft.measures.length - 1 ? () => setDraft({ ...draft, measures: swap(draft.measures, i, 1) }) : undefined}
                onRemove={() => setDraft({ ...draft, measures: draft.measures.filter((x) => x !== m) })}>
                <Text label={`Measure title of ${m.field}`} show="Title" value={m.title ?? ''} onChange={(title) => setDraft(changeMeasure(draft, i, { title }))} />
                <select aria-label={`Aggregation of ${m.field}`} className={cx(input, 'max-w-40')} value={m.aggregation ?? ''} onChange={(e) => setDraft(changeMeasure(draft, i, { aggregation: e.target.value || undefined }))}>
                  <option value="">(last value)</option>
                  {m.aggregation && !aggregations.some((a) => a.class === m.aggregation) && <option value={m.aggregation}>{m.aggregation.split('.').pop()}</option>}
                  {aggregations.map((a) => <option key={a.class} value={a.class}>{a.label}</option>)}
                </select>
                <Text label={`Format of ${m.field}`} show="Format" list="crosstab-formats" value={m.format ?? ''} onChange={(format) => setDraft(changeMeasure(draft, i, { format: format || undefined }))} />
              </Item>
            ))}
          </Section>
          <datalist id="crosstab-formats">{PRESETS.number.map((p) => <option key={p.pattern} value={p.pattern}>{p.label}</option>)}</datalist>
          {draft.others.length > 0 && (
            <Section name="A crosstab for each" empty={false} hint="">
              {draft.others.map((f, i) => (
                <Item key={f} field={f} onUp={i > 0 ? () => setDraft({ ...draft, others: swap(draft.others, i, -1) }) : undefined}
                  onDown={i < draft.others.length - 1 ? () => setDraft({ ...draft, others: swap(draft.others, i, 1) }) : undefined} onRemove={() => setDraft(without(draft, f))} />
              ))}
            </Section>
          )}
        </div>
        <DialogPreview title="Crosstab preview" kind="crosstab" doc={changed} />
      </div>
    </Modal>
  );
}

/** Switching totals on gives them a title when there is none. */
const totals = (d: CrosstabColumn, on: boolean): Partial<CrosstabColumn> => ({ totals: on, ...(on && !d.totalsTitle ? { totalsTitle: 'Total' } : {}) });

function Add({ label, on, onClick, children }: { label: string; on: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" aria-label={label} aria-pressed={on} disabled={on} onClick={onClick}
      className={cx('rounded border px-1.5 py-0.5 text-[11px]', on ? 'border-accent bg-accent-soft text-accent-strong' : 'border-line text-ink-soft hover:border-accent hover:text-ink')}>{children}</button>
  );
}

function Section({ name, hint, empty, children }: { name: string; hint: string; empty: boolean; children: ReactNode }) {
  return (
    <section aria-label={name}>
      <h3 className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{name}</h3>
      {empty ? <p className="text-xs text-ink-faint">{hint}</p> : <ul className="mt-1 flex flex-col gap-1">{children}</ul>}
    </section>
  );
}

function Item({ field, onUp, onDown, onRemove, children }: { field: string; onUp?: () => void; onDown?: () => void; onRemove: () => void; children?: ReactNode }) {
  return (
    <li className="flex items-center gap-2 rounded-md border border-line bg-surface px-2 py-1">
      <span className="w-28 shrink-0 truncate text-sm font-medium" title={field}>{field}</span>
      <span className="flex min-w-0 flex-1 items-center gap-2">{children}</span>
      <IconButton label={`Move ${field} up`} disabled={!onUp} onClick={() => onUp?.()}><ArrowUp size={13} /></IconButton>
      <IconButton label={`Move ${field} down`} disabled={!onDown} onClick={() => onDown?.()}><ArrowDown size={13} /></IconButton>
      <IconButton label={`Remove ${field}`} onClick={onRemove}><X size={13} /></IconButton>
    </li>
  );
}

function Text({ label, show, value, list, onChange }: { label: string; show: string; value: string; list?: string; onChange: (v: string) => void }) {
  return <input aria-label={label} title={show} placeholder={show} list={list} maxLength={500} className={input} value={value} onChange={(e) => onChange(e.target.value)} />;
}
