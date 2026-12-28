/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Button, Modal } from '@studio/common/components/ui';
import { FormulaPanel, useFormulaCheck, type FormulaField } from '@studio/common/report/FormulaPanel';
import { fieldsApi, formulaApi, type ReportField } from './designerApi';
import { propertiesTexts as t } from '../i18n/properties';
import { FormulaAssistant } from './FormulaAssistant';

const SOURCE: Record<string, { group: 'formula.queryColumn' | 'formula.parameter' | 'formula.systemValue'; look?: FormulaField['look'] }> = {
  table: { group: 'formula.queryColumn' }, parameter: { group: 'formula.parameter', look: 'parameter' }, environment: { group: 'formula.systemValue', look: 'system' },
};
const toField = (f: ReportField): FormulaField => {
  const known = SOURCE[f.source];
  const group = known ? t(known.group) : f.source;
  const look = known ? known.look : 'calculated' as const;
  return { name: f.name, look, title: `${f.name} · ${f.label && f.source === 'environment' ? f.label : f.type.split('.').pop()} (${group})` };
};

/**
 * The formula editor (RD-2.2, CWBA-240): the formula panel both report editors share (CWBA-382), with the report's
 * fields, functions and parameters, and evaluation against the first row of the report's data. CWBA-1008: the
 * report assistant, when it is on, writes, explains and fixes the formula; its proposal only replaces the text here.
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
  useEffect(() => { if (open) setText(formula); }, [open, formula]);
  const state = useFormulaCheck(text, open, formulaApi.check);
  const catalog = useQuery({ queryKey: ['formulaFunctions'], queryFn: ({ signal }) => formulaApi.functions(signal), enabled: open, staleTime: Infinity });
  const fields = useQuery({ queryKey: ['designerFields', path, fileVersion], queryFn: ({ signal }) => fieldsApi.get(path, signal), enabled: open, staleTime: Infinity, retry: false });
  const list = useMemo(() => (fields.data?.fields ?? []).map(toField), [fields.data]);

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onCancel(); }} title={title} width={920}
      description={t('formula.description')}
      footer={<>
        {onRemove && <Button variant="ghost" className="mr-auto text-danger" onClick={onRemove}>{t('formula.remove')}</Button>}
        <Button variant="ghost" onClick={onCancel}>{t('common.cancel')}</Button>
        <Button disabled={!state.check?.ok} onClick={() => onSave(text)}>{t('formula.save')}</Button>
      </>}>
      {open && <FormulaAssistant path={path} formula={text} failing={!!state.check && !state.check.ok} onUse={setText} />}
      <FormulaPanel text={text} onChange={setText} state={state} catalog={catalog.data} fields={list} fieldsError={fields.data?.error ?? fields.error?.message}
        evaluate={(f) => formulaApi.evaluate(f, path)} leadingEquals />
    </Modal>
  );
}
