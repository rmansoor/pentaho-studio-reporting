import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState } from 'react';
import { getJson, pluginApi, postJson } from '@studio/common/lib/api';
import { Button, Field, Modal, Select, cx, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { CalcDef, CalcError, CalcKind, MetaColumn, ReportColumn, ReportSpec } from '@studio/common/lib/types';
import { CALC_KINDS, calcFieldName, defaultCaption, hiddenRefs, knownFields } from './calc';

interface FnInfo {
  name: string;
  category: string;
  description: string;
  params: { name: string; optional: boolean }[];
  repeat: boolean;
}

const signature = (f: FnInfo) =>
  `${f.name}(${f.params.map((p) => (p.optional ? `[${p.name}]` : p.name)).join('; ')}${f.repeat ? '; …' : ''})`;

/**
 * CWBA-96: add or edit a calculated column — a formula (with function picker, field insertion and live validation)
 * or a preset (% of total / group, running total, rank, difference from previous).
 */
export function CalcDialog({
  open, onClose, spec, model, existing, onSave,
}: {
  open: boolean;
  onClose: () => void;
  spec: ReportSpec;
  model: Map<string, MetaColumn>;
  existing?: ReportColumn | null;
  onSave: (c: ReportColumn) => void;
}) {
  const numericCols = spec.columns.filter((c) => !c.calc && c.dataType === 'NUMERIC');
  const [kind, setKind] = useState<CalcKind>('formula');
  const [caption, setCaption] = useState('');
  const [captionTouched, setCaptionTouched] = useState(false);
  const [formula, setFormula] = useState('');
  const [source, setSource] = useState('');
  const [level, setLevel] = useState<number>(-2); // -2: default (innermost)
  const [dir, setDir] = useState<'desc' | 'asc'>('desc');
  const [dataType, setDataType] = useState('NUMERIC');
  const [fnQuery, setFnQuery] = useState('');
  const [fnCat, setFnCat] = useState('');
  const [fieldQuery, setFieldQuery] = useState('');
  const area = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    if (!open) return;
    const c = existing?.calc;
    setKind(c?.kind ?? 'formula');
    setCaption(existing?.caption ?? '');
    setCaptionTouched(!!existing);
    setFormula(c?.formula ?? '');
    setSource(c?.source ?? numericCols[0]?.column ?? '');
    setLevel(c?.level ?? -2);
    setDir(c?.dir ?? 'desc');
    setDataType(existing?.dataType ?? 'NUMERIC');
    setFnQuery('');
    setFieldQuery('');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, existing]);

  const sourceCol = numericCols.find((c) => c.column === source);
  useEffect(() => {
    if (!captionTouched) setCaption(defaultCaption(kind, sourceCol));
  }, [kind, sourceCol, captionTouched]);

  const fns = useQuery({ queryKey: ['formula-functions'], queryFn: () => getJson<FnInfo[]>(`${pluginApi('report')}/formula/functions`), enabled: open && kind === 'formula', staleTime: Infinity });
  const cats = useMemo(() => [...new Set((fns.data ?? []).map((f) => f.category))], [fns.data]);
  const fnList = (fns.data ?? []).filter((f) => (!fnCat || f.category === fnCat) && (!fnQuery || f.name.toLowerCase().includes(fnQuery.toLowerCase()) || f.description.toLowerCase().includes(fnQuery.toLowerCase())));

  const known = useMemo(() => knownFields(spec, model, existing?.column), [spec, model, existing]);
  const [debounced, setDebounced] = useState(formula);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(formula), 300);
    return () => clearTimeout(t);
  }, [formula]);
  const check = useQuery({
    queryKey: ['formula-validate', debounced, known],
    queryFn: ({ signal }) => postJson<{ ok: boolean } & Partial<CalcError>>(`${pluginApi('report')}/formula/validate`, { formula: debounced, fields: known }, signal),
    enabled: open && kind === 'formula' && debounced.trim().length > 0,
    retry: false,
  });
  const stale = debounced !== formula;
  const error: CalcError | null = kind !== 'formula' ? null : !formula.trim() ? null : check.data && !check.data.ok && !stale ? { message: check.data.message ?? 'Invalid formula', column: check.data.column } : null;

  const fields = useMemo(() => {
    const report = [...spec.groups.map((g) => ({ name: g.column, label: g.caption, group: 'Report' })), ...spec.columns.filter((c) => c.column !== existing?.column).map((c) => ({ name: c.column, label: c.caption, group: c.calc ? 'Calculated' : 'Report' }))];
    const inReport = new Set(report.map((r) => r.name));
    const others = [...model.values()].filter((m) => !inReport.has(m.id)).map((m) => ({ name: m.id, label: m.name, group: 'Model' }));
    const q = fieldQuery.toLowerCase();
    return [...report, ...others].filter((f) => !q || f.label.toLowerCase().includes(q) || f.name.toLowerCase().includes(q));
  }, [spec, model, existing, fieldQuery]);

  const insert = (text: string, caretBack = 0) => {
    const el = area.current;
    const start = el?.selectionStart ?? formula.length;
    const end = el?.selectionEnd ?? formula.length;
    const next = formula.slice(0, start) + text + formula.slice(end);
    setFormula(next);
    requestAnimationFrame(() => {
      el?.focus();
      const pos = start + text.length - caretBack;
      el?.setSelectionRange(pos, pos);
    });
  };

  const groupOpts = spec.groups.map((g, i) => ({ value: String(i), label: g.caption }));
  const problem =
    !caption.trim() ? 'Give the column a name.'
      : kind === 'formula' ? (!formula.trim() ? 'Enter a formula.' : error ? error.message : stale || check.isFetching ? 'Checking…' : null)
        : !sourceCol ? 'Add a numeric column to calculate from.'
          : kind === 'pctGroup' && !spec.groups.length ? 'Group the report first: % of group needs a group.'
            : kind === 'rank' && spec.columns.some((c) => c.calc?.kind === 'rank' && c.id !== existing?.id) ? 'The report already has a rank column.'
              : null;

  const save = () => {
    const calc: CalcDef = kind === 'formula'
      ? { kind, formula: formula.trim(), refs: hiddenRefs(spec, formula, model) }
      : { kind, source, ...(kind === 'pctGroup' || kind === 'running' ? (level === -2 ? {} : { level }) : {}), ...(kind === 'rank' ? { dir } : {}) };
    const col: ReportColumn = {
      ...(existing ?? {}),
      id: existing?.id ?? uid('c'),
      column: existing?.column ?? calcFieldName(caption, spec, model),
      category: '',
      caption: caption.trim(),
      dataType: kind === 'formula' ? dataType : 'NUMERIC',
      aggregation: 'NONE',
      summary: existing?.summary ?? 'NONE',
      sort: null,
      // an explicit format, so the editor, the exports and dashboards show the same text
      format: existing?.format ?? (kind === 'pctTotal' || kind === 'pctGroup' ? { category: 'percent', decimals: 1 } : kind === 'rank' ? { category: 'number', decimals: 0 } : { category: 'number', decimals: 2 }),
      calc,
    };
    onSave(col);
    onClose();
  };

  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={existing ? 'Edit calculated column' : 'Add calculated column'}
      description="Calculated in every output — the editor, PDF, Excel and the Report Designer file."
      width={kind === 'formula' ? 860 : 520}
      footer={<>
        <span className={cx('mr-auto text-xs', problem && problem !== 'Checking…' ? 'text-danger' : 'text-ink-soft')} role="status">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>Cancel</Button>
        <Button variant="primary" disabled={!!problem} onClick={save}>{existing ? 'Save' : 'Add column'}</Button>
      </>}
    >
      <div className="grid grid-cols-2 gap-2">
        <Field label="Calculation">
          <Select value={kind} onChange={(k) => setKind(k)} options={CALC_KINDS.map(({ value, label }) => ({ value, label }))} />
        </Field>
        <Field label="Column name"><input className={inputCls} value={caption} onChange={(e) => { setCaption(e.target.value); setCaptionTouched(true); }} /></Field>
      </div>
      <p className="mb-3 text-xs text-ink-soft">{CALC_KINDS.find((k) => k.value === kind)?.hint}</p>

      {kind !== 'formula' && (
        <div className="grid grid-cols-2 gap-2">
          <Field label="Of column">
            <Select value={source} onChange={setSource} options={numericCols.length ? numericCols.map((c) => ({ value: c.column, label: c.caption })) : [{ value: '', label: 'No numeric columns' }]} />
          </Field>
          {kind === 'pctGroup' && groupOpts.length > 0 && (
            <Field label="Share of">
              <Select value={String(level === -2 ? groupOpts.length - 1 : level)} onChange={(v) => setLevel(Number(v))} options={groupOpts} />
            </Field>
          )}
          {kind === 'running' && (
            <Field label="Restart at">
              <Select value={String(level === -2 ? groupOpts.length - 1 : level)} onChange={(v) => setLevel(Number(v))} options={[{ value: '-1', label: 'Never (whole report)' }, ...groupOpts.map((o) => ({ ...o, label: `Each ${o.label}` }))]} />
            </Field>
          )}
          {kind === 'rank' && (
            <Field label="Order">
              <Select value={dir} onChange={setDir} options={[{ value: 'desc', label: 'Largest is 1' }, { value: 'asc', label: 'Smallest is 1' }]} />
            </Field>
          )}
        </div>
      )}

      {kind === 'formula' && (
        <div className="grid grid-cols-[1fr_220px_240px] gap-3">
          <div>
            <Field label="Formula" hint="Fields go in square brackets; separate arguments with ; — e.g. ([Sales] - [Cost]) / [Sales]">
              <textarea
                ref={area}
                aria-label="Formula"
                aria-invalid={!!error}
                spellCheck={false}
                className={cx(inputCls, 'h-36 font-mono text-xs', error && 'border-danger')}
                value={formula}
                onChange={(e) => setFormula(e.target.value)}
              />
            </Field>
            {error && (
              <div className="rounded-md border border-danger/40 bg-danger/5 p-2 text-xs" data-testid="formula-error">
                <div className="font-medium text-danger">{error.message}{error.column ? ` (position ${error.column})` : ''}</div>
                {error.column && (
                  <pre className="mt-1 overflow-x-auto font-mono">{formula.split('\n')[0]}{'\n'}{' '.repeat(Math.max(0, error.column - 1))}^</pre>
                )}
              </div>
            )}
            {!error && formula.trim() && !stale && check.data?.ok && <p className="text-xs text-ok">Formula is valid.</p>}
            <Field label="Result type">
              <Select value={dataType} onChange={setDataType} options={[{ value: 'NUMERIC', label: 'Number' }, { value: 'STRING', label: 'Text' }, { value: 'DATE', label: 'Date' }]} />
            </Field>
          </div>
          <div className="flex min-h-0 flex-col">
            <span className="mb-1 text-xs font-medium uppercase tracking-wide text-ink-soft">Fields</span>
            <input className={cx(inputCls, 'mb-1')} placeholder="Find a field" aria-label="Find a field" value={fieldQuery} onChange={(e) => setFieldQuery(e.target.value)} />
            <ul className="h-56 overflow-auto rounded-md border border-line text-xs" aria-label="Fields">
              {fields.map((f) => (
                <li key={f.name}>
                  <button type="button" className="flex w-full justify-between gap-2 px-2 py-1 text-left hover:bg-sunken" title={`[${f.name}]`} onClick={() => insert(`[${f.name}]`)}>
                    <span className="truncate">{f.label}</span><span className="shrink-0 text-ink-faint">{f.group}</span>
                  </button>
                </li>
              ))}
            </ul>
          </div>
          <div className="flex min-h-0 flex-col">
            <span className="mb-1 text-xs font-medium uppercase tracking-wide text-ink-soft">Functions {fns.data ? `(${fns.data.length})` : ''}</span>
            <div className="mb-1 flex gap-1">
              <Select value={fnCat} onChange={setFnCat} options={[{ value: '', label: 'All' }, ...cats.map((c) => ({ value: c, label: c }))]} />
              <input className={inputCls} placeholder="Search" aria-label="Search functions" value={fnQuery} onChange={(e) => setFnQuery(e.target.value)} />
            </div>
            <ul className="h-56 overflow-auto rounded-md border border-line text-xs" aria-label="Functions">
              {fnList.map((f) => (
                <li key={f.name}>
                  <button type="button" className="block w-full px-2 py-1 text-left hover:bg-sunken" title={f.description} onClick={() => insert(`${f.name}()`, 1)}>
                    <span className="font-mono font-medium">{signature(f)}</span>
                    {f.description && <span className="block truncate text-ink-faint">{f.description}</span>}
                  </button>
                </li>
              ))}
            </ul>
          </div>
        </div>
      )}
    </Modal>
  );
}
