/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMemo, useState } from 'react';
import { Button } from '@studio/common/components/ui';
import { formatValue } from '@studio/common/lib/format';
import type { ReportColumn, ReportSpec } from '@studio/common/lib/types';
import type { ReportLine } from '@studio/common/report/reportModel';
import { RulesDialog, rulesSummary, type RuleSample } from '@studio/common/report/RulesDialog';
import { ruleGroups, ruleLevel } from '@studio/common/report/rules';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** The first rows that a column's values are compared within, as the report shows them. */
export function columnSample(spec: ReportSpec, lines: ReportLine[], col: ReportColumn): RuleSample | null {
  const ci = spec.columns.findIndex((c) => c.id === col.id);
  const groups = ci < 0 ? [] : ruleGroups(spec, lines);
  if (!groups.length) return null;
  const names = spec.columns.findIndex((c) => c.dataType === 'STRING');
  const rows = groups[0].map((i, k) => {
    const v = lines[i].values[ci];
    return { label: names >= 0 ? String(lines[i].values[names] ?? '') : t('rules.row', { n: k + 1 }), value: typeof v === 'number' ? v : null, text: formatValue(v, col.dataType, col.format) };
  });
  return { rows, note: ruleLevel(spec) ? t('rules.firstOf', { count: groups.length }) : t('rules.whole') };
}

/** A numeric column's conditional formatting, in the dialog that Report Designer uses too (CWBA-95, CWBA-382). */
export function ColumnRules({ col, spec, lines, onChange }: { col: ReportColumn; spec: ReportSpec; lines: ReportLine[]; onChange: (rules: ReportColumn['rules']) => void }) {
  const [open, setOpen] = useState(false);
  const level = ruleLevel(spec);
  const scope = level ? t('rules.eachGroup', { groups: spec.groups.slice(0, level).map((g) => g.caption).join(', ') }) : t('rules.whole');
  const sample = useMemo(() => (open ? columnSample(spec, lines, col) : null), [open, spec, lines, col]);
  return (
    <div className="my-3">
      <span className="mb-1 block text-xs font-medium text-ink-soft">{t('rules.heading')}</span>
      <p className="mb-1 text-xs text-ink-soft">{rulesSummary(col.rules)}</p>
      <Button size="sm" onClick={() => setOpen(true)}>{col.rules?.length ? t('rules.edit') : t('rules.add')}</Button>
      <RulesDialog open={open} title={t('rules.title', { column: col.caption })} rules={col.rules ?? []} scopes={[{ value: '', label: scope }]} scope="" sample={sample}
        onCancel={() => setOpen(false)} onApply={(rules) => { onChange(rules.length ? rules : undefined); setOpen(false); }} />
    </div>
  );
}
