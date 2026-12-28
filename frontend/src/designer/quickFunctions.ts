/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerElement, DocValue, ReportFunction } from './designerApi';
import { CORE } from './canvasStyle';
import { groupChain } from './groups';
import { newElement, type Op } from './ops';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * RD-5.3 (CWBA-256): quick functions. Right-click a numeric field to add a sum, count, average, min, max, percentage
 * or running total for a group or the whole report: the function (the engine's own, as Report Designer adds it) and a
 * number field showing it, as one undo step. Totals go in the group's footer (or the report footer); a running total
 * or a percentage goes under the field, in the details.
 */
export type QuickKind = 'sum' | 'count' | 'average' | 'min' | 'max' | 'percent' | 'running';

const F = 'org.pentaho.reporting.engine.classic.core.function.';
// the labels name new functions, so they stay English; the dialog shows total.kinds in the user's language (CWBA-54)
export const QUICK: Record<QuickKind, { label: string; cls: string; where: 'footer' | 'details'; field: boolean }> = {
  sum: { label: 'Sum', cls: `${F}ItemSumFunction`, where: 'footer', field: true },
  count: { label: 'Count', cls: `${F}ItemCountFunction`, where: 'footer', field: false },
  average: { label: 'Average', cls: `${F}ItemAvgFunction`, where: 'footer', field: true },
  min: { label: 'Minimum', cls: `${F}ItemMinFunction`, where: 'footer', field: true },
  max: { label: 'Maximum', cls: `${F}ItemMaxFunction`, where: 'footer', field: true },
  percent: { label: 'Percent of total', cls: `${F}ItemPercentageFunction`, where: 'details', field: true },
  running: { label: 'Running total', cls: `${F}ItemSumFunction`, where: 'details', field: true },
};
export const QUICK_KINDS = Object.keys(QUICK) as QuickKind[];

/** The field a numeric field element shows, or null when it isn't one. */
export function numericField(el: DesignerElement | undefined): string | null {
  if (!el || el.type !== 'number-field') return null;
  const f = el.attributes?.[CORE]?.field;
  return typeof f === 'string' && f ? f : null;
}

/** Where a total can be for: each group (outermost first) by its name, or the whole report. */
export function scopes(doc: DesignerDocument): { key: string; label: string; group?: string; footer: string }[] {
  const out: { key: string; label: string; group?: string; footer: string }[] = [];
  for (const g of groupChain(doc.report)?.groups ?? []) {
    const fields = (g.fields ?? []).join(', ');
    out.push({ key: g.id, label: `${g.name || t('total.unnamedGroup')}${fields ? ` (${fields})` : ''}`, group: g.name, footer: g.children![2].id });
  }
  const footer = (doc.report.children ?? []).find((c) => c.type === 'report-footer');
  if (footer) out.push({ key: 'report', label: t('total.wholeReport'), footer: footer.id });
  return out;
}

function find(root: DesignerElement, id: string, parent: DesignerElement | null = null): { el: DesignerElement; parent: DesignerElement | null } | null {
  if (root.id === id) return { el: root, parent };
  for (const c of root.children ?? []) {
    const f = find(c, id, root);
    if (f) return f;
  }
  return null;
}

const num = (v: DocValue | undefined) => (typeof v === 'number' ? v : typeof v === 'string' && v !== '' && !isNaN(Number(v)) ? Number(v) : 0);

/** The ops that add a quick function for {@code elementId} (a numeric field), or the reason it can't. */
export function quickOps(doc: DesignerDocument, elementId: string, kind: QuickKind, scopeKey: string): { ops: Op[]; name: string } | { error: string } {
  const at = find(doc.report, elementId);
  const field = numericField(at?.el);
  if (!at || !field || !at.parent) return { error: t('total.chooseField') };
  const scope = scopes(doc).find((s) => s.key === scopeKey);
  if (!scope) return { error: t('total.chooseScope') };
  if (scope.key !== 'report' && !scope.group) return { error: t('total.nameGroup') };
  const q = QUICK[kind];
  const taken = new Set((doc.report.expressions ?? []).map((x) => x.name ?? ''));
  const base = `${field}_${q.label.replace(/[^A-Za-z]+/g, '')}${scope.group ? `_${scope.group.replace(/[^A-Za-z0-9]+/g, '')}` : ''}`;
  let name = base;
  for (let i = 2; taken.has(name); i++) name = `${base}${i}`;
  const properties: Record<string, unknown> = {};
  if (q.field) properties.field = field;
  if (scope.group) properties.group = scope.group;
  // the engine's percentage is a fraction only with scaleToHundred off; the 0.0% format then shows it once
  if (kind === 'percent') properties.scaleToHundred = 'false';
  const fn: ReportFunction & { name: string } = { class: q.cls, name, properties };

  // the field showing it: the source's width, height, font and format, in the footer under its column or under it
  const src = at.el;
  const x = num(src.styles.x);
  const w = num(src.styles['min-width']) || 80;
  const h = num(src.styles['min-height']) || 14;
  const target = q.where === 'footer' ? find(doc.report, scope.footer)!.el : at.parent;
  const below = (target.children ?? [])
    .filter((c) => num(c.styles.x) < x + w && x < num(c.styles.x) + (num(c.styles['min-width']) || 0))
    .reduce((m, c) => Math.max(m, num(c.styles.y) + (num(c.styles['min-height']) || 0)), q.where === 'details' ? num(src.styles.y) + h : 0);
  const pt = (n: number) => n.toFixed(1); // the document keeps points as text, as the engine writes them
  const styles: Record<string, DocValue> = { ...src.styles, x: pt(x), y: pt(below), 'min-width': pt(w), 'min-height': pt(h) };
  const core: Record<string, DocValue> = { ...(src.attributes?.[CORE] ?? {}), field: name };
  delete core.name;
  if (kind === 'count') core['format-string'] = '#,##0';
  if (kind === 'percent') core['format-string'] = '0.0%';
  const el = newElement('number-field', { attributes: { ...src.attributes, [CORE]: core }, styles, attributeExpressions: {}, styleExpressions: {} });
  return {
    name,
    ops: [
      // RD-6.1: in a sub-report's tab, its own functions
      { kind: 'addFunction', expression: fn, ...(doc.focus ? { report: doc.report.id } : {}) },
      { kind: 'insert', parent: target.id, index: (target.children ?? []).length, element: el },
    ],
  };
}
