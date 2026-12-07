import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Field, Modal, cx, inputCls } from '@studio/common/components/ui';
import { formatApi } from './designerApi';
import { PRESETS, messageSamples, today, type FormatKind } from './formats';

/**
 * The format editor (RD-2.4, CWBA-242): a number, date or message pattern with presets and a live preview computed
 * by the server the way the engine formats when the report runs, on sample values; and the null text (shown when
 * the value is empty, or when the engine can't use the pattern).
 */
export function FormatEditor({ open, kind, pattern, nullText, onCancel, onSave }: {
  open: boolean;
  kind: FormatKind;
  pattern: string;
  nullText: string;
  onCancel: () => void;
  onSave: (pattern: string, nullText: string) => void;
}) {
  const [p, setP] = useState(pattern);
  const [n, setN] = useState(nullText);
  const [samples, setSamples] = useState<string[]>(kind === 'number' ? ['1234567.891', '-1234.5', '0'] : [today()]);
  const [values, setValues] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!open) return;
    setP(pattern);
    setN(nullText);
    setSamples(kind === 'number' ? ['1234567.891', '-1234.5', '0'] : [today()]);
    setValues(messageSamples(pattern));
  }, [open, pattern, nullText, kind]);
  useEffect(() => { if (kind === 'message') setValues((v) => messageSamples(p, v)); }, [p, kind]);
  const [debounced, setDebounced] = useState({ p, n, samples, values });
  useEffect(() => {
    const t = setTimeout(() => setDebounced({ p, n, samples, values }), 250);
    return () => clearTimeout(t);
  }, [p, n, samples, values]);
  const rows = useMemo(() => (kind === 'message' ? [''] : [...debounced.samples, '']), [kind, debounced.samples]);
  const preview = useQuery({
    queryKey: ['formatPreview', kind, debounced],
    enabled: open,
    retry: false,
    staleTime: Infinity,
    queryFn: ({ signal }) => Promise.all(rows.map((s) => formatApi.preview(
      kind === 'message' ? { kind, pattern: debounced.p, values: debounced.values, nullText: debounced.n } : { kind, pattern: debounced.p, sample: s, nullText: debounced.n }, signal))),
  });
  const patternError = preview.data?.find((r) => r.patternError)?.patternError ?? preview.data?.find((r) => !r.ok)?.error;
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onCancel(); }} width={640}
      title={kind === 'message' ? 'Message' : kind === 'number' ? 'Number format' : 'Date format'}
      description={kind === 'message' ? 'Text with fields: $(FIELD), $(FIELD, number, #,##0.00), $(FIELD, date, MMMM dd, yyyy)' : 'Patterns as Report Designer writes them (Java number and date patterns).'}
      footer={<>
        <Button variant="ghost" onClick={onCancel}>Cancel</Button>
        <Button disabled={!!preview.data?.some((r) => !r.ok)} onClick={() => onSave(p, n)}>Save</Button>
      </>}>
      <div className="grid grid-cols-[minmax(0,1fr)_200px] gap-4">
        <div>
          <Field label={kind === 'message' ? 'Message' : 'Pattern'}>
            <input aria-label="Pattern" className={cx(inputCls, 'font-mono')} value={p} onChange={(e) => setP(e.target.value)} />
          </Field>
          <Field label="Null text" hint="Shown when the value is empty (and when the pattern can't be used).">
            <input aria-label="Null text" className={inputCls} value={n} onChange={(e) => setN(e.target.value)} />
          </Field>
          {patternError && <div role="alert" className="mb-2 text-xs text-danger">{patternError}</div>}
          <div className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Preview</div>
          <table aria-label="Preview" className="mt-1 w-full text-xs">
            <tbody>
              {kind === 'message' ? (
                <>
                  {Object.keys(values).map((k) => (
                    <tr key={k}><td className="pr-2 font-mono text-ink-soft">{k}</td>
                      <td><input aria-label={`Sample ${k}`} className={cx(inputCls, 'h-6')} value={values[k]} onChange={(e) => setValues({ ...values, [k]: e.target.value })} /></td></tr>
                  ))}
                  <tr><td className="pr-2 text-ink-soft">Shows</td><td className="py-1 font-medium" data-preview="0">{preview.data?.[0]?.text ?? '…'}</td></tr>
                </>
              ) : rows.map((_s, i) => (
                <tr key={i}>
                  <td className="w-1/2 py-0.5 pr-2">
                    {i < samples.length
                      ? <input aria-label={`Sample ${i + 1}`} className={cx(inputCls, 'h-6 font-mono')} value={samples[i]} onChange={(e) => setSamples(samples.map((x, j) => (j === i ? e.target.value : x)))} />
                      : <span className="text-ink-faint">(empty)</span>}
                  </td>
                  <td className={cx('py-0.5 font-medium', preview.data?.[i]?.null && 'italic text-ink-soft')} data-preview={i}>{preview.data?.[i]?.text ?? '…'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <div>
          <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Common formats</div>
          <ul className="flex flex-col gap-0.5">
            {PRESETS[kind].map((x) => (
              <li key={x.pattern}><button className="w-full rounded px-1.5 py-1 text-left text-xs hover:bg-sunken" onClick={() => setP(x.pattern)}>
                <span className="block">{x.label}</span><code className="text-[11px] text-ink-faint">{x.pattern}</code></button></li>
            ))}
          </ul>
        </div>
      </div>
    </Modal>
  );
}
