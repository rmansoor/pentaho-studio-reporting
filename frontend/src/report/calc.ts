import type { CalcDef, CalcKind, MetaColumn, ReportColumn, ReportSpec } from '@studio/common/lib/types';

export const CALC_KINDS: { value: CalcKind; label: string; hint: string }[] = [
  { value: 'formula', label: 'Formula', hint: 'Your own OpenFormula expression over the report fields.' },
  { value: 'pctTotal', label: '% of total', hint: 'Each row’s share of the report total.' },
  { value: 'pctGroup', label: '% of group', hint: 'Each row’s share of its group’s total.' },
  { value: 'running', label: 'Running total', hint: 'Cumulative sum down the rows.' },
  { value: 'rank', label: 'Rank', hint: 'Rank within the innermost group; sorts the rows by the column.' },
  { value: 'diffPrev', label: 'Difference from previous', hint: 'This row minus the row above, within the innermost group.' },
];

/** Field names a formula references ([name]). */
export function formulaRefs(formula: string): string[] {
  return [...new Set([...formula.matchAll(/\[([^\]]+)\]/g)].map((m) => m[1]))];
}

/** Model fields a formula uses that the query does not already fetch: fetched alongside, not shown. */
export function hiddenRefs(spec: ReportSpec, formula: string, model: Map<string, MetaColumn>): CalcDef['refs'] {
  const queried = new Set([...spec.groups.map((g) => g.column), ...spec.columns.filter((c) => !c.calc).map((c) => c.column)]);
  // an aggregated report needs the extra fields aggregated too, or they would split its rows
  const aggregated = spec.columns.some((c) => !c.calc && c.aggregation !== 'NONE');
  const refs = formulaRefs(formula)
    .filter((n) => !queried.has(n) && model.has(n))
    .map((n) => {
      const m = model.get(n)!;
      return { column: n, aggregation: aggregated && m.dataType === 'NUMERIC' ? (m.defaultAggregation && m.defaultAggregation !== 'NONE' ? m.defaultAggregation : 'SUM') : 'NONE' };
    });
  return refs.length ? refs : undefined;
}

/** A unique field name for a new calculated column, from its caption. */
export function calcFieldName(caption: string, spec: ReportSpec, model: Map<string, MetaColumn>): string {
  const base = 'calc_' + (caption.toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '').slice(0, 30) || 'column');
  const taken = new Set([...spec.columns.map((c) => c.column), ...spec.groups.map((g) => g.column), ...model.keys()]);
  let name = base;
  for (let i = 2; taken.has(name); i++) name = `${base}_${i}`;
  return name;
}

/** Fields a formula of this column may use: query fields, model fields and the other calculated columns. */
export function knownFields(spec: ReportSpec, model: Map<string, MetaColumn>, self?: string): string[] {
  return [...new Set([...spec.groups.map((g) => g.column), ...spec.columns.filter((c) => c.column !== self).map((c) => c.column), ...model.keys()])];
}

export function defaultCaption(kind: CalcKind, source?: ReportColumn): string {
  const label = CALC_KINDS.find((k) => k.value === kind)?.label ?? 'Calculated';
  return kind === 'formula' || !source ? (kind === 'formula' ? 'Calculated' : label) : `${source.caption} ${label.toLowerCase()}`;
}
