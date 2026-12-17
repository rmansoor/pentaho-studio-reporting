import { crosstabLabel } from './crosstab';
import type { DesignerDocument, DesignerElement } from './designerApi';

/**
 * RD-6.1 (CWBA-257): a sub-report opened in its own tab is a view of the document: the same document with the
 * sub-report as its report. Everything the designer does is by element id, so edits made in the view go to the whole
 * document's history; only the layout and field lists ask the server for that sub-report (`focus`).
 */
export function find(e: DesignerElement, id: string): DesignerElement | null {
  if (e.id === id) return e;
  for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
    const f = find(c, id);
    if (f) return f;
  }
  return null;
}

/** The view of `doc` with sub-report `focus` as its report; the document itself when there is none (or it is gone). */
export function viewOf(doc: DesignerDocument, focus: string | null): DesignerDocument {
  if (!focus) return doc;
  const sub = find(doc.report, focus);
  if (!sub || (sub.type !== 'sub-report' && !sub.crosstab)) return doc;
  return { ...doc, report: sub, focus, whole: doc };
}

/** The path from the master report to a sub-report, for the breadcrumb: each sub-report on the way. */
export function pathTo(doc: DesignerDocument, focus: string | null): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (e: DesignerElement, trail: DesignerElement[]): boolean => {
    const here = e.type === 'sub-report' || e.crosstab ? [...trail, e] : trail;
    if (e.id === focus) {
      out.push(...here);
      return true;
    }
    return [...(e.children ?? []), ...(e.subreports ?? [])].some((c) => walk(c, here));
  };
  if (focus) walk(doc.report, []);
  return out;
}

/** A sub-report's name for tabs and menus. */
export function subReportLabel(el: DesignerElement): string {
  if (el.crosstab) return crosstabLabel(el);
  return el.name && !el.name.startsWith('anonymous') ? el.name : el.query ? `Sub-report (${el.query})` : 'Sub-report';
}
