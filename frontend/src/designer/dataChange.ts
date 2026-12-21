import type { DesignerDocument, DesignerElement } from './designerApi';
import { apply, type Edited, type Op } from './ops';
import { dataChanged, hasQuick, type QuickMode } from './quickMode';

/** What the server compares to say "data" (CWBA-384, QuickPrint): every report's query, limits, parameters and sources. */
export function dataKey(report: DesignerElement): string {
  const found: unknown[] = [];
  const walk = (e: DesignerElement) => {
    if (e.type === 'master-report' || e.type === 'sub-report' || e.dataSources || e.crosstab) {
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
  const q = d.quick;
  const base = d.quickState?.data ?? failed;
  if (!q || base === undefined) return q;
  if (dataKey(d.report) === base) return d.quickState && !hasQuick(q) ? d.quickState.quick : q;
  return dataChanged(q) || !q.hasSettings ? q : { mode: 'designer', hasSettings: true, reasons: [{ code: 'data', text: 'Another data source or query' }, ...q.reasons] };
}

/** Goes on once an edit is made: at once, or after the author's answer about a change of the data. Not when it wasn't made. */
export function afterEdit(made: Edited, then: () => void) {
  if (made instanceof Promise) void made.then((ok) => { if (ok) then(); });
  else if (made !== false) then();
}
