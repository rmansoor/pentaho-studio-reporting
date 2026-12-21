import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import type { DesignerElement } from './designerApi';
import { DRILL_TYPES, linkOf, linkOps, linkReason, type LinkKind, type LinkSpec } from './links';
import type { Op, Edited } from './ops';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';
const KINDS: [LinkKind, string][] = [
  ['none', 'No link'],
  ['report', 'A report or Studio content (drill-down)'],
  ['url', 'A web address'],
  ['formula', 'A formula'],
];

/**
 * RD-7.3 (CWBA-261): an element's link: a drill-down to a report or Studio content with parameters from the row
 * (fields or formulas), a fixed web address, or a formula; its tooltip and the window it opens in.
 */
export function LinkDialog({ el, fields, open, edit, onClose }: { el: DesignerElement; fields: string[]; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const [spec, setSpec] = useState<LinkSpec>(() => linkOf(el));
  const [browse, setBrowse] = useState(false);
  useEffect(() => {
    if (open) setSpec(linkOf(el));
  }, [open, el]);
  if (!open) return null;
  const set = (patch: Partial<LinkSpec>) => setSpec({ ...spec, ...patch });
  const apply = () => {
    const why = linkReason(spec);
    if (why) return toast(why, 'error');
    const ops = linkOps(el, spec);
    if (!ops.length) return onClose();
    if (edit({ kind: 'batch', ops }) !== false) onClose();
  };
  const windowChoice = ['', '_blank', '_parent', '_top'].includes(spec.window) ? spec.window : 'named';
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title="Link" width={640}
      description="Where clicking this element goes, in HTML and PDF output. The server checks every link when the report is saved."
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply}>Apply</Button></>}>
      <div className="flex flex-col gap-3">
        <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">Goes to</legend>
          {KINDS.map(([k, l]) => <label key={k} className="flex items-center gap-1"><input type="radio" name="link-kind" checked={spec.kind === k} onChange={() => set({ kind: k })} /> {l}</label>)}
        </fieldset>
        {spec.kind === 'report' && (
          <>
            <div className={label}>Report or Studio content
              <div className="flex gap-1">
                <input aria-label="Target" className={cx(input, 'font-mono text-[12px]')} value={spec.path} placeholder="/public/Steel Wheels/Reports/Inventory.prpt" onChange={(e) => set({ path: e.target.value })} />
                <Button size="sm" variant="ghost" onClick={() => setBrowse(true)}>Browse…</Button>
              </div>
            </div>
            <div className={label}>Parameters
              <table className="w-full text-sm">
                <tbody>
                  {spec.params.map((p, i) => (
                    <tr key={i}>
                      <td className="pr-1"><input aria-label={`Parameter ${i + 1} name`} className={input} value={p.name} placeholder="Region" onChange={(e) => set({ params: spec.params.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} /></td>
                      <td className="pr-1"><input aria-label={`Parameter ${i + 1} value`} list="link-fields" className={cx(input, 'font-mono text-[12px]')} value={p.value} placeholder="[REGION]" onChange={(e) => set({ params: spec.params.map((x, j) => (j === i ? { ...x, value: e.target.value } : x)) })} /></td>
                      <td><button aria-label={`Remove parameter ${i + 1}`} className="rounded p-1 text-ink-faint hover:text-danger" onClick={() => set({ params: spec.params.filter((_, j) => j !== i) })}><Trash2 size={13} /></button></td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <datalist id="link-fields">{fields.map((f) => <option key={f} value={`[${f}]`} />)}</datalist>
              <div><Button size="sm" variant="ghost" onClick={() => set({ params: [...spec.params, { name: '', value: '' }] })}><Plus size={13} /> Parameter</Button></div>
              <span className="text-[11px] text-ink-faint">A value is a field such as [REGION], text in quotes, or any formula.</span>
            </div>
          </>
        )}
        {spec.kind === 'url' && (
          <label className={label}>Web address<input aria-label="Web address" className={cx(input, 'font-mono text-[12px]')} value={spec.url} placeholder="https://example.com/orders" onChange={(e) => set({ url: e.target.value })} /></label>
        )}
        {spec.kind === 'formula' && (
          <label className={label}>Formula<input aria-label="Link formula" className={cx(input, 'font-mono text-[12px]')} value={spec.formula} placeholder='="https://example.com/?id=" & [ID]' onChange={(e) => set({ formula: e.target.value })} />
            <span className="text-[11px] text-ink-faint">It must start with fixed text such as "https://" or "/", or be a DRILLDOWN().</span>
          </label>
        )}
        {spec.kind !== 'none' && (
          <div className="grid grid-cols-2 gap-3">
            <label className={label}>Tooltip<input aria-label="Tooltip" className={input} value={spec.title} onChange={(e) => set({ title: e.target.value })} /></label>
            <label className={label}>Opens in
              <select aria-label="Opens in" className={input} value={windowChoice} onChange={(e) => set({ window: e.target.value === 'named' ? 'report' : e.target.value })}>
                <option value="">The same window</option>
                <option value="_blank">A new window</option>
                <option value="_parent">The parent frame</option>
                <option value="_top">The whole window</option>
                <option value="named">A named window…</option>
              </select>
            </label>
            {windowChoice === 'named' && <label className={label}>Window name<input aria-label="Window name" className={input} value={spec.window} onChange={(e) => set({ window: e.target.value })} /></label>}
          </div>
        )}
      </div>
      <FileDialog open={browse} onOpenChange={setBrowse} mode="open" extensions={DRILL_TYPES} title="Link to a report or Studio content"
        onChoose={(p) => { setBrowse(false); set({ path: p }); }} />
    </Modal>
  );
}
