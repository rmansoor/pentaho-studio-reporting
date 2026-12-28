/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Field, Modal, Select, cx, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { CalcDef, CalcKind, MetaColumn, ReportColumn, ReportSpec } from '@studio/common/lib/types';
import { FormulaPanel, useFormulaCheck, type FormulaField } from '@studio/common/report/FormulaPanel';
import { quickFormulas } from './formulaService';
import { CALC_KINDS, calcFieldName, defaultCaption, hiddenRefs, knownFields } from './calc';
import { reportEditorsTexts as t } from '../i18n/reportEditors';
import { FormulaAssistant } from '../designer/FormulaAssistant';
import type { QuickFormulaField } from '../designer/assistantApi';

/**
 * CWBA-96: add or edit a calculated column — a formula (in the formula panel both report editors share)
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
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, existing]);

  const sourceCol = numericCols.find((c) => c.column === source);
  useEffect(() => {
    if (!captionTouched) setCaption(defaultCaption(kind, sourceCol));
  }, [kind, sourceCol, captionTouched]);

  const isFormula = open && kind === 'formula';
  const catalog = useQuery({ queryKey: ['quickFormulaFunctions'], queryFn: quickFormulas.functions, enabled: isFormula, staleTime: Infinity });
  const known = useMemo(() => knownFields(spec, model, existing?.column), [spec, model, existing]);
  const state = useFormulaCheck(formula, isFormula, (f, signal) => quickFormulas.check(f, known, signal), known);

  const fields = useMemo((): FormulaField[] => {
    const report: FormulaField[] = [...spec.groups.map((g) => ({ name: g.column, label: g.caption, group: t('calc.fieldGroups.report') })), ...spec.columns.filter((c) => c.column !== existing?.column).map((c) => ({ name: c.column, label: c.caption, group: c.calc ? t('calc.fieldGroups.calculated') : t('calc.fieldGroups.report'), ...(c.calc ? { look: 'calculated' as const } : {}) }))];
    const inReport = new Set(report.map((r) => r.name));
    return [...report, ...[...model.values()].filter((m) => !inReport.has(m.id)).map((m) => ({ name: m.id, label: m.name, group: t('calc.fieldGroups.model'), look: 'system' as const }))];
  }, [spec, model, existing]);

  // CWBA-1015: what the formula assistant may name: the same fields, as names and words only
  const quickFields = useMemo((): QuickFormulaField[] => {
    const out: QuickFormulaField[] = [];
    const seen = new Set<string>();
    const add = (f: QuickFormulaField) => { if (!seen.has(f.name)) { seen.add(f.name); out.push(f); } };
    spec.groups.forEach((g) => add({ name: g.column, label: g.caption.slice(0, 300), from: 'report', ...(model.get(g.column)?.dataType ? { type: model.get(g.column)!.dataType } : {}) }));
    spec.columns.filter((c) => c.column !== existing?.column).forEach((c) => add({ name: c.column, label: c.caption.slice(0, 300), from: c.calc ? 'calculated' : 'report', ...(c.dataType ? { type: c.dataType } : {}) }));
    [...model.values()].forEach((m) => add({ name: m.id, label: m.name.slice(0, 300), from: 'model', type: m.dataType, ...(m.description ? { description: m.description.slice(0, 300) } : {}) }));
    return out.slice(0, 400);
  }, [spec, model, existing]);

  const groupOpts = spec.groups.map((g, i) => ({ value: String(i), label: g.caption }));
  const problem =
    !caption.trim() ? t('calc.problems.name')
      : kind === 'formula' ? state.problem
        : !sourceCol ? t('calc.problems.numeric')
          : kind === 'pctGroup' && !spec.groups.length ? t('calc.problems.group')
            : kind === 'rank' && spec.columns.some((c) => c.calc?.kind === 'rank' && c.id !== existing?.id) ? t('calc.problems.rank')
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
      title={existing ? t('calc.editTitle') : t('calc.addTitle')}
      description={t('calc.description')}
      width={kind === 'formula' ? 920 : 520}
      footer={<>
        <span className={cx('mr-auto text-xs', problem && problem !== 'Checking…' ? 'text-danger' : 'text-ink-soft')} role="status">{problem ?? ''}</span>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button variant="primary" disabled={!!problem} onClick={save}>{existing ? t('common.save') : t('calc.addColumn')}</Button>
      </>}
    >
      <div className="grid grid-cols-2 gap-2">
        <Field label={t('calc.calculation')}>
          <Select value={kind} onChange={(k) => setKind(k)} options={CALC_KINDS.map(({ value, label }) => ({ value, label }))} />
        </Field>
        <Field label={t('calc.columnName')}><input className={inputCls} value={caption} onChange={(e) => { setCaption(e.target.value); setCaptionTouched(true); }} /></Field>
      </div>
      <p className="mb-3 text-xs text-ink-soft">{CALC_KINDS.find((k) => k.value === kind)?.hint}</p>

      {kind !== 'formula' && (
        <div className="grid grid-cols-2 gap-2">
          <Field label={t('calc.ofColumn')}>
            <Select value={source} onChange={setSource} options={numericCols.length ? numericCols.map((c) => ({ value: c.column, label: c.caption })) : [{ value: '', label: t('calc.noNumeric') }]} />
          </Field>
          {kind === 'pctGroup' && groupOpts.length > 0 && (
            <Field label={t('calc.shareOf')}>
              <Select value={String(level === -2 ? groupOpts.length - 1 : level)} onChange={(v) => setLevel(Number(v))} options={groupOpts} />
            </Field>
          )}
          {kind === 'running' && (
            <Field label={t('calc.restartAt')}>
              <Select value={String(level === -2 ? groupOpts.length - 1 : level)} onChange={(v) => setLevel(Number(v))} options={[{ value: '-1', label: t('calc.never') }, ...groupOpts.map((o) => ({ ...o, label: t('calc.each', { group: o.label }) }))]} />
            </Field>
          )}
          {kind === 'rank' && (
            <Field label={t('calc.order')}>
              <Select value={dir} onChange={setDir} options={[{ value: 'desc', label: t('calc.largest') }, { value: 'asc', label: t('calc.smallest') }]} />
            </Field>
          )}
        </div>
      )}

      {kind === 'formula' && (
        <>
          <FormulaAssistant quickFields={quickFields} formula={formula} failing={!!state.check && !state.check.ok} onUse={setFormula} />
          <p className="mb-1 text-xs text-ink-faint">{t('calc.formulaHint')}</p>
          <FormulaPanel text={formula} onChange={setFormula} state={state} catalog={catalog.data} fields={fields} />
          <div className="mt-2 w-48">
            <Field label={t('calc.resultType')}>
              <Select value={dataType} onChange={setDataType} options={[{ value: 'NUMERIC', label: t('common.number') }, { value: 'STRING', label: t('common.text') }, { value: 'DATE', label: t('common.date') }]} />
            </Field>
          </div>
        </>
      )}
    </Modal>
  );
}
