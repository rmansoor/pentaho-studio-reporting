/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerElement } from './designerApi';
import { apply, type Edited, type Op } from './ops';
import { dataChanged, hasQuick, type QuickMode } from './quickMode';
import { isSubReport } from './subreports';
import { designerTexts as t } from '../i18n/designer';

/** What the server compares to say "data" (CWBA-384, QuickPrint): every report's query, limits, parameters and sources. */
export function dataKey(report: DesignerElement): string {
  const found: unknown[] = [];
  const walk = (e: DesignerElement) => {
    if (e.type === 'master-report' || isSubReport(e) || e.dataSources || e.crosstab) {
      found.push([e.query ?? null, e.queryLimit ?? null, e.queryTimeout ?? null, e.inputMappings ?? [], e.exportMappings ?? [],
        (e.dataSources ?? []).map((s) => [s.class, s.queries, s.table, s.mdx, s.mql && { ...s.mql, builder: undefined }, s.sql])]);
    }
    e.children?.forEach(walk);
    e.subreports?.forEach(walk);
  };
  walk(report);
  return JSON.stringify(found);
}

/** Would this edit change the data? False for one that can't be applied; applying it then says why. */
export function changesData(doc: DesignerDocument, op: Op): boolean {
  try {
    return dataKey(apply(doc, op).doc.report) !== dataKey(doc.report);
  } catch {
    return false;
  }
}

/**
 * Can Quick be used with the report as it is now? The server said it for the saved report; the data may have been changed
 * since, or that change undone. `failed` is the data as it was when the Quick settings couldn't be kept.
 */
export function quickNow(d: DesignerDocument, failed?: string): QuickMode | undefined {
  const said = d.quick;
  // an element added, deleted or moved here: Quick now offers what a layout edited by hand allows (3a, 3b)
  const q = said && editedHere(d) ? { ...said, mode: 'designer' as const, reasons: [{ code: 'moved', text: t('editor.editedByHand') }, ...said.reasons] } : said;
  const base = d.quickState?.data ?? failed;
  if (!q || base === undefined) return q;
  if (dataKey(d.report) === base) return d.quickState && !hasQuick(q) ? d.quickState.quick : q;
  return dataChanged(q) || !q.hasSettings ? q : { mode: 'designer', hasSettings: true, reasons: [{ code: 'data', text: t('editor.otherData') }, ...q.reasons] };
}

/** Goes on once an edit is made: at once, or after the author's answer about a change of the data. Not when it wasn't made. */
export function afterEdit(made: Edited, then: () => void) {
  if (made instanceof Promise) void made.then((ok) => { if (ok) then(); });
  else if (made !== false) then();
}

/** Where every element is: what the server compares to say "edited by hand" (added, deleted, moved). */
export function layoutKey(report: DesignerElement): string {
  const out: string[] = [];
  const walk = (e: DesignerElement) => {
    for (const k of ['children', 'subreports'] as const) e[k]?.forEach((c) => { out.push(`${e.id}>${c.id}`); walk(c); });
  };
  walk(report);
  return out.join('\n');
}

/** The report as the server last described it: from then on an element added, deleted or moved is a hand edit. */
export const described = (d: DesignerDocument, quick: QuickMode | undefined): DesignerDocument => ({ ...d, quick, layoutBase: layoutKey(d.report) });

/** The layout as it is now, against what the server said: Quick made it, and it was changed here since. */
export const editedHere = (d: DesignerDocument): boolean => d.quick?.mode === 'quick' && d.layoutBase !== undefined && layoutKey(d.report) !== d.layoutBase;

/** What an edit does to the layout, for the banner (3a): the first element it adds, deletes or moves. */
export function handEdit(doc: DesignerDocument, op: Op): { code: 'added' | 'deleted' | 'moved'; name: string } | null {
  if (op.kind === 'batch') {
    for (const o of op.ops) {
      const r = handEdit(doc, o);
      if (r) return r;
    }
    return null;
  }
  const named = (e: DesignerElement | undefined) => e?.name || e?.fields?.[0] || e?.type || '';
  if (op.kind === 'insert') return { code: 'added', name: named(op.element) };
  if (op.kind === 'delete') return { code: 'deleted', name: named(find(doc.report, op.id)) };
  if (op.kind === 'move') return { code: 'moved', name: named(find(doc.report, op.id)) };
  return null;
}

function find(e: DesignerElement, id: string): DesignerElement | undefined {
  if (e.id === id) return e;
  for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
    const f = find(c, id);
    if (f) return f;
  }
  return undefined;
}
