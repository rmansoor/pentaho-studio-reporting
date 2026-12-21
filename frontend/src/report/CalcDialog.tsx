import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Field, Modal, Select, cx, inputCls } from '@studio/common/components/ui';
import { uid } from '@studio/common/lib/history';
import type { CalcDef, CalcKind, MetaColumn, ReportColumn, ReportSpec } from '@studio/common/lib/types';
import { FormulaPanel, useFormulaCheck, type FormulaField } from '@studio/common/report/FormulaPanel';
import { quickFormulas } from './formulaService';
import { CALC_KINDS, calcFieldName, defaultCaption, hiddenRefs, knownFields } from './calc';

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
    const report: FormulaField[] = [...spec.groups.map((g) => ({ name: g.column, label: g.caption, group: 'Report' })), ...spec.columns.filter((c) => c.column !== existing?.column).map((c) => ({ name: c.column, label: c.caption, group: c.calc ? 'Calculated' : 'Report', ...(c.calc ? { look: 'calculated' as const } : {}) }))];
    const inReport = new Set(report.map((r) => r.name));
    return [...report, ...[...model.values()].filter((m) => !inReport.has(m.id)).map((m) => ({ name: m.id, label: m.name, group: 'Model, not in the report', look: 'system' as const }))];
  }, [spec, model, existing]);

  const groupOpts = spec.groups.map((g, i) => ({ value: String(i), label: g.caption }));
  const problem =
    !caption.trim() ? 'Give the column a name.'
      : kind === 'formula' ? state.problem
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
      width={kind === 'formula' ? 920 : 520}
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
        <>
          <p className="mb-1 text-xs text-ink-faint">Fields go in square brackets; separate arguments with ; — e.g. ([Sales] - [Cost]) / [Sales]</p>
          <FormulaPanel text={formula} onChange={setFormula} state={state} catalog={catalog.data} fields={fields} />
          <div className="mt-2 w-48">
            <Field label="Result type">
              <Select value={dataType} onChange={setDataType} options={[{ value: 'NUMERIC', label: 'Number' }, { value: 'STRING', label: 'Text' }, { value: 'DATE', label: 'Date' }]} />
            </Field>
          </div>
        </>
      )}
    </Modal>
  );
}
