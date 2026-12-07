import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import type { Op } from './ops';
import {
  CORE, ENCODINGS, OUTPUT_TYPES, PAPERS, PROPERTY_KEYS, type Orientation, type PageSetup, type ReportProperties, type Unit,
  fromUnit, pageOf, pageOp, pageReason, paperName, propertyOps, propertyReason, toUnit,
} from './reportSettings';

type Tab = 'general' | 'output' | 'page';
const LABELS: Record<string, string> = { title: 'Title', author: 'Author', description: 'Description', subject: 'Subject', keywords: 'Keywords' };
const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';

/**
 * Report properties (RD-2.6, CWBA-244): Report Designer's Report Properties and Page Setup in one dialog. General:
 * title, author, description, subject, keywords. Output: the preferred output (and whether it is locked) and the HTML
 * and CSV encodings. Page: paper (a preset or a custom size), orientation and margins, within the server's bounds.
 * Applying makes one undo step; the save sends it.
 */
export function ReportPropertiesDialog({ open, doc, edit, onClose }: {
  open: boolean; doc: DesignerDocument; edit: (op: Op) => boolean | void; onClose: () => void;
}) {
  const report = doc.report;
  const [tab, setTab] = useState<Tab>('general');
  const [props, setProps] = useState<ReportProperties>({});
  const [output, setOutput] = useState('');
  const [lock, setLock] = useState(false);
  const [page, setPage] = useState<PageSetup | null>(null);
  const [unit, setUnit] = useState<Unit>('in');
  const core = report.attributes[CORE] ?? {};
  useEffect(() => {
    if (!open) return;
    setProps({ ...(doc.properties ?? {}) });
    setOutput(typeof core['preferred-output-type'] === 'string' ? core['preferred-output-type'] : '');
    setLock(core['lock-preferred-output-type'] === 'true');
    setPage(pageOf(report));
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const original = pageOf(report);
  const pageChanged = !!page && !!original && JSON.stringify(page) !== JSON.stringify(original);
  const pageWhy = page && pageChanged ? pageReason(page) : null;
  const propWhy = PROPERTY_KEYS.map((k) => [k, propertyReason(k, props[k] ?? '')] as const).find(([, w]) => w);

  const applyAll = () => {
    if (propWhy) { setTab(propWhy[0].endsWith('Encoding') ? 'output' : 'general'); toast(`${LABELS[propWhy[0]] ?? 'Encoding'}: ${propWhy[1]}`, 'error'); return; }
    if (pageWhy) { setTab('page'); toast(pageWhy, 'error'); return; }
    const ops: Op[] = [...propertyOps(doc, props)];
    const attr = (name: string, value: string | undefined) => {
      const now = core[name];
      if ((typeof now === 'string' ? now : undefined) !== value) ops.push({ kind: 'attribute', id: report.id, ns: CORE, name, value });
    };
    attr('preferred-output-type', output || undefined);
    attr('lock-preferred-output-type', lock ? 'true' : undefined);
    if (page && pageChanged) ops.push(pageOp(report, page));
    if (!ops.length || edit(ops.length === 1 ? ops[0] : { kind: 'batch', ops }) !== false) onClose();
  };

  const len = (k: keyof PageSetup, label: string) => (
    <label className="flex flex-col gap-1 text-xs text-ink-soft">{label}
      <input type="number" step="any" aria-label={label} className={input} value={page ? toUnit(page[k] as number, unit) : ''}
        onChange={(e) => page && setPage({ ...page, [k]: e.target.value === '' ? Number.NaN : fromUnit(Number(e.target.value), unit) })} />
    </label>
  );
  const swapped = page && page.orientation !== 'portrait';
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title="Report properties" width={620}
      description="As Report Designer's Report Properties and Page Setup. Saved with the report."
      footer={<>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button onClick={applyAll}>Apply</Button>
      </>}>
      <div role="tablist" aria-label="Report properties" className="mb-3 flex gap-1 border-b border-line">
        {(['general', 'output', 'page'] as const).map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
            className={cx('-mb-px border-b-2 px-2 py-1 text-xs font-semibold uppercase tracking-wide', tab === t ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
            {t === 'general' ? 'General' : t === 'output' ? 'Output' : 'Page'}
          </button>
        ))}
      </div>
      {tab === 'general' && (
        <div className="flex flex-col gap-2">
          {(['title', 'author', 'subject', 'keywords'] as const).map((k) => (
            <label key={k} className="flex flex-col gap-1 text-xs text-ink-soft">{LABELS[k]}
              <input aria-label={LABELS[k]} className={input} maxLength={500} value={props[k] ?? ''} onChange={(e) => setProps({ ...props, [k]: e.target.value })} />
            </label>
          ))}
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Description
            <textarea aria-label="Description" rows={4} maxLength={10_000} className={cx(input, 'h-auto py-1')} value={props.description ?? ''} onChange={(e) => setProps({ ...props, description: e.target.value })} />
          </label>
        </div>
      )}
      {tab === 'output' && (
        <div className="flex flex-col gap-3">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">Preferred output
            <select aria-label="Preferred output" className={input} value={output} onChange={(e) => setOutput(e.target.value)}>
              {OUTPUT_TYPES.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              {output && !OUTPUT_TYPES.some(([v]) => v === output) && <option value={output}>{output}</option>}
            </select>
          </label>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={lock} disabled={!output} onChange={(e) => setLock(e.target.checked)} /> Lock it (viewers can’t choose another output)</label>
          {(['htmlEncoding', 'csvEncoding'] as const).map((k) => (
            <label key={k} className="flex flex-col gap-1 text-xs text-ink-soft">{k === 'htmlEncoding' ? 'HTML encoding' : 'CSV encoding'}
              <select aria-label={k === 'htmlEncoding' ? 'HTML encoding' : 'CSV encoding'} className={input} value={props[k] ?? ''} onChange={(e) => setProps({ ...props, [k]: e.target.value })}>
                <option value="">(server default)</option>
                {ENCODINGS.map((x) => <option key={x} value={x}>{x}</option>)}
                {props[k] && !ENCODINGS.includes(props[k]!) && <option value={props[k]}>{props[k]} (from Report Designer)</option>}
              </select>
            </label>
          ))}
          <p className="text-xs text-ink-faint">Time zones are set per parameter (the parameter editor comes with RD-5).</p>
        </div>
      )}
      {tab === 'page' && (
        page === null
          ? <p className="text-sm text-ink-soft">This report has a different page format for some pages; change its page setup in Report Designer.</p>
          : page && (
            <div className="flex flex-col gap-3">
              <div className="grid grid-cols-3 gap-2">
                <label className="flex flex-col gap-1 text-xs text-ink-soft">Paper
                  <select aria-label="Paper" className={input} value={paperName(page)} onChange={(e) => {
                    const p = PAPERS.find((x) => x.name === e.target.value);
                    if (p) setPage({ ...page, width: p.width, height: p.height });
                  }}>
                    {PAPERS.map((p) => <option key={p.name} value={p.name}>{p.name}</option>)}
                    <option value="Custom">Custom</option>
                  </select>
                </label>
                <label className="flex flex-col gap-1 text-xs text-ink-soft">Orientation
                  <select aria-label="Orientation" className={input} value={page.orientation} onChange={(e) => setPage({ ...page, orientation: e.target.value as Orientation })}>
                    <option value="portrait">Portrait</option>
                    <option value="landscape">Landscape</option>
                    <option value="reverse-landscape">Reverse landscape</option>
                  </select>
                </label>
                <label className="flex flex-col gap-1 text-xs text-ink-soft">Units
                  <select aria-label="Units" className={input} value={unit} onChange={(e) => setUnit(e.target.value as Unit)}>
                    <option value="in">inches</option><option value="mm">millimetres</option><option value="pt">points</option>
                  </select>
                </label>
              </div>
              <div className="grid grid-cols-2 gap-2">{len('width', 'Paper width')}{len('height', 'Paper height')}</div>
              <div className="grid grid-cols-4 gap-2">{len('top', 'Top margin')}{len('bottom', 'Bottom margin')}{len('left', 'Left margin')}{len('right', 'Right margin')}</div>
              <p className="text-xs text-ink-faint">Sizes and margins are of the paper as it is fed{swapped ? '; landscape turns the page, so the paper’s width runs down the page' : ''}. Paper is 1 to 200 inches a side, with at least half an inch left to print on.</p>
              {pageWhy && <p role="alert" className="text-xs text-danger">{pageWhy}</p>}
            </div>
          )
      )}
    </Modal>
  );
}
