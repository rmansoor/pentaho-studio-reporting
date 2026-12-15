import { ArrowDown, ArrowUp, Plus, Trash2, X } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { fieldsApi, type DesignerDocument } from './designerApi';
import { groupChain, groupsReason, newGroup, regroup, specsOf, type GroupSpec } from './groups';
import { isUnsaved } from './subreports';
import type { Op } from './ops';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * RD-5.1 (CWBA-254): the report's groups, outermost first: add, remove and reorder them (the order is the nesting),
 * the fields each breaks on, and their header and footer options. The query sorts the rows; groups only compare.
 */
export function GroupEditor({ doc, open, edit, onClose }: { doc: DesignerDocument; open: boolean; edit: (op: Op) => boolean | void; onClose: () => void }) {
  const [specs, setSpecs] = useState<GroupSpec[]>([]);
  const [sel, setSel] = useState(0);
  const [adding, setAdding] = useState('');
  const active = doc.report.query ?? null;
  const fields = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), enabled: open, staleTime: Infinity, retry: false });
  useEffect(() => {
    if (open) {
      setSpecs(specsOf(doc.report));
      setSel(0);
      setAdding('');
    }
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!open) return null;
  // RD-6.1: a new sub-report keeps its one group until the report is saved
  const unsaved = isUnsaved(doc.focus);
  const editable = !!groupChain(doc.report) && !unsaved;
  const s = specs[sel];
  const set = (patch: Partial<GroupSpec>) => setSpecs(specs.map((x, i) => (i === sel ? { ...x, ...patch } : x)));
  const move = (d: number) => {
    const j = sel + d;
    if (j < 0 || j >= specs.length) return;
    const n = [...specs];
    [n[sel], n[j]] = [n[j], n[sel]];
    setSpecs(n);
    setSel(j);
  };
  const choices = (fields.data?.fields ?? []).filter((f) => f.source !== 'environment' && !s?.fields.includes(f.name));
  const apply = () => {
    const why = groupsReason(specs);
    if (why) return toast(why, 'error');
    if (JSON.stringify(specs) === JSON.stringify(specsOf(doc.report))) return onClose();
    if (edit({ kind: 'groups', report: doc.report.id, rootGroup: regroup(doc.report, specs) }) !== false) onClose();
  };
  const check = (key: keyof GroupSpec, text: string) => s && (
    <label className="flex items-center gap-1"><input type="checkbox" checked={s[key] as boolean} onChange={(e) => set({ [key]: e.target.checked })} /> {text}</label>
  );
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Groups" width={820}
      description="Outermost first: each group nests the next. A group starts again when its fields' values change, so sort the query by the same fields."
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply} disabled={!editable}>Apply</Button></>}>
      {!editable ? <p className="text-sm text-ink-soft">{unsaved ? 'Save the report first: a new sub-report keeps its one group until then.' : "This report's groups (a crosstab) can't be changed on the web yet. Edit them in Report Designer."}</p> : (
      <div className="grid grid-cols-[230px_minmax(0,1fr)] gap-4">
        <section aria-label="Group list" className="flex flex-col gap-1">
          <div><Button size="sm" variant="ghost" onClick={() => { setSpecs([...specs, newGroup(specs.map((x) => x.name))]); setSel(specs.length); }}><Plus size={13} /> Group</Button></div>
          <ul role="listbox" aria-label="Groups" className="flex flex-col">
            {specs.map((x, i) => (
              <li key={x.id} role="option" aria-selected={i === sel} onClick={() => setSel(i)} style={{ paddingLeft: 8 + i * 10 }}
                className={cx('flex cursor-pointer items-center gap-1 rounded py-1 pr-2 text-sm', i === sel ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>
                <span className="min-w-0 flex-1 truncate">{x.name || '(no name)'}</span>
                <span className="truncate text-[10px] text-ink-faint">{x.fields.join(', ') || 'whole report'}</span>
              </li>
            ))}
          </ul>
          {s && (
            <div className="flex gap-1">
              <button aria-label="Move out" title="Move out (up)" disabled={sel === 0} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(-1)}><ArrowUp size={13} /></button>
              <button aria-label="Move in" title="Move in (down)" disabled={sel === specs.length - 1} className="rounded p-1 text-ink-faint hover:bg-sunken disabled:opacity-30" onClick={() => move(1)}><ArrowDown size={13} /></button>
              <button aria-label={`Delete ${s.name || 'the group'}`} title="Delete the group, with its header and footer" disabled={specs.length === 1}
                className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken hover:text-danger disabled:opacity-30"
                onClick={() => { setSpecs(specs.filter((_, i) => i !== sel)); setSel(Math.max(0, sel - 1)); }}><Trash2 size={13} /></button>
            </div>
          )}
        </section>
        {s && (
          <section aria-label={`Group ${s.name}`} className="flex flex-col gap-3">
            <label className={label}>Name<input aria-label="Name" className={input} value={s.name} onChange={(e) => set({ name: e.target.value })} /></label>
            <div className={label}>
              Fields
              <ul aria-label="Group fields" className="flex flex-wrap gap-1">
                {s.fields.length === 0 && <li className="text-xs text-ink-faint">None: one group for the whole report</li>}
                {s.fields.map((f) => (
                  <li key={f} className="flex items-center gap-1 rounded border border-line px-1.5 py-0.5 font-mono text-[11px] text-ink">
                    {f}<button aria-label={`Remove ${f}`} className="text-ink-faint hover:text-danger" onClick={() => set({ fields: s.fields.filter((x) => x !== f) })}><X size={11} /></button>
                  </li>
                ))}
              </ul>
              <div className="flex gap-1">
                <select aria-label="Add a field" className={input} value={adding} onChange={(e) => setAdding(e.target.value)}>
                  <option value="">{fields.isLoading ? 'Reading the fields…' : 'Choose a field'}</option>
                  {choices.map((f) => <option key={f.name} value={f.name}>{f.label ? `${f.label} (${f.name})` : f.name}</option>)}
                </select>
                <Button size="sm" variant="ghost" disabled={!adding} onClick={() => { set({ fields: [...s.fields, adding] }); setAdding(''); }}><Plus size={13} /> Add</Button>
              </div>
            </div>
            <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">Header</legend>
              {check('repeatHeader', 'Repeat on each page')}{check('stickyHeader', 'Sticky (in sub-reports too)')}{check('breakBefore', 'Page break before')}
            </fieldset>
            <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">Footer</legend>
              {check('repeatFooter', 'Repeat on each page')}{check('stickyFooter', 'Sticky (in sub-reports too)')}{check('breakAfter', 'Page break after')}
            </fieldset>
            <div className="text-sm">{check('keepTogether', 'Keep the group together on one page when it fits')}</div>
            {!s.id.startsWith('new:') && <p className="text-xs text-ink-faint">Deleting a group deletes its header and footer and what is in them.</p>}
          </section>
        )}
      </div>
      )}
    </Modal>
  );
}
