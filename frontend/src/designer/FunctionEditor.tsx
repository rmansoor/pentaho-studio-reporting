import { ArrowDown, ArrowUp, Lock, Plus, Trash2 } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { fieldsApi, metadataApi, type DesignerDocument, type ReportFunction } from './designerApi';
import { ExpressionProperty } from './ExpressionProperty';
import { functionsReason, infoOf, lockedReason, newFunction, offered, propertyRows, withProperty } from './functions';
import { specsOf } from './groups';
import type { Op } from './ops';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * RD-5.2 (CWBA-255): the report's functions and expressions: add any type the engine offers, edit each one's
 * properties (fields and groups chosen from the report's), rename, reorder and delete. One undo step.
 */
export function FunctionEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => boolean | void; onClose: () => void }) {
  const [list, setList] = useState<ReportFunction[]>([]);
  const [sel, setSel] = useState(0);
  const [adding, setAdding] = useState('');
  const [expert, setExpert] = useState(false);
  const md = useQuery({ queryKey: ['designerMetadata'], queryFn: ({ signal }) => metadataApi.get(signal), staleTime: Infinity, enabled: open });
  const active = doc.report.query ?? null;
  const fields = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), enabled: open, staleTime: Infinity, retry: false });
  useEffect(() => {
    if (open) {
      setList(structuredClone(doc.report.expressions ?? []));
      setSel(0);
      setAdding('');
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const types = useMemo(() => offered(md.data), [md.data]);
  if (!open) return null;
  const f = list[sel];
  const info = f ? infoOf(md.data, f.class) : undefined;
  const locked = f ? lockedReason(f, info) : null;
  const set = (next: ReportFunction) => setList(list.map((x, i) => (i === sel ? next : x)));
  const move = (d: number) => {
    const j = sel + d;
    if (j < 0 || j >= list.length) return;
    const n = [...list];
    [n[sel], n[j]] = [n[j], n[sel]];
    setList(n);
    setSel(j);
  };
  // fields a function can read: the query's columns, parameters, system values and the other functions
  const fieldNames = [...new Set([
    ...(fields.data?.fields ?? []).filter((x) => x.source !== 'expression').map((x) => x.name),
    ...list.filter((x, i) => i !== sel && x.name).map((x) => x.name!),
  ])];
  const groupNames = specsOf(doc.report).map((g) => g.name).filter(Boolean);
  const add = () => {
    const t = types.find((x) => x.class === adding);
    if (!t) return;
    if (t.restricted) return toast(`${t.label}: ${t.restrictedReason ?? 'runs code on the server'}`, 'error');
    setList([...list, newFunction(t, list.map((x) => x.name ?? ''))]);
    setSel(list.length);
    setAdding('');
  };
  const apply = () => {
    const why = functionsReason(list, md.data);
    if (why) return toast(why, 'error');
    if (JSON.stringify(list) === JSON.stringify(doc.report.expressions ?? [])) return onClose();
    if (edit({ kind: 'functions', expressions: list, report: doc.focus ? doc.report.id : undefined }) !== false) onClose();
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Functions" width={900}
      description="The report's functions and expressions, computed in this order. Each one is a field the report can show, sort by or use in other formulas once saved."
      footer={<>
        <label className="mr-auto flex items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={expert} onChange={(e) => setExpert(e.target.checked)} /> Show expert properties</label>
        <Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply}>Apply</Button>
      </>}>
      <div className="grid grid-cols-[260px_minmax(0,1fr)] gap-4">
        <section aria-label="Function list" className="flex flex-col gap-1">
          <div className="flex gap-1">
            <select aria-label="Function type" className={input} value={adding} onChange={(e) => setAdding(e.target.value)}>
              <option value="">{md.isLoading ? 'Loading the types…' : 'Choose a type to add'}</option>
              {[...new Set(types.map((t) => t.group ?? 'Other'))].map((g) => (
                <optgroup key={g} label={g}>
                  {types.filter((t) => (t.group ?? 'Other') === g).map((t) => <option key={t.class} value={t.class}>{t.label}{t.restricted ? ' (restricted)' : ''}</option>)}
                </optgroup>
              ))}
            </select>
            <Button size="sm" variant="ghost" disabled={!adding} onClick={add} aria-label="Add the function"><Plus size={13} /></Button>
          </div>
          <ul role="listbox" aria-label="Functions" className="flex flex-col">
            {list.map((x, i) => (
              <li key={x.id ?? i} role="option" aria-selected={i === sel} onClick={() => setSel(i)}
                className={cx('flex cursor-pointer items-center gap-1 rounded px-2 py-1 text-sm', i === sel ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                <span className="min-w-0 flex-1 truncate">{x.name || '(no name)'}</span>
                {lockedReason(x, infoOf(md.data, x.class)) && <Lock size={11} className="text-ink-faint" aria-label="read-only" />}
                <span className="truncate text-[10px] text-ink-faint">{infoOf(md.data, x.class)?.label ?? x.class.split('.').pop()}</span>
              </li>
            ))}
          </ul>
          {list.length === 0 && <p className="text-xs text-ink-faint">No functions. Choose a type above to add one.</p>}
          {f && (
            <div className="flex gap-1">
              <button aria-label="Move up" disabled={sel === 0} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(-1)}><ArrowUp size={13} /></button>
              <button aria-label="Move down" disabled={sel === list.length - 1} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(1)}><ArrowDown size={13} /></button>
              <button aria-label={`Delete ${f.name ?? 'the function'}`} className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger"
                onClick={() => { setList(list.filter((_, i) => i !== sel)); setSel(Math.max(0, sel - 1)); }}><Trash2 size={13} /></button>
            </div>
          )}
        </section>
        {f && (
          <section aria-label={`Function ${f.name ?? ''}`} className="flex flex-col gap-3">
            <div className="text-xs text-ink-soft">{info?.label ?? f.class}{info?.description ? ` · ${info.description}` : ''}</div>
            <label className={label}>Name<input aria-label="Name" className={input} value={f.name ?? ''} disabled={!!locked} onChange={(e) => set({ ...f, name: e.target.value })} /></label>
            {locked ? <p className="text-sm text-ink-soft">{locked}. It is kept as it is; it can still be moved or deleted.</p> : (
              <div className="grid grid-cols-2 gap-3">{propertyRows(info, expert).map((p) => (
                <ExpressionProperty key={`${sel}-${p.name}`} id={`fn-${p.name}`} p={p} value={f.properties?.[p.name]} put={(v) => set(withProperty(f, p.name, v))} fields={fieldNames} groups={groupNames} />
              ))}</div>
            )}
          </section>
        )}
      </div>
    </Modal>
  );
}
