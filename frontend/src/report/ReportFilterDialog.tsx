/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { Button, Field, Modal, Select, Spinner, Toggle, inputCls } from '@studio/common/components/ui';
import { ParameterFields, ValueRules } from '@studio/common/report/ParameterFields';
import { metaApi, pluginApi, postJson } from '@studio/common/lib/api';
import { uid } from '@studio/common/lib/history';
import type { MetaColumn, MetaOp, ReportFilter, ReportPrompt, ReportPromptControl } from '@studio/common/lib/types';
import { AGG_FILTER_LABEL, AGG_FILTER_OPS, OP_LABEL, filterAggregations, filterDataType, opsFor } from '@studio/common/report/reportModel';
import { en as editorTexts } from '../i18n/reportEditors';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

type Agg = keyof typeof editorTexts.filter.agg;
type Op = keyof typeof editorTexts.filter.ops;
/** A total's name in the user's language, in a list ("Total") or inside a sentence ("total"); the shared English one for an unknown total. */
const aggLabel = (a: string, inline = false) =>
  a in editorTexts.filter.agg ? t(`filter.${inline ? 'aggInline' : 'agg'}.${a as Agg}`) : inline ? AGG_FILTER_LABEL[a]?.toLowerCase() ?? a : AGG_FILTER_LABEL[a] ?? a;
const opLabel = (o: string) => (o in editorTexts.filter.ops ? t(`filter.ops.${o as Op}`) : OP_LABEL[o] ?? o);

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
  const promptOthers = agg !== 'NONE' ? [] : others.filter((f) => f.prompt && f.id !== existing?.id && (!f.aggregation || f.aggregation === 'NONE'));

  const listOp = op === 'IN' || op === 'NOT_IN';
  const noValue = op === 'IS_NULL' || op === 'NOT_NULL';
  const vals = useQuery({
    queryKey: ['metaValues', domain, model, column?.id, search],
    queryFn: () => metaApi.values(domain, model, column!.id, search || undefined, 500),
    enabled: open && !!column && listOp,
  });
  const date = dt === 'DATE';
  const controls = ([...(listOp || op === 'EQUAL' ? ['dropdown', 'list', 'radio', 'buttons', 'checkbox'] : []), 'text', 'textarea', ...(date ? ['date', 'datetime'] : [])] as ReportPromptControl[])
    .map((c): [string, string] => [c, t(`filter.controls.${c}`)]);
  const toggle = (v: string) => setValues((vs) => (vs.includes(v) ? vs.filter((x) => x !== v) : [...vs, v]));

  const finalValues = noValue ? [] : listOp ? values : op === 'BETWEEN' ? [v1, v2] : [v1];
  // without prompts a filter may be left empty: its parameter is named beside it, and the editor asks for one or the other
  const valid = !!column && (noValue || prompt || (!prompts && finalValues.every((v) => v === '')) || finalValues.every((v) => v !== '') && finalValues.length > 0);

  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={agg !== 'NONE' ? t('filter.titleAgg', { agg: aggLabel(agg, true), column: column?.name ?? '' }) : t('filter.title', { column: column?.name ?? '' })}
      width={540}
      footer={
        <>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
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
                // stored also for each row's value, so the file says what the filter compares (CWBA-529)
                aggregation: agg,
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
            {t('filter.apply')}
          </Button>
        </>
      }
    >
      {aggs.length > 0 && (
        <Field label={t('filter.filterOn')} hint={agg !== 'NONE' ? t('filter.aggHint', { agg: aggLabel(agg, true), column: column?.name }) : undefined}>
          <Select value={agg} onChange={(a) => {
            setAgg(a);
            const next = a !== 'NONE' ? AGG_FILTER_OPS : opsFor(filterDataType(colDt, a));
            if (!next.includes(op)) setOp(next[0] as MetaOp);
            if (a !== 'NONE') setDependsOn([]);
          }} options={[{ value: 'NONE', label: t('filter.eachRow') }, ...aggs.map((a) => ({ value: a, label: t('filter.aggOf', { agg: aggLabel(a), column: column?.name }) }))]} />
        </Field>
      )}
      <Field label={t('filter.condition')}>
        <Select value={op} onChange={(o) => setOp(o as MetaOp)} options={ops.map((o) => ({ value: o, label: opLabel(o) }))} />
      </Field>
      {listOp && (
        <>
          <input className={inputCls} placeholder={t('filter.search')} value={search} onChange={(e) => setSearch(e.target.value)} aria-label={t('filter.search')} />
          <div className="mt-2 h-56 overflow-auto rounded-md border border-line">
            {vals.isLoading && <div className="p-3"><Spinner label={t('filter.loadingValues')} /></div>}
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
          <div className="mt-1 text-xs text-ink-soft">{t('filter.selected', { count: values.length })}{vals.data?.truncated ? ` · ${t('filter.truncated')}` : ''}</div>
        </>
      )}
      {!listOp && !noValue && (
        <div className="grid grid-cols-2 gap-2">
          <Field label={op === 'BETWEEN' ? t('filter.from') : t('filter.value')}>
            <input className={inputCls} type={date ? 'date' : 'text'} inputMode={dt === 'NUMERIC' ? 'decimal' : undefined} value={v1} onChange={(e) => setV1(e.target.value)} />
          </Field>
          {op === 'BETWEEN' && (
            <Field label={t('filter.to')}>
              <input className={inputCls} type={date ? 'date' : 'text'} inputMode={dt === 'NUMERIC' ? 'decimal' : undefined} value={v2} onChange={(e) => setV2(e.target.value)} />
            </Field>
          )}
        </div>
      )}
      {!prompts && <p className="mt-4 text-xs text-ink-soft">{t('filter.noPrompts')}</p>}
      {prompts && <div className="mt-4 rounded-lg border border-line p-3">
        <Toggle checked={prompt} onChange={setPrompt} label={t('filter.askPrompt')} />
        {prompt && (
          <div className="mt-2">
            <ParameterFields value={{ label, control, multi, required: !!rules.required, formula }} canMulti={listOp} controls={controls} scope={[control, dt]}
              onChange={(p) => {
                if (p.label !== undefined) setLabel(p.label);
                if (p.control !== undefined) setControl(p.control as ReportPromptControl | '');
                if (p.multi !== undefined) setMulti(p.multi);
                if (p.required !== undefined) setRules({ ...rules, required: p.required || undefined });
                if (p.formula !== undefined) setFormula(p.formula);
              }}
              checkFormula={(f, signal) => postJson<{ values: string[] }>(`${pluginApi('report')}/formula/eval`, { formula: f, control, dataType: dt }, signal).then((r) => t('filter.today', { values: r.values.join(', ') || t('filter.empty') }))}
              formulaHint={t('filter.formulaHint')}>
              {promptOthers.length > 0 && (
                <div className="col-span-2">
                  <Field label={t('filter.dependsOn')} hint={t('filter.dependsHint')}>
                    <Select value={dependsOn[0] ?? ''} onChange={(v) => setDependsOn(v ? [v] : [])} options={[{ value: '', label: t('filter.nothing') }, ...promptOthers.map((f) => ({ value: f.id, label: f.prompt!.label }))]} />
                  </Field>
                </div>
              )}
              <ValueRules rules={rules} onChange={setRules} dataType={dt} />
            </ParameterFields>
          </div>
        )}
      </div>}
    </Modal>
  );
}
