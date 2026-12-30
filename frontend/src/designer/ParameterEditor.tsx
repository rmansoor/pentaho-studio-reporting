/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Eye, Pencil, Plus, Trash2 } from 'lucide-react';
import { useEffect, useId, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { ParameterFields } from '@studio/common/report/ParameterFields';
import { fieldsApi, formulaApi, type DesignerDocument, type ReportParameter } from './designerApi';
import type { Op, Edited } from './ops';
import { ParameterPreview } from './ParameterPreview';
import { ParameterAssistant } from './ParameterAssistant';
import type { ProposedParameter } from './assistantApi';
import { applyOp, draftFor } from './parameterDraft';
import { elementsTexts as t } from '../i18n/elements';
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
  return <textarea aria-label={t('parameters.defaultValue')} rows={3} className={cx(input, 'h-auto py-1')} value={text} onChange={(e) => { setText(e.target.value); set(defaultsFrom(e.target.value, before)); }} />;
}

/** What the server says about a default formula (it checks it again on save). */
const checkFormula = (formula: string, signal?: AbortSignal) => formulaApi.check(formula, signal).then((r) => {
  if (!r.ok) throw new Error(r.error?.message ?? t('parameters.formulaInvalid'));
  return [t('parameters.formulaValid'), ...(r.notes ?? [])].join(' ');
});

export function ParameterEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const [ps, setPs] = useState<ReportParameter[]>([]);
  const [sel, setSel] = useState(0);
  const [opened, setOpened] = useState(0);
  const [previewing, setPreviewing] = useState(false);
  // CWBA-1009: the assistant's parameters in the list, wired into the query on Apply
  const [assisted, setAssisted] = useState<ProposedParameter[]>([]);
  useEffect(() => {
    if (open) {
      setPs(structuredClone(doc.parameters));
      setSel(0);
      setOpened((n) => n + 1);
      setPreviewing(false);
      setAssisted([]);
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  // CWBA-432: the columns of a list's query, offered for its value and label (a query not saved yet has none to offer)
  const columnList = useId();
  const listQuery = (open && ps[sel]?.class === LIST && ps[sel].query) || null;
  const columns = useQuery({
    queryKey: ['designerFields', doc.path, doc.fileVersion, listQuery, ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, listQuery), staleTime: Infinity, retry: false, enabled: !!listQuery,
  });
  if (!open) return null;
  // with the assistant's parameters, their lists' queries are part of the report from Apply on
  const pending = assisted.length ? draftFor(doc, assisted.filter((a) => ps.some((x) => x.name === a.name))).dataSources : null;
  const queries = (pending ?? doc.report.dataSources ?? []).flatMap((s) => s.queries);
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
    if (edit(applyOp(doc, ps, assisted)) !== false) onClose();
  };
  const preview = () => {
    if (previewing) return setPreviewing(false);
    const why = parametersReason(ps, queries);
    if (why) return toast(why, 'error');
    setPreviewing(true);
  };
  const fattr = (name: string) => attr(p, name) ?? '';
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={t('parameters.title')} width={980}
      description={t('parameters.description')}
      footer={<>
        <Button variant="ghost" className="mr-auto" onClick={preview}>{previewing ? <><Pencil size={13} /> {t('parameters.edit')}</> : <><Eye size={13} /> {t('parameters.preview')}</>}</Button>
        <Button variant="ghost" onClick={onClose}>{t('parameters.cancel')}</Button><Button onClick={apply}>{t('parameters.apply')}</Button>
      </>}>
      {previewing ? <ParameterPreview path={doc.path} fileVersion={doc.fileVersion} parameters={ps} queries={(doc.report.dataSources ?? []).map((s) => s.queries)} /> : (<>
      <ParameterAssistant doc={doc} taken={ps.map((x) => x.name)} onAdd={(proposed) => {
        const all = [...assisted.filter((a) => !proposed.some((p) => p.name === a.name)), ...proposed];
        const added = draftFor(doc, all).parameters.filter((p) => proposed.some((x) => x.name === p.name));
        setAssisted(all);
        setPs([...ps, ...added]);
        setSel(ps.length);
        toast(t('parameters.assistantAdded', { count: added.length }), 'ok');
      }} />
      <div className="grid grid-cols-[230px_minmax(0,1fr)] gap-4">
        <section aria-label={t('parameters.list')} className="flex flex-col gap-1">
          <div className="flex gap-1">
            <Button size="sm" variant="ghost" onClick={() => { setPs([...ps, newParameter('plain', ps.map((x) => x.name))]); setSel(ps.length); }}><Plus size={13} /> {t('parameters.plain')}</Button>
            <Button size="sm" variant="ghost" onClick={() => { setPs([...ps, newParameter('list', ps.map((x) => x.name), queries[0])]); setSel(ps.length); }}><Plus size={13} /> {t('parameters.listKind')}</Button>
          </div>
          <ul role="listbox" aria-label={t('parameters.title')} className="flex flex-col">
            {ps.map((x, i) => (
              <li key={i} role="option" aria-selected={i === sel} onClick={() => setSel(i)}
                className={cx('flex cursor-pointer items-center gap-1 rounded px-2 py-1 text-sm', i === sel ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                <span className="min-w-0 flex-1 truncate">{x.name || t('parameters.noName')}</span>
                <span className="text-xs text-ink-faint">{t(`parameters.kinds.${x.class === LIST ? 'list' : x.class === PLAIN ? 'plain' : 'other'}`)}</span>
              </li>
            ))}
          </ul>
          {p && (
            <div className="flex gap-1">
              <button aria-label={t('parameters.moveUp')} disabled={sel === 0} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(-1)}><ArrowUp size={13} /></button>
              <button aria-label={t('parameters.moveDown')} disabled={sel === ps.length - 1} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(1)}><ArrowDown size={13} /></button>
              <button aria-label={t('parameters.delete', { name: p.name })} className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger"
                onClick={() => { setPs(ps.filter((_, i) => i !== sel)); setSel(Math.max(0, sel - 1)); }}><Trash2 size={13} /></button>
            </div>
          )}
        </section>
        {!p ? <p className="text-sm text-ink-faint">{t('parameters.none')}</p> : !editable ? (
          <p className="text-sm text-ink-soft">{t('parameters.kept', { name: p.name, kind: p.class.split('.').pop() })}</p>
        ) : (
          <section aria-label={t('parameters.section', { name: p.name })} className="grid grid-cols-2 gap-3">
            <label className={label}>{t('parameters.name')}<input aria-label={t('parameters.name')} className={input} value={p.name} onChange={(e) => set({ ...p, name: e.target.value })} /></label>
            <label className={label}>{t('parameters.valueType')}
              <select aria-label={t('parameters.valueType')} className={input} value={et.type} onChange={(e) => setType(e.target.value, et.multi)}>
                {VALUE_TYPES.map(([v, k]) => <option key={v} value={v}>{t(`parameters.types.${k}`)}</option>)}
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
                checkFormula={checkFormula} formulaHint={t('parameters.formulaHint')} />
            </div>
            <div className="col-span-2 flex flex-wrap gap-4 text-sm">
              <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('hidden') === 'true'} onChange={(e) => set(withAttr(p, 'hidden', e.target.checked ? 'true' : null))} /> {t('parameters.hidden')}</label>
            </div>
            {p.class === LIST && (
              <>
                <label className={label}>{t('parameters.valuesFrom')}
                  <select aria-label={t('parameters.query')} className={input} value={p.query ?? ''} onChange={(e) => set({ ...p, query: e.target.value })}>
                    {!queries.includes(p.query ?? '') && <option value={p.query ?? ''}>{p.query || t('parameters.choose')}</option>}
                    {queries.map((q) => <option key={q} value={q}>{q}</option>)}
                  </select>
                </label>
                <label className={label}>{t('parameters.visibleItems')}<input aria-label={t('parameters.visibleItems')} inputMode="numeric" className={input} value={fattr('parameter-visible-items')} onChange={(e) => set(withAttr(p, 'parameter-visible-items', e.target.value))} /></label>
                <datalist id={columnList}>{(columns.data?.fields ?? []).filter((f) => f.source === 'table').map((f) => <option key={f.name} value={f.name}>{f.label}</option>)}</datalist>
                <label className={label}>{t('parameters.valueColumn')}<input aria-label={t('parameters.valueColumn')} list={columnList} className={input} value={p.keyColumn ?? ''} onChange={(e) => set({ ...p, keyColumn: e.target.value })} /></label>
                <label className={label}>{t('parameters.labelColumn')}<input aria-label={t('parameters.labelColumn')} list={columnList} className={input} value={p.textColumn ?? ''} onChange={(e) => set({ ...p, textColumn: e.target.value })} /></label>
                <div className="col-span-2 flex flex-wrap gap-4 text-sm">
                  <label className="flex items-center gap-1"><input type="checkbox" checked={p.strict !== false} onChange={(e) => set({ ...p, strict: e.target.checked })} /> {t('parameters.strict')}</label>
                  <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('re-evaluate-on-failed-values') === 'true'} onChange={(e) => set(withAttr(p, 're-evaluate-on-failed-values', e.target.checked ? 'true' : null))} /> {t('parameters.reevaluate')}</label>
                  <label className="flex items-center gap-1"><input type="checkbox" checked={fattr('autofill-selection') === 'true'} onChange={(e) => set(withAttr(p, 'autofill-selection', e.target.checked ? 'true' : null))} /> {t('parameters.autofill')}</label>
                </div>
              </>
            )}
            <label className={label}>{t('parameters.defaultValue')}{et.multi ? t('parameters.onePerLine') : ''}
              {et.multi
                ? <DefaultLines key={`${opened}/${sel}/${ps.length}`} p={p} set={(defaultValue) => set({ ...p, defaultValue })} />
                : <input aria-label={t('parameters.defaultValue')} className={input} value={defaultText(p)} placeholder={et.type.includes('Date') || et.type.includes('Timestamp') ? 'yyyy-MM-dd' : ''} onChange={(e) => set({ ...p, defaultValue: defaultFrom(e.target.value) })} />}
            </label>
            <label className={label}>{t('parameters.dataFormat')}<input aria-label={t('parameters.dataFormat')} className={input} value={fattr('data-format')} placeholder={et.type.includes('Date') ? 'yyyy-MM-dd' : '#,##0.00'} onChange={(e) => set(withAttr(p, 'data-format', e.target.value))} /></label>
            <label className={label}>{t('parameters.postFormula')}<input aria-label={t('parameters.postFormula')} className={cx(input, 'font-mono text-xs')} value={fattr('post-processor-formula')} onChange={(e) => set(withAttr(p, 'post-processor-formula', e.target.value))} /></label>
            {(et.type.includes('Date') || et.type.includes('Timestamp')) && (
              <label className={label}>{t('parameters.timeZone')}
                <select aria-label={t('parameters.timeZone')} className={input} value={fattr('timezone')} onChange={(e) => set(withAttr(p, 'timezone', e.target.value))}>
                  <option value="">{t('parameters.zoneDefault')}</option><option value="server">{t('parameters.zoneServer')}</option><option value="client">{t('parameters.zoneViewer')}</option><option value="utc">UTC</option>
                  {fattr('timezone') && !['server', 'client', 'utc'].includes(fattr('timezone')) && <option value={fattr('timezone')}>{fattr('timezone')}</option>}
                </select>
              </label>
            )}
            <p className="col-span-2 text-xs text-ink-faint">{t('parameters.noQueries')}</p>
          </section>
        )}
      </div>
      </>)}
    </Modal>
  );
}
