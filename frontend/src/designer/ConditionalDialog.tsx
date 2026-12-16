import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { conditionalApi, type ConditionalRule, type DesignerElement, type RuleStyle } from './designerApi';
import { appliedRules, applyOps, scopes } from './conditional';
import type { Op } from './ops';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const OPS: [string, string][] = [['GT', '>'], ['GTE', '≥'], ['LT', '<'], ['LTE', '≤'], ['EQ', '='], ['NEQ', '≠'], ['BETWEEN', 'between']];

/**
 * Conditional formatting (RD-2.5, CWBA-243): Quick report's rules (value, top/bottom, colour scale, arrows) on a
 * number field, compiled by the server into the field's style formulas (and the report's per-group min/max).
 */
export function ConditionalDialog({ open, el, report, path, edit, onClose }: {
  open: boolean; el: DesignerElement; report: DesignerElement; path: string; edit: (op: Op) => boolean | void; onClose: () => void;
}) {
  const [rules, setRules] = useState<ConditionalRule[]>([]);
  const options = scopes(report, el.id);
  const [scope, setScope] = useState(options[options.length - 1].group ?? '');
  const [busy, setBusy] = useState(false);
  /** What the field has already: shown when the dialog opens, and cleared when the new rules don't set it. */
  const [before, setBefore] = useState<ReturnType<typeof appliedRules>>({ rules: [], unread: [] });
  useEffect(() => {
    if (!open) return;
    const b = appliedRules(report, el);
    setBefore(b);
    setRules(b.rules.length || b.unread.length ? b.rules : [{ kind: 'value', op: 'LT', values: [0], style: { color: '#c62828' } }]);
    setScope(b.group === undefined ? options[options.length - 1].group ?? '' : b.group ?? '');
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const field = el.attributes[CORE]?.field;
  const set = (i: number, r: ConditionalRule) => setRules(rules.map((x, j) => (j === i ? r : x)));
  const apply = async () => {
    if (typeof field !== 'string') return;
    setBusy(true);
    try {
      const opt = options.find((o) => (o.group ?? '') === scope) ?? options[0];
      const fmt = el.attributes[CORE]?.['format-string'];
      const compiled = await conditionalApi.compile({ path, field, rules, group: opt.group, groupFields: opt.fields, format: typeof fmt === 'string' ? fmt : '' });
      if (edit({ kind: 'batch', ops: applyOps(report, el, compiled) }) !== false) {
        if (compiled.note) toast(compiled.note);
        onClose();
      }
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };
  const style = (i: number, s: RuleStyle, r: Extract<ConditionalRule, { style: RuleStyle }>) => (
    <span className="flex items-center gap-1.5 text-xs">
      <label className="flex items-center gap-1">Text <input type="color" aria-label="Text colour" value={s.color ?? '#000000'} onChange={(e) => set(i, { ...r, style: { ...s, color: e.target.value } })} /></label>
      <label className="flex items-center gap-1">Fill <input type="color" aria-label="Background" value={s.background ?? '#ffffff'} onChange={(e) => set(i, { ...r, style: { ...s, background: e.target.value } })} /></label>
      <label className="flex items-center gap-1"><input type="checkbox" checked={!!s.bold} onChange={(e) => set(i, { ...r, style: { ...s, bold: e.target.checked } })} /> Bold</label>
      <label className="flex items-center gap-1"><input type="checkbox" checked={!!s.italic} onChange={(e) => set(i, { ...r, style: { ...s, italic: e.target.checked } })} /> Italic</label>
    </span>
  );
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={`Conditional formatting: ${String(field ?? '')}`} width={720}
      description="The same rules as Quick report. For each style, the first rule that matches wins."
      footer={<>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button disabled={busy || (!rules.length && !before.rules.length && !before.unread.length) || typeof field !== 'string'} onClick={() => void apply()}>{busy ? 'Applying…' : 'Apply'}</Button>
      </>}>
      <label className="mb-3 flex items-center gap-2 text-xs">Compare values across
        <select aria-label="Scope" className="h-7 rounded-md border border-line px-1" value={scope} onChange={(e) => setScope(e.target.value)}>
          {options.map((o) => <option key={o.group ?? ''} value={o.group ?? ''}>{o.label}</option>)}
        </select>
      </label>
      {before.unread.length > 0 && <p role="status" className="mb-3 rounded-md bg-[#fdf3d8] px-2 py-1 text-xs text-[#7a5300]">Formulas on {before.unread.join(', ')} can't be shown as rules (a top/bottom rule per group, or a formula written by hand). A rule that sets the same style replaces them; the others stay, and can be removed with their ƒ button.</p>}
      <ol className="flex flex-col gap-2">
        {rules.map((r, i) => (
          <li key={i} className="flex flex-wrap items-center gap-2 rounded-md border border-line p-2 text-xs" data-rule={i}>
            <select aria-label="Rule" className="h-7 rounded-md border border-line px-1" value={r.kind} onChange={(e) => {
              const k = e.target.value as ConditionalRule['kind'];
              set(i, k === 'value' ? { kind: 'value', op: 'GT', values: [0], style: { bold: true } } : k === 'rank' ? { kind: 'rank', rank: { dir: 'top', n: 10, percent: false }, style: { bold: true } }
                : k === 'scale' ? { kind: 'scale', scale: { low: '#fde0dc', high: '#c8e6c9' } } : { kind: 'icons', icons: 'arrows' });
            }}>
              <option value="value">Value is</option><option value="rank">Top / bottom</option><option value="scale">Colour scale</option><option value="icons">Arrows</option>
            </select>
            {r.kind === 'value' && <>
              <select aria-label="Comparison" className="h-7 rounded-md border border-line px-1" value={r.op} onChange={(e) => set(i, { ...r, op: e.target.value as typeof r.op, values: e.target.value === 'BETWEEN' ? [r.values[0] ?? 0, r.values[1] ?? 100] : [r.values[0] ?? 0] })}>
                {OPS.map(([v, l]) => <option key={v} value={v}>{l}</option>)}
              </select>
              {r.values.map((v, k) => <input key={k} aria-label={`Value ${k + 1}`} type="number" className="h-7 w-24 rounded-md border border-line px-1" value={v} onChange={(e) => set(i, { ...r, values: r.values.map((x, j) => (j === k ? Number(e.target.value) : x)) })} />)}
              {style(i, r.style, r)}
            </>}
            {r.kind === 'rank' && <>
              <select aria-label="Top or bottom" className="h-7 rounded-md border border-line px-1" value={r.rank.dir} onChange={(e) => set(i, { ...r, rank: { ...r.rank, dir: e.target.value as 'top' | 'bottom' } })}><option value="top">Top</option><option value="bottom">Bottom</option></select>
              <input aria-label="How many" type="number" min={1} className="h-7 w-16 rounded-md border border-line px-1" value={r.rank.n} onChange={(e) => set(i, { ...r, rank: { ...r.rank, n: Number(e.target.value) } })} />
              <label className="flex items-center gap-1"><input type="checkbox" checked={r.rank.percent} onChange={(e) => set(i, { ...r, rank: { ...r.rank, percent: e.target.checked } })} /> %</label>
              {style(i, r.style, r)}
            </>}
            {r.kind === 'scale' && <>
              <label className="flex items-center gap-1">Low <input type="color" aria-label="Low colour" value={r.scale.low} onChange={(e) => set(i, { ...r, scale: { ...r.scale, low: e.target.value } })} /></label>
              <label className="flex items-center gap-1">High <input type="color" aria-label="High colour" value={r.scale.high} onChange={(e) => set(i, { ...r, scale: { ...r.scale, high: e.target.value } })} /></label>
            </>}
            {r.kind === 'icons' && <span className="text-ink-soft">▲ top third, ► middle, ▼ bottom third (green, amber, red)</span>}
            <button aria-label="Remove rule" className={cx('ml-auto text-ink-faint hover:text-danger')} onClick={() => setRules(rules.filter((_, j) => j !== i))}><Trash2 size={14} /></button>
          </li>
        ))}
      </ol>
      <Button size="sm" variant="ghost" className="mt-2" disabled={rules.length >= 10} onClick={() => setRules([...rules, { kind: 'value', op: 'GT', values: [0], style: { bold: true } }])}><Plus size={14} /> Add a rule</Button>
    </Modal>
  );
}
