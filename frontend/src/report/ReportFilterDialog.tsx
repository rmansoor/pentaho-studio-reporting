import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Field, Modal, Select, Spinner, Toggle, inputCls } from '@studio/common/components/ui';
import { metaApi, pluginApi, postJson } from '@studio/common/lib/api';
import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaOp, ReportFilter, ReportPrompt, ReportPromptControl } from '@studio/common/lib/types';
import { AGG_FILTER_LABEL, AGG_FILTER_OPS, OP_LABEL, filterAggregations, filterDataType, opsFor } from '@studio/common/report/reportModel';

export function ReportFilterDialog({
  open,
  onClose,
  domain,
  model,
  column,
  existing,
  asPrompt,
  others = [],
  prompts = true,
  onSave,
}: {
  open: boolean;
  onClose: () => void;
  domain: string;
  model: string;
  column: MetaColumn | null;
  existing?: ReportFilter | null;
  asPrompt?: boolean;
  /** The report's other filters (cascading prompts choose from their prompts). */
  others?: ReportFilter[];
  /** Whether a filter can have a prompt of its own. The web Report Designer's read a report parameter instead (CWBA-430). */
  prompts?: boolean;
  onSave: (f: ReportFilter) => void;
}) {
  const [control, setControl] = useState<ReportPromptControl | ''>('');
  const [dependsOn, setDependsOn] = useState<string[]>([]);
  const [formula, setFormula] = useState('');
  const [rules, setRules] = useState<NonNullable<ReportPrompt['validation']>>({});
  const colDt = column?.dataType ?? 'STRING';
  // CWBA-175: filter on each row's value (NONE) or on a total per row of the report (SQL HAVING)
  const [agg, setAgg] = useState('NONE');
  const dt = filterDataType(colDt, agg);
  const ops = agg !== 'NONE' ? AGG_FILTER_OPS : opsFor(dt);
  const aggs = column ? filterAggregations(colDt, column.aggregations ?? []) : [];
  const [op, setOp] = useState<MetaOp>('IN');
  const [values, setValues] = useState<string[]>([]);
  const [v1, setV1] = useState('');
  const [v2, setV2] = useState('');
  const [search, setSearch] = useState('');
  const [prompt, setPrompt] = useState(false);
  const [label, setLabel] = useState('');
  const [multi, setMulti] = useState(true);

  useEffect(() => {
    if (!open || !column) return;
    const a = existing?.aggregation ?? 'NONE';
    setAgg(a);
    setOp(existing?.op ?? ((a !== 'NONE' ? AGG_FILTER_OPS : opsFor(colDt))[0] as MetaOp));
    setValues(existing?.values ?? []);
    setV1(existing?.values[0] ?? '');
    setV2(existing?.values[1] ?? '');
    setSearch('');
    setPrompt(!!existing?.prompt || !!asPrompt);
    setLabel(existing?.prompt?.label ?? column.name);
    setMulti(existing?.prompt?.multi ?? true);
    setControl(existing?.prompt?.control ?? '');
    setDependsOn(existing?.prompt?.dependsOn ?? []);
    setFormula(existing?.prompt?.defaultFormula ?? '');
    setRules(existing?.prompt?.validation ?? {});
  }, [open, column, existing, asPrompt, colDt]);
  // the default formula's value now (the server evaluates it again at each run, also for schedules)
  const [debounced, setDebounced] = useState('');
  useEffect(() => {
    const t = setTimeout(() => setDebounced(formula.trim()), 400);
    return () => clearTimeout(t);
  }, [formula]);
  const preview = useQuery({
    queryKey: ['prompt-default', debounced, control, dt],
    queryFn: () => postJson<{ values: string[] }>(`${pluginApi('report')}/formula/eval`, { formula: debounced, control, dataType: dt }),
    enabled: open && prompt && !!debounced,
    retry: false,
  });
  const promptOthers = agg !== 'NONE' ? [] : others.filter((f) => f.prompt && f.id !== existing?.id && !f.aggregation);

  const listOp = op === 'IN' || op === 'NOT_IN';
  const noValue = op === 'IS_NULL' || op === 'NOT_NULL';
  const vals = useQuery({
    queryKey: ['metaValues', domain, model, column?.id, search],
    queryFn: () => metaApi.values(domain, model, column!.id, search || undefined, 500),
    enabled: open && !!column && listOp,
  });
  const date = dt === 'DATE';
  const toggle = (v: string) => setValues((vs) => (vs.includes(v) ? vs.filter((x) => x !== v) : [...vs, v]));

  const finalValues = noValue ? [] : listOp ? values : op === 'BETWEEN' ? [v1, v2] : [v1];
  // without prompts a filter may be left empty: its parameter is named beside it, and the editor asks for one or the other
  const valid = !!column && (noValue || prompt || (!prompts && finalValues.every((v) => v === '')) || finalValues.every((v) => v !== '') && finalValues.length > 0);

  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={agg !== 'NONE' ? `Filter on ${AGG_FILTER_LABEL[agg]?.toLowerCase()} of ${column?.name ?? ''}` : `Filter on ${column?.name ?? ''}`}
      width={540}
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button
            variant="primary"
            disabled={!valid}
            onClick={() => {
              if (!column) return;
              onSave({
                id: existing?.id ?? uid('rf'),
                column: column.id,
                category: column.category,
                caption: column.name,
                dataType: dt,
                ...(agg !== 'NONE' ? { aggregation: agg } : {}),
                ...(agg !== 'NONE' ? { combine: 'AND' as const } : existing?.combine ? { combine: existing.combine } : {}),
                op,
                values: finalValues.filter((v) => v !== ''),
                prompt: prompt
                  ? {
                      label: label.trim() || column.name,
                      multi: listOp ? multi : false,
                      ...(control ? { control } : {}),
                      ...(dependsOn.length ? { dependsOn } : {}),
                      ...(formula.trim() ? { defaultFormula: formula.trim() } : {}),
                      ...(Object.values(rules).some((v) => v) ? { validation: rules } : {}),
                    }
                  : undefined,
              });
              onClose();
            }}
          >
            Apply
          </Button>
        </>
      }
    >
      {aggs.length > 0 && (
        <Field label="Filter on" hint={agg !== 'NONE' ? `Keeps the report rows whose ${AGG_FILTER_LABEL[agg].toLowerCase()} of ${column?.name} matches (applied after the other filters)` : undefined}>
          <Select value={agg} onChange={(a) => {
            setAgg(a);
            const next = a !== 'NONE' ? AGG_FILTER_OPS : opsFor(filterDataType(colDt, a));
            if (!next.includes(op)) setOp(next[0] as MetaOp);
            if (a !== 'NONE') setDependsOn([]);
          }} options={[{ value: 'NONE', label: "Each row's value" }, ...aggs.map((a) => ({ value: a, label: `${AGG_FILTER_LABEL[a]} of ${column?.name}` }))]} />
        </Field>
      )}
      <Field label="Condition">
        <Select value={op} onChange={(o) => setOp(o as MetaOp)} options={ops.map((o) => ({ value: o, label: OP_LABEL[o] }))} />
      </Field>
      {listOp && (
        <>
          <input className={inputCls} placeholder="Search values" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search values" />
          <div className="mt-2 h-56 overflow-auto rounded-md border border-line">
            {vals.isLoading && <div className="p-3"><Spinner label="Loading values…" /></div>}
            {vals.error && <div className="p-3 text-sm text-danger">{(vals.error as Error).message}</div>}
            {vals.data?.values.map((v) => {
              const s = String(v);
              return (
                <label key={s} className="flex cursor-pointer items-center gap-2 px-3 py-1 text-sm hover:bg-sunken">
                  <input type="checkbox" checked={values.includes(s)} onChange={() => toggle(s)} />
                  {s}
                </label>
              );
            })}
          </div>
          <div className="mt-1 text-xs text-ink-soft">{values.length} selected{vals.data?.truncated ? ' · first 500 values shown, search to narrow' : ''}</div>
        </>
      )}
      {!listOp && !noValue && (
        <div className="grid grid-cols-2 gap-2">
          <Field label={op === 'BETWEEN' ? 'From' : 'Value'}>
            <input className={inputCls} type={date ? 'date' : 'text'} inputMode={dt === 'NUMERIC' ? 'decimal' : undefined} value={v1} onChange={(e) => setV1(e.target.value)} />
          </Field>
          {op === 'BETWEEN' && (
            <Field label="To">
              <input className={inputCls} type={date ? 'date' : 'text'} inputMode={dt === 'NUMERIC' ? 'decimal' : undefined} value={v2} onChange={(e) => setV2(e.target.value)} />
            </Field>
          )}
        </div>
      )}
      {!prompts && <p className="mt-4 text-xs text-ink-soft">To ask for this value when the report is viewed, add a report parameter and type its name in the box beside this filter. The value here is then the parameter's default in the query, and may be left empty.</p>}
      {prompts && <div className="mt-4 rounded-lg border border-line p-3">
        <Toggle checked={prompt} onChange={setPrompt} label="Ask for this value when the report is viewed (prompt)" />
        {prompt && (
          <div className="mt-2 grid grid-cols-2 gap-2">
            <Field label="Prompt label"><input className={inputCls} value={label} onChange={(e) => setLabel(e.target.value)} /></Field>
            {listOp && <div className="pt-5"><Toggle checked={multi} onChange={setMulti} label="Allow several values" /></div>}
            <Field label="Control">
              <Select value={control} onChange={(v) => setControl(v as ReportPromptControl | '')} options={[
                { value: '', label: 'Automatic' },
                ...(listOp || op === 'EQUAL' ? [{ value: 'dropdown', label: 'Drop-down' }, { value: 'list', label: 'List (several)' }, { value: 'radio', label: 'Radio buttons' }, { value: 'buttons', label: 'Toggle buttons' }, { value: 'checkbox', label: 'Check boxes' }] : []),
                { value: 'text', label: 'Text' }, { value: 'textarea', label: 'Multi-line text' },
                ...(date ? [{ value: 'date', label: 'Date picker' }, { value: 'datetime', label: 'Date and time' }] : []),
              ]} />
            </Field>
            {promptOthers.length > 0 && (
              <Field label="Choices depend on" hint="Cascading: only values that go with these prompts">
                <Select value={dependsOn[0] ?? ''} onChange={(v) => setDependsOn(v ? [v] : [])} options={[{ value: '', label: 'Nothing' }, ...promptOthers.map((f) => ({ value: f.id, label: f.prompt!.label }))]} />
              </Field>
            )}
            <div className="col-span-2">
              <Field label="Default formula" hint="Evaluated each run, e.g. DATE(YEAR(TODAY());MONTH(TODAY());1) for the 1st of this month">
                <input className={inputCls} value={formula} spellCheck={false} placeholder="Saved value" onChange={(e) => setFormula(e.target.value)} />
              </Field>
              {debounced && (preview.isError ? <p className="text-xs text-danger">{(preview.error as Error).message}</p>
                : preview.data ? <p className="text-xs text-ink-soft">Today this is: {preview.data.values.join(', ') || '(empty)'}</p> : null)}
            </div>
            <div className="col-span-2 grid grid-cols-3 gap-2">
              <div className="pt-5"><Toggle checked={!!rules.required} onChange={(v) => setRules({ ...rules, required: v || undefined })} label="Required" /></div>
              <Field label="Minimum"><input className={inputCls} type={date ? 'date' : 'text'} value={rules.min ?? ''} onChange={(e) => setRules({ ...rules, min: e.target.value || undefined })} /></Field>
              <Field label="Maximum"><input className={inputCls} type={date ? 'date' : 'text'} value={rules.max ?? ''} onChange={(e) => setRules({ ...rules, max: e.target.value || undefined })} /></Field>
              {!date && dt !== 'NUMERIC' && <Field label="Pattern (regex)"><input className={inputCls} value={rules.pattern ?? ''} onChange={(e) => setRules({ ...rules, pattern: e.target.value || undefined })} /></Field>}
              <div className="col-span-2"><Field label="Message when invalid"><input className={inputCls} value={rules.message ?? ''} placeholder="Explains what is allowed" onChange={(e) => setRules({ ...rules, message: e.target.value || undefined })} /></Field></div>
            </div>
          </div>
        )}
      </div>}
    </Modal>
  );
}
