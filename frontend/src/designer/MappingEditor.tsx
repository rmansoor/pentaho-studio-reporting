import { Plus, Trash2 } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useId, useState } from 'react';
import { Button, Modal, toast } from '@studio/common/components/ui';
import { fieldsApi, type DesignerDocument, type ParameterMapping, type ReportField } from './designerApi';
import { isUnsaved, mappingsReason, parentReport, passesAll } from './subreports';
import type { Op, Edited } from './ops';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const EVERY: ParameterMapping = { name: '*', alias: '*' };

/**
 * RD-6.2 (CWBA-258): what the open sub-report imports from its parent and exports to it. The fields to choose from are
 * the saved report's; a name can also be typed, for one that isn't saved yet.
 */
export function MappingEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const own = doc.report;
  const parent = parentReport(doc);
  const [imports, setImports] = useState<ParameterMapping[]>([]);
  const [exports, setExports] = useState<ParameterMapping[]>([]);
  useEffect(() => {
    if (open) {
      setImports(structuredClone(own.inputMappings ?? []));
      setExports(structuredClone(own.exportMappings ?? []));
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const parentId = parent && parent.id !== doc.whole?.report.id ? parent.id : undefined;
  const fieldsOf = (query: string | undefined, report: string | undefined) => ({
    queryKey: ['designerFields', doc.path, doc.fileVersion, query ?? null, report ?? ''],
    queryFn: ({ signal }: { signal: AbortSignal }) => fieldsApi.get(doc.path, signal, query ?? null, report),
    enabled: open && !isUnsaved(report), staleTime: Infinity, retry: false,
  });
  const theirs = useQuery(fieldsOf(parent?.query, parentId));
  const ours = useQuery(fieldsOf(own.query, doc.focus));
  if (!open) return null;
  const apply = () => {
    const why = mappingsReason(imports, true, own.inputMappings) ?? mappingsReason(exports, false, own.exportMappings);
    if (why) return toast(why, 'error');
    if (JSON.stringify([imports, exports]) === JSON.stringify([own.inputMappings ?? [], own.exportMappings ?? []])) return onClose();
    afterEdit(edit({ kind: 'mappings', id: own.id, inputMappings: imports, exportMappings: exports }), onClose);
  };
  const unread = theirs.error || ours.error || isUnsaved(doc.focus) || isUnsaved(parentId);
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Sub-report parameters" width={720}
      description="Import a field of the parent to use it in this sub-report, for example as ${NAME} in its query. Export one to use it in the parent, after the sub-report."
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply}>Apply</Button></>}>
      <div className="flex flex-col gap-5">
        {unread && <p className="text-xs text-ink-faint">Some fields can't be listed until the report is saved and its queries run; type their names.</p>}
        <Mappings title="Imports" every="Import every field of the parent" list={imports} set={setImports}
          from={{ label: "Parent's field", key: 'name', fields: theirs.data?.fields }} to={{ label: 'Name in this sub-report', key: 'alias' }} />
        {/* the engine passes an export on under its own name, and doesn't export every field */}
        <Mappings title="Exports" list={exports} set={setExports}
          from={{ label: "This sub-report's field", key: 'alias', fields: ours.data?.fields }} to={{ label: 'Name in the parent', key: 'name' }} />
      </div>
    </Modal>
  );
}

interface Side { label: string; key: 'name' | 'alias'; fields?: ReportField[] }

function Mappings({ title, every, list, set, from, to }: { title: string; every?: string; list: ParameterMapping[]; set: (l: ParameterMapping[]) => void; from: Side; to: Side }) {
  const choices = useId();
  const all = !!every && passesAll(list);
  /** Only imports have a name of their own; an export the file already renames is shown as it is. */
  const named = !!every || list.some((m) => m.name !== m.alias);
  const change = (i: number, patch: Partial<ParameterMapping>) => set(list.map((m, j) => (j === i ? { ...m, ...patch } : m)));
  /** Choosing a field names the other side after it, unless that has a name of its own. A system value needs another name. */
  const choose = (i: number, value: string) => {
    const m = list[i];
    if (!every) return change(i, m.name === m.alias ? { name: value, alias: value } : { [from.key]: value });
    const follows = !m[to.key] || m[to.key] === m[from.key] || m[to.key] === m[from.key].replace(/^env::/, '');
    change(i, { [from.key]: value, ...(follows ? { [to.key]: value.replace(/^env::/, '') } : {}) });
  };
  return (
    <section aria-label={title} className="flex flex-col gap-2">
      <h3 className="text-xs font-semibold text-ink">{title}</h3>
      {every && <label className="flex items-center gap-1 text-sm"><input type="checkbox" checked={all} onChange={(e) => set(e.target.checked ? [EVERY, ...list] : list.filter((m) => !(m.name === '*' && m.alias === '*')))} /> {every}</label>}
      {/* with every field passed, the engine doesn't look at the others */}
      {all && list.length > 1 && <p className="text-xs text-ink-faint">The ones below aren't used while every field is passed.</p>}
      {list.some((m) => !(m.name === '*' && m.alias === '*')) && (
        <div className="grid grid-cols-[minmax(0,1fr)_minmax(0,1fr)_28px] items-center gap-2">
          <span className="text-xs text-ink-soft">{from.label}</span><span className="text-xs text-ink-soft">{named && to.label}</span><span />
          {list.map((m, i) => (m.name === '*' && m.alias === '*' ? null : (
            <div key={i} className="contents">
              <input aria-label={`${from.label} ${i + 1}`} list={choices} className={input} value={m[from.key]} onChange={(e) => choose(i, e.target.value)} />
              {every || m.name !== m.alias ? <input aria-label={`${to.label} ${i + 1}`} className={input} value={m[to.key]} onChange={(e) => change(i, { [to.key]: e.target.value })} /> : <span />}
              <button aria-label={`Delete ${m[to.key] || 'the row'}`} title="Delete" className="rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger" onClick={() => set(list.filter((_, j) => j !== i))}><Trash2 size={13} /></button>
            </div>
          )))}
        </div>
      )}
      <datalist id={choices}>{(from.fields ?? []).map((f) => <option key={f.name} value={f.name}>{f.label ?? ''}</option>)}</datalist>
      {!all && <div><Button size="sm" variant="ghost" onClick={() => set([...list, { name: '', alias: '' }])}><Plus size={13} /> {title === 'Imports' ? 'Import' : 'Export'}</Button></div>}
    </section>
  );
}
