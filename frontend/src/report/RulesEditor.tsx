import { ArrowDown, ArrowUp, Bold, Italic, Trash2 } from 'lucide-react';
import { Button, IconButton, Select, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { CondRule } from '@studio/common/lib/types';

const OPS: { value: NonNullable<CondRule['op']>; label: string }[] = [
  { value: 'GT', label: '>' }, { value: 'GTE', label: '≥' }, { value: 'LT', label: '<' }, { value: 'LTE', label: '≤' },
  { value: 'EQ', label: '=' }, { value: 'NEQ', label: '≠' }, { value: 'BETWEEN', label: 'between' },
];
const KINDS: { value: CondRule['kind']; label: string }[] = [
  { value: 'value', label: 'Value is…' }, { value: 'rank', label: 'Top / bottom' }, { value: 'scale', label: 'Colour scale' }, { value: 'icons', label: 'Arrows' },
];

/** Starting point for each kind of rule. */
export function newRule(kind: CondRule['kind']): CondRule {
  switch (kind) {
    case 'rank': return { id: uid('r'), kind, rank: { dir: 'top', n: 10, percent: true }, style: { bold: true } };
    case 'scale': return { id: uid('r'), kind, scale: { low: '#fde0dc', high: '#c8e6c9' } };
    case 'icons': return { id: uid('r'), kind, icons: 'arrows' };
    default: return { id: uid('r'), kind: 'value', op: 'LT', values: [0], style: { color: '#c62828' } };
  }
}
export const PRESETS: { label: string; rule: () => CondRule }[] = [
  { label: 'Negatives red', rule: () => newRule('value') },
  { label: 'Top 10% bold', rule: () => newRule('rank') },
];

/** CWBA-95: conditional formatting rules for one numeric column. The first matching rule wins per style. */
export function RulesEditor({ rules, onChange }: { rules: CondRule[]; onChange: (r: CondRule[] | undefined) => void }) {
  const set = (next: CondRule[]) => onChange(next.length ? next : undefined);
  const patch = (i: number, p: Partial<CondRule>) => set(rules.map((r, j) => (j === i ? { ...r, ...p } : r)));
  const move = (i: number, d: number) => { const n = [...rules]; [n[i], n[i + d]] = [n[i + d], n[i]]; set(n); };
  return (
    <div className="mt-3">
      <span className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">Conditional formatting</span>
      {rules.map((r, i) => (
        <div key={r.id} className="mb-2 space-y-1 rounded-md border border-line p-2 text-xs" data-testid="cf-rule">
          <div className="flex items-center gap-1">
            <Select value={r.kind} onChange={(k) => patch(i, { ...newRule(k as CondRule['kind']), id: r.id })} options={KINDS} />
            <span className="flex-1" />
            <IconButton label="Move up" disabled={i === 0} onClick={() => move(i, -1)}><ArrowUp size={13} /></IconButton>
            <IconButton label="Move down" disabled={i === rules.length - 1} onClick={() => move(i, 1)}><ArrowDown size={13} /></IconButton>
            <IconButton label="Delete rule" onClick={() => set(rules.filter((_, j) => j !== i))}><Trash2 size={13} /></IconButton>
          </div>
          {r.kind === 'value' && (
            <div className="flex items-center gap-1">
              <Select value={r.op ?? 'GT'} onChange={(op) => patch(i, { op: op as CondRule['op'] })} options={OPS} />
              <input type="number" aria-label="Value" className={inputCls} value={r.values?.[0] ?? 0} onChange={(e) => patch(i, { values: [Number(e.target.value), ...(r.values?.slice(1) ?? [])] })} />
              {r.op === 'BETWEEN' && <input type="number" aria-label="And" className={inputCls} value={r.values?.[1] ?? 0} onChange={(e) => patch(i, { values: [r.values?.[0] ?? 0, Number(e.target.value)] })} />}
            </div>
          )}
          {r.kind === 'rank' && (
            <div className="flex items-center gap-1">
              <Select value={r.rank?.dir ?? 'top'} onChange={(dir) => patch(i, { rank: { ...(r.rank ?? { n: 10, percent: true }), dir: dir as 'top' | 'bottom' } })} options={[{ value: 'top', label: 'Top' }, { value: 'bottom', label: 'Bottom' }]} />
              <input type="number" min={1} aria-label="How many" className={inputCls} value={r.rank?.n ?? 10} onChange={(e) => patch(i, { rank: { ...(r.rank ?? { dir: 'top', percent: true }), n: Math.max(1, Number(e.target.value)) } })} />
              <Select value={r.rank?.percent ? 'percent' : 'rows'} onChange={(u) => patch(i, { rank: { ...(r.rank ?? { dir: 'top', n: 10 }), percent: u === 'percent' } })} options={[{ value: 'percent', label: '%' }, { value: 'rows', label: 'rows' }]} />
            </div>
          )}
          {r.kind === 'scale' && (
            <div className="flex items-center gap-2">
              Low <input type="color" aria-label="Low colour" value={r.scale?.low ?? '#fde0dc'} onChange={(e) => patch(i, { scale: { high: r.scale?.high ?? '#c8e6c9', low: e.target.value } })} />
              High <input type="color" aria-label="High colour" value={r.scale?.high ?? '#c8e6c9'} onChange={(e) => patch(i, { scale: { low: r.scale?.low ?? '#fde0dc', high: e.target.value } })} />
            </div>
          )}
          {r.kind === 'icons' && <p className="text-ink-faint">▲ top third · ► middle · ▼ bottom third of each group</p>}
          {(r.kind === 'value' || r.kind === 'rank') && (
            <div className="flex items-center gap-1">
              <IconButton label="Bold" active={!!r.style?.bold} onClick={() => patch(i, { style: { ...r.style, bold: !r.style?.bold } })}><Bold size={13} /></IconButton>
              <IconButton label="Italic" active={!!r.style?.italic} onClick={() => patch(i, { style: { ...r.style, italic: !r.style?.italic } })}><Italic size={13} /></IconButton>
              <label className="flex items-center gap-1">Text <input type="color" aria-label="Text colour" value={r.style?.color ?? '#1a1d3a'} onChange={(e) => patch(i, { style: { ...r.style, color: e.target.value } })} /></label>
              <label className="flex items-center gap-1">Fill <input type="color" aria-label="Fill colour" value={r.style?.background ?? '#ffffff'} onChange={(e) => patch(i, { style: { ...r.style, background: e.target.value } })} /></label>
            </div>
          )}
        </div>
      ))}
      <div className="flex flex-wrap gap-1">
        <Select value="" onChange={(k) => k && set([...rules, newRule(k as CondRule['kind'])])} options={[{ value: '', label: 'Add rule…' }, ...KINDS]} />
        {PRESETS.map((p) => <Button key={p.label} size="sm" variant="ghost" onClick={() => set([...rules, p.rule()])}>{p.label}</Button>)}
      </div>
    </div>
  );
}
