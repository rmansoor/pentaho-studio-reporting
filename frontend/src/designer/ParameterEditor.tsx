import { useQuery } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Eye, Pencil, Plus, Trash2 } from 'lucide-react';
import { useEffect, useId, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { ParameterFields } from '@studio/common/report/ParameterFields';
import { fieldsApi, formulaApi, type DesignerDocument, type ReportParameter } from './designerApi';
import type { Op, Edited } from './ops';
import { ParameterPreview } from './ParameterPreview';
import { LIST, PLAIN, RENDER_TYPES, VALUE_TYPES, arrayType, attr, defaultFrom, defaultText, defaultValues, defaultsFrom, elementType, newParameter, parametersReason, withAttr } from './parameters';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink disabled:bg-sunken disabled:text-ink-soft';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * The parameter editor (RD-4.1, CWBA-251): the report's plain and list parameters: name, label, value type (one or
 * several values), display type, mandatory, hidden, default value or formula, data format, time zone; for a list,
 * its query, value and label columns, strict values, visible items and re-evaluation; a post-processing formula.
 * Other kinds of parameter are listed and kept as they are. The server converts every default value to the type and
 * checks every formula; one Apply is one undo step. Preview (RD-4.2) shows the panel a viewer will see for the list
 * being edited, with cascading lists.
 */
/** Several default values, one per line. The text stays as typed (a new line, a space after a word); the values follow it. */
function DefaultLines({ p, set }: { p: ReportParameter; set: (v: ReportParameter['defaultValue']) => void }) {
  const [before] = useState(() => defaultValues(p));
  const [text, setText] = useState(() => defaultText(p));
  return <textarea aria-label="Default value" rows={3} className={cx(input, 'h-auto py-1')} value={text} onChange={(e) => { setText(e.target.value); set(defaultsFrom(e.target.value, before)); }} />;
}

/** What the server says about a default formula (it checks it again on save). */
const checkFormula = (formula: string, signal?: AbortSignal) => formulaApi.check(formula, signal).then((r) => {
  if (!r.ok) throw new Error(r.error?.message ?? 'The formula isn’t valid.');
  return ['The formula is valid.', ...(r.notes ?? [])].join(' ');
});

export function ParameterEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const [ps, setPs] = useState<ReportParameter[]>([]);
  const [sel, setSel] = useState(0);
  const [opened, setOpened] = useState(0);
  const [previewing, setPreviewing] = useState(false);
  useEffect(() => {
    if (open) {
      setPs(structuredClone(doc.parameters));
      setSel(0);
      setOpened((n) => n + 1);
      setPreviewing(false);
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  // CWBA-432: the columns of a list's query, offered for its value and label (a query not saved yet has none to offer)
  const columnList = useId();
  const listQuery = (open && ps[sel]?.class === LIST && ps[sel].query) || null;
  const columns = useQuery({
    queryKey: ['designerFields', doc.path, doc.fileVersion, listQuery, ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, listQuery), staleTime: Infinity, retry: false, enabled: !!listQuery,
  });
  if (!open) return null;
  const queries = (doc.report.dataSources ?? []).flatMap((s) => s.queries);
  const p = ps[sel];
  const set = (next: ReportParameter) => setPs(ps.map((x, i) => (i === sel ? next : x)));
  const editable = !!p && [PLAIN, LIST].includes(p.class);
  const et = p ? elementType(p.valueType) : { type: 'java.lang.String', multi: false };
  const setType = (type: string, multi: boolean) => {
    if (!p) return;
    const values = defaultValues(p);
    set({ ...p, valueType: multi ? arrayType(type) : type, multiSelect: p.class === LIST ? multi : undefined, defaultValue: !values.length ? null : multi ? { $array: values } : values[0] });
  };
  const move = (d: number) => {
    const j = sel + d;
    if (j < 0 || j >= ps.length) return;
    const n = [...ps];
    [n[sel], n[j]] = [n[j], n[sel]];
    setPs(n);
    setSel(j);
  };
  const apply = () => {
    const why = parametersReason(ps, queries);
    if (why) return toast(why, 'error');
    if (JSON.stringify(ps) === JSON.stringify(doc.parameters)) return onClose();
    if (edit({ kind: 'parameters', parameters: ps }) !== false) onClose();
  };
  const preview = () => {
    if (previewing) return setPreviewing(false);
    const why = parametersReason(ps, queries);
    if (why) return toast(why, 'error');
    setPreviewing(true);
  };
  const fattr = (name: string) => attr(p, name) ?? '';
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Parameters" width={980}
      description="What the report asks for when it runs. Default values are converted to the parameter's type on the server."
      footer={<>
        <Button variant="ghost" className="mr-auto" onClick={preview}>{previewing ? <><Pencil size={13} /> Edit</> : <><Eye size={13} /> Preview</>}</Button>
        <Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply}>Apply</Button>
      </>}>
      {previewing ? <ParameterPreview path={doc.path} fileVersion={doc.fileVersion} parameters={ps} /> : (
      <div className="grid grid-cols-[230px_minmax(0,1fr)] gap-4">
        <section aria-label="Parameter list" className="flex flex-col gap-1">
          <div className="flex gap-1">
            <Button size="sm" variant="ghost" onClick={() => { setPs([...ps, newParameter('plain', ps.map((x) => x.name))]); setSel(ps.length); }}><Plus size={13} /> Plain</Button>
            <Button size="sm" variant="ghost" onClick={() => { setPs([...ps, newParameter('list', ps.map((x) => x.name), queries[0])]); setSel(ps.length); }}><Plus size={13} /> List</Button>
          </div>
          <ul role="listbox" aria-label="Parameters" className="flex flex-col">
            {ps.map((x, i) => (
              <li key={i} role="option" aria-selected={i === sel} onClick={() => setSel(i)}
                className={cx('flex cursor-pointer items-center gap-1 rounded px-2 py-1 text-sm', i === sel ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                <span className="min-w-0 flex-1 truncate">{x.name || '(no name)'}</span>
                <span className="text-[10px] text-ink-faint">{x.class === LIST ? 'list' : x.class === PLAIN ? 'plain' : 'other'}</span>
              </li>
            ))}
          </ul>
          {p && (
            <div className="flex gap-1">
              <button aria-label="Move up" disabled={sel === 0} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(-1)}><ArrowUp size={13} /></button>
              <button aria-label="Move down" disabled={sel === ps.length - 1} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(1)}><ArrowDown size={13} /></button>
              <button aria-label={`Delete ${p.name}`} className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger"
                onClick={() => { setPs(ps.filter((_, i) => i !== sel)); setSel(Math.max(0, sel - 1)); }}><Trash2 size={13} /></button>
            </div>
          )}
        </section>
        {!p ? <p className="text-sm text-ink-faint">No parameters. Add a plain or list parameter.</p> : !editable ? (
          <p className="text-sm text-ink-soft">{p.name} is a {p.class.split('.').pop()}; it is kept as it is. Edit it in Report Designer.</p>
        ) : (
          <section aria-label={`Parameter ${p.name}`} className="grid grid-cols-2 gap-3">
            <label className={label}>Name<input aria-label="Name" className={input} value={p.name} onChange={(e) => set({ ...p, name: e.target.value })} /></label>
            <label className={label}>Value type
              <select aria-label="Value type" className={input} value={et.type} onChange={(e) => setType(e.target.value, et.multi)}>
                {VALUE_TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              </select>
            </label>
            <div className="col-span-2">
              <ParameterFields key={`${opened}/${sel}`} controls={RENDER_TYPES}
                value={{ label: fattr('label'), control: fattr('parameter-render-type'), multi: et.multi, required: p.mandatory, formula: fattr('default-value-formula') }}
                onChange={(c) => {
                  if (c.multi !== undefined) return setType(et.type, c.multi);
                  let next = p;
                  if (c.required !== undefined) next = { ...next, mandatory: c.required };
                  if (c.label !== undefined) next = withAttr(next, 'label', c.label);
                  if (c.control !== undefined) next = withAttr(next, 'parameter-render-type', c.control);
                  if (c.formula !== undefined) next = withAttr(next, 'default-value-formula', c.formula);
                  set(next);
                }}
                checkFormula={checkFormula} formulaHint="Evaluated each run, e.g. =TODAY()" />
            </div>
            <div className="col-span-2 flex flex-wrap gap-4 text-sm">
              <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('hidden') === 'true'} onChange={(e) => set(withAttr(p, 'hidden', e.target.checked ? 'true' : null))} /> Hidden</label>
            </div>
            {p.class === LIST && (
              <>
                <label className={label}>Values from query
                  <select aria-label="Query" className={input} value={p.query ?? ''} onChange={(e) => set({ ...p, query: e.target.value })}>
                    {!queries.includes(p.query ?? '') && <option value={p.query ?? ''}>{p.query || '(choose)'}</option>}
                    {queries.map((q) => <option key={q} value={q}>{q}</option>)}
                  </select>
                </label>
                <label className={label}>Visible items<input aria-label="Visible items" inputMode="numeric" className={input} value={fattr('parameter-visible-items')} onChange={(e) => set(withAttr(p, 'parameter-visible-items', e.target.value))} /></label>
                <datalist id={columnList}>{(columns.data?.fields ?? []).filter((f) => f.source === 'table').map((f) => <option key={f.name} value={f.name}>{f.label}</option>)}</datalist>
                <label className={label}>Value column<input aria-label="Value column" list={columnList} className={input} value={p.keyColumn ?? ''} onChange={(e) => set({ ...p, keyColumn: e.target.value })} /></label>
                <label className={label}>Label column<input aria-label="Label column" list={columnList} className={input} value={p.textColumn ?? ''} onChange={(e) => set({ ...p, textColumn: e.target.value })} /></label>
                <div className="col-span-2 flex flex-wrap gap-4 text-sm">
                  <label className="flex items-center gap-1"><input type="checkbox" checked={p.strict !== false} onChange={(e) => set({ ...p, strict: e.target.checked })} /> Strict values</label>
                  <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('re-evaluate-on-failed-values') === 'true'} onChange={(e) => set(withAttr(p, 're-evaluate-on-failed-values', e.target.checked ? 'true' : null))} /> Re-evaluate on failed values</label>
                  <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('autofill-selection') === 'true'} onChange={(e) => set(withAttr(p, 'autofill-selection', e.target.checked ? 'true' : null))} /> Auto-fill selection</label>
                </div>
              </>
            )}
            <label className={label}>Default value{et.multi ? ' (one per line)' : ''}
              {et.multi
                ? <DefaultLines key={`${opened}/${sel}/${ps.length}`} p={p} set={(defaultValue) => set({ ...p, defaultValue })} />
                : <input aria-label="Default value" className={input} value={defaultText(p)} placeholder={et.type.includes('Date') || et.type.includes('Timestamp') ? 'yyyy-MM-dd' : ''} onChange={(e) => set({ ...p, defaultValue: defaultFrom(e.target.value) })} />}
            </label>
            <label className={label}>Data format<input aria-label="Data format" className={input} value={fattr('data-format')} placeholder={et.type.includes('Date') ? 'yyyy-MM-dd' : '#,##0.00'} onChange={(e) => set(withAttr(p, 'data-format', e.target.value))} /></label>
            <label className={label}>Post-processing formula<input aria-label="Post-processing formula" className={cx(input, 'font-mono text-xs')} value={fattr('post-processor-formula')} onChange={(e) => set(withAttr(p, 'post-processor-formula', e.target.value))} /></label>
            {(et.type.includes('Date') || et.type.includes('Timestamp')) && (
              <label className={label}>Time zone
                <select aria-label="Time zone" className={input} value={fattr('timezone')} onChange={(e) => set(withAttr(p, 'timezone', e.target.value))}>
                  <option value="">(default)</option><option value="server">Server</option><option value="client">Viewer's</option><option value="utc">UTC</option>
                  {fattr('timezone') && !['server', 'client', 'utc'].includes(fattr('timezone')) && <option value={fattr('timezone')}>{fattr('timezone')}</option>}
                </select>
              </label>
            )}
            <p className="col-span-2 text-[11px] text-ink-faint">Formulas can't run data source queries (SINGLEVALUEQUERY, MULTIVALUEQUERY); the server checks them on save.</p>
          </section>
        )}
      </div>
      )}
    </Modal>
  );
}
