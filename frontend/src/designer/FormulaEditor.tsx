import { useQuery } from '@tanstack/react-query';
import { Play, Search } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Button, Modal, cx } from '@studio/common/components/ui';
import { fieldsApi, formulaApi, type FormulaCheck, type FormulaResult } from './designerApi';

/**
 * The formula editor (RD-2.2, CWBA-240): LibFormula's functions by category with descriptions, pickers for the
 * report's fields, functions and parameters, a server check that marks where a formula fails, and evaluation against
 * the first row of the report's data. Functions that run queries are refused; ones that reach outside the report are
 * flagged.
 */
export function FormulaEditor({ open, title, formula, path, fileVersion, onCancel, onSave, onRemove }: {
  open: boolean;
  title: string;
  formula: string;
  /** The report (its fields, and the data the formula is evaluated against). */
  path: string;
  fileVersion: string | null;
  onCancel: () => void;
  onSave: (formula: string) => void;
  /** RD-2.3: removes the property's formula (it then takes its value again). */
  onRemove?: () => void;
}) {
  const [text, setText] = useState(formula);
  useEffect(() => { if (open) { setText(formula); setResult(null); } }, [open, formula]);
  const area = useRef<HTMLTextAreaElement>(null);
  const [debounced, setDebounced] = useState(text);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(text), 300);
    return () => clearTimeout(t);
  }, [text]);
  const check = useQuery({ queryKey: ['formulaCheck', debounced], queryFn: ({ signal }) => formulaApi.check(debounced, signal), enabled: open && debounced.trim() !== '', staleTime: Infinity, retry: false });
  const catalog = useQuery({ queryKey: ['formulaFunctions'], queryFn: ({ signal }) => formulaApi.functions(signal), enabled: open, staleTime: Infinity });
  const fields = useQuery({ queryKey: ['designerFields', path, fileVersion], queryFn: ({ signal }) => fieldsApi.get(path, signal), enabled: open, staleTime: Infinity, retry: false });
  const [find, setFind] = useState('');
  const [cat, setCat] = useState<string | null>(null);
  const [picked, setPicked] = useState<string | null>(null);
  const [result, setResult] = useState<FormulaResult | null>(null);
  const [running, setRunning] = useState(false);

  const insert = (s: string) => {
    const el = area.current;
    const at = el ? el.selectionStart : text.length;
    const end = el ? el.selectionEnd : text.length;
    const next = text.slice(0, at) + s + text.slice(end);
    setText(next.startsWith('=') || next.trim() === '' ? next : `=${next}`);
    requestAnimationFrame(() => { el?.focus(); const p = at + s.length + (next.startsWith('=') ? 0 : 1); el?.setSelectionRange(p, p); });
  };
  const fns = useMemo(() => {
    const all = (catalog.data?.categories ?? []).flatMap((c) => c.functions.map((f) => ({ ...f, category: c.name })));
    const q = find.trim().toLowerCase();
    return all.filter((f) => (q ? f.name.toLowerCase().includes(q) || f.description.toLowerCase().includes(q) : !cat || f.category === cat));
  }, [catalog.data, find, cat]);
  const info = fns.find((f) => f.name === picked) ?? (catalog.data?.categories ?? []).flatMap((c) => c.functions).find((f) => f.name === picked);
  const c: FormulaCheck | undefined = debounced === text ? check.data : undefined;
  const evaluate = async () => {
    setRunning(true);
    try {
      setResult(await formulaApi.evaluate(text, path));
    } catch (e) {
      setResult({ ok: false, error: (e as Error).message });
    } finally {
      setRunning(false);
    }
  };

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onCancel(); }} title={title} width={920}
      description={'Formulas use Pentaho\'s formula language, such as =[FIELD] > 0 or =IF([A] > [B]; "#ff0000"; "#000000")'}
      footer={<>
        {onRemove && <Button variant="ghost" className="mr-auto text-danger" onClick={onRemove}>Remove formula</Button>}
        <Button variant="ghost" onClick={onCancel}>Cancel</Button>
        <Button disabled={!c?.ok} onClick={() => onSave(text)}>Save formula</Button>
      </>}>
      <div className="grid grid-cols-[minmax(0,1fr)_260px] gap-4">
        <div className="flex min-w-0 flex-col gap-2">
          <div className="relative">
            <textarea ref={area} aria-label="Formula" spellCheck={false} rows={6} value={text} onChange={(e) => setText(e.target.value)}
              className={cx('w-full rounded-md border bg-surface p-2 font-mono text-[13px] leading-5 outline-none focus:ring-2', c && !c.ok ? 'border-danger focus:ring-danger/20' : 'border-line focus:ring-accent/20')} />
          </div>
          <div aria-live="polite" className="min-h-[2.5rem] text-xs">
            {check.isFetching && <span className="text-ink-faint">Checking…</span>}
            {c && !c.ok && c.error && (
              <div role="alert" className="text-danger">
                <div>{c.error.message}</div>
                <ErrorMark text={text} start={c.error.start} end={c.error.end} />
              </div>
            )}
            {c?.ok && <span className="text-[#1a7f37]">The formula is valid{c.functions?.length ? `; uses ${c.functions.join(', ')}` : ''}{c.references?.length ? `; reads ${c.references.map((r) => `[${r}]`).join(', ')}` : ''}.</span>}
            {c?.notes?.map((n) => <div key={n} className="text-[#7a5300]">{n}</div>)}
          </div>
          <div className="flex items-center gap-2">
            <Button size="sm" variant="ghost" disabled={!c?.ok || running} onClick={() => void evaluate()}><Play size={14} /> {running ? 'Evaluating…' : "Evaluate against the report's first row"}</Button>
          </div>
          {result && (
            <div className={cx('rounded-md p-2 text-xs', result.ok ? 'bg-sunken' : 'bg-[#fdecea] text-danger')}>
              {result.ok ? <>Result: <b className="font-mono">{result.value ?? '(empty)'}</b> <span className="text-ink-faint">{result.type}</span></>
                : typeof result.error === 'string' ? result.error : result.error?.message}
              {result.row && Object.keys(result.row).length > 0 && (
                <details className="mt-1 text-ink-soft"><summary>Row used</summary>
                  <dl className="grid grid-cols-[auto_1fr] gap-x-3">{Object.entries(result.row).slice(0, 40).map(([k, v]) => <div key={k} className="contents"><dt className="font-mono">{k}</dt><dd className="truncate">{String(v)}</dd></div>)}</dl>
                </details>
              )}
              {result.row && Object.keys(result.row).length === 0 && <div className="mt-1 text-ink-soft">The report's data returned no row (or its data source isn't run on the web), so fields were empty.</div>}
            </div>
          )}
          <div>
            <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Fields</div>
            {fields.data?.error && <div className="text-xs text-danger">{fields.data.error}</div>}
            <div className="flex max-h-32 flex-wrap gap-1 overflow-auto">
              {(fields.data?.fields ?? []).map((f) => (
                <button key={f.name} title={`${f.name} · ${f.label && f.source === 'environment' ? f.label : f.type.split('.').pop()} (${f.source === 'table' ? 'query column' : f.source === 'environment' ? 'system value' : f.source})`} onClick={() => insert(`[${f.name}]`)}
                  className={cx('rounded border px-1.5 py-0.5 font-mono text-[11px] hover:bg-sunken', f.source === 'table' ? 'border-line' : f.source === 'parameter' ? 'border-[#c9a54a]' : f.source === 'environment' ? 'border-dashed border-ink-faint text-ink-soft' : 'border-accent/40')}>
                  {f.name}
                </button>
              ))}
            </div>
          </div>
        </div>
        <div className="flex min-h-0 flex-col gap-2">
          <label className="relative block">
            <Search size={13} className="absolute left-2 top-2 text-ink-faint" aria-hidden="true" />
            <input aria-label="Find a function" placeholder="Find a function" value={find} onChange={(e) => setFind(e.target.value)} className="h-7 w-full rounded-md border border-line pl-7 pr-2 text-xs" />
          </label>
          {!find && (
            <select aria-label="Category" className="h-7 rounded-md border border-line px-1 text-xs" value={cat ?? ''} onChange={(e) => setCat(e.target.value || null)}>
              <option value="">All categories ({catalog.data?.count ?? 0})</option>
              {(catalog.data?.categories ?? []).map((k) => <option key={k.name} value={k.name}>{k.name} ({k.functions.length})</option>)}
            </select>
          )}
          <ul role="listbox" aria-label="Functions" className="max-h-56 overflow-auto rounded-md border border-line">
            {fns.map((f) => (
              <li key={`${f.category}-${f.name}`} role="option" aria-selected={picked === f.name}
                onClick={() => setPicked(f.name)} onDoubleClick={() => !f.restricted && insert(`${f.name}(${f.parameters.filter((p) => p.mandatory).map(() => '').join('; ')})`)}
                className={cx('cursor-pointer px-2 py-0.5 font-mono text-[12px]', picked === f.name ? 'bg-accent-soft text-accent-strong' : 'hover:bg-sunken', f.restricted && 'text-ink-faint line-through')}>
                {f.name}
              </li>
            ))}
          </ul>
          {info && (
            <div className="rounded-md bg-sunken p-2 text-xs">
              <div className="font-mono font-semibold">{info.name}({info.parameters.map((p) => (p.mandatory ? p.name : `[${p.name}]`)).join('; ')}{info.repeats ? '; …' : ''})</div>
              <p className="mt-1 text-ink-soft">{info.description}</p>
              {info.restricted && <p className="mt-1 text-danger">{info.restricted}</p>}
              {info.note && <p className="mt-1 text-[#7a5300]">{info.note}</p>}
              {!info.restricted && <Button size="sm" variant="ghost" className="mt-1" onClick={() => insert(`${info.name}(${info.parameters.filter((p) => p.mandatory).map(() => '').join('; ')})`)}>Insert</Button>}
            </div>
          )}
        </div>
      </div>
    </Modal>
  );
}

/** The formula with the failing part marked. */
function ErrorMark({ text, start, end }: { text: string; start: number; end: number }) {
  const s = Math.max(0, Math.min(start, text.length));
  const e = Math.max(s, Math.min(end, text.length));
  return (
    <pre aria-hidden="true" className="mt-1 overflow-auto whitespace-pre-wrap rounded bg-sunken p-1 font-mono text-[12px] text-ink">
      {text.slice(0, s)}<mark className="rounded bg-danger/20 text-danger underline decoration-wavy">{text.slice(s, e) || ' '}</mark>{text.slice(e)}
    </pre>
  );
}
