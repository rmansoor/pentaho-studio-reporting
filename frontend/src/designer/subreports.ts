/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { crosstabLabel } from './crosstab';
import type { DesignerDocument, DesignerElement, ParameterMapping } from './designerApi';
import { newElement } from './ops';
import { elementsTexts as t } from '../i18n/elements';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
/** RD-11.1 (CWBA-270): a table of contents and an index are sub-reports whose rows the engine collects as the report runs. */
export const TOC = 'toc';
export const INDEX = 'index';
/** Whether an element is a report of its own, opened in its own tab: a sub-report, a table of contents or an index. */
export const isSubReport = (e: { type: string } | null | undefined) => !!e && (e.type === 'sub-report' || e.type === TOC || e.type === INDEX);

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
  if (!sub || (!isSubReport(sub) && !sub.crosstab)) return doc;
  return { ...doc, report: sub, focus, whole: doc };
}

/** The path from the master report to a sub-report, for the breadcrumb: each sub-report on the way. */
export function pathTo(doc: DesignerDocument, focus: string | null): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (e: DesignerElement, trail: DesignerElement[]): boolean => {
    const here = isSubReport(e) || e.crosstab ? [...trail, e] : trail;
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
  if (el.name && !el.name.startsWith('anonymous')) return el.name;
  if (el.type === TOC) return t('subreports.toc');
  if (el.type === INDEX) return t('subreports.index');
  return el.query ? t('subreports.withQuery', { query: el.query }) : t('subreports.plain');
}

/** Root-level bands a banded sub-report can follow (Report Designer's choices). */
export const BANDED_IN = new Set(['report-header', 'report-footer', 'group-header', 'group-footer', 'details-header', 'itemband', 'details-footer', 'no-data-band']);

/**
 * RD-6.1 part 2: a new sub-report with its skeleton, in the engine's order: page header, report header, its one group
 * (header, the details: details header, details, no data, details footer; footer), report footer, page footer,
 * watermark. The server lays these onto the engine's own default parts; more groups come after the first save.
 */
export function newSubReport(name: string, inline: boolean): DesignerElement {
  const band = (type: string) => newElement(type, { children: [] });
  const details = newElement('group-data-body', { children: [band('details-header'), band('itemband'), band('no-data-band'), band('details-footer')] });
  const group = newElement('relational-group', { children: [band('group-header'), details, band('group-footer')], fields: [] });
  return newElement('sub-report', {
    name,
    // as Report Designer makes one: it gets every field of its parent until its parameters are chosen (RD-6.2)
    inputMappings: [{ name: '*', alias: '*' }],
    children: [band('page-header'), band('report-header'), group, band('report-footer'), band('page-footer'), band('watermark')],
    ...(inline ? { styles: { x: '0.0', y: '0.0', 'min-width': '300.0', 'min-height': '60.0' } } : {}),
  });
}

/**
 * RD-11.1: a new table of contents or index, inline in a band, with the engine's data and a first line in its details:
 * a table of contents lists each value of its first level (`group-fields`, chosen in its properties) with its page; an index
 * lists each value of its data field with the pages it is on.
 */
export function newTocIndex(type: typeof TOC | typeof INDEX, name: string): DesignerElement {
  const band = (t: string, children: DesignerElement[] = []) => newElement(t, { children });
  const field = (t: string, f: string, x: number, w: number, align?: string) =>
    newElement(t, { attributes: { [CORE]: { field: f } }, styles: { x: String(x), y: '0.0', 'min-width': String(w), 'min-height': '16.0', ...(align ? { alignment: align } : {}) } });
  const line = type === TOC
    ? [field('text-field', 'group-value-0', 0, 400), field('number-field', 'item-page', 420, 60, 'right')]
    : [field('text-field', 'item-key', 0, 300), field('text-field', 'item-pages', 320, 160)];
  const details = newElement('group-data-body', { children: [band('details-header'), band('itemband', line), band('no-data-band'), band('details-footer')] });
  const group = newElement('relational-group', { children: [band('group-header'), details, band('group-footer')], fields: [] });
  return newElement(type, {
    name,
    query: 'design-time-data',
    attributes: type === TOC ? {} : { [CORE]: { 'index-separator': ', ' } },
    children: [band('page-header'), band('report-header'), group, band('report-footer'), band('page-footer'), band('watermark')],
    styles: { x: '0.0', y: '0.0', 'min-width': '480.0', 'min-height': '40.0' },
  });
}

/** A name for a new sub-report, not yet taken in the report. */
export function newSubReportName(report: DesignerElement, base = 'Sub-report'): string {
  const taken = new Set<string>();
  const walk = (e: DesignerElement) => {
    if (isSubReport(e) && e.name) taken.add(e.name);
    [...(e.children ?? []), ...(e.subreports ?? [])].forEach(walk);
  };
  walk(report);
  let n = 1;
  while (taken.has(`${base} ${n}`)) n++;
  return `${base} ${n}`;
}

/** Whether a sub-report is new (not saved yet): its fields and groups wait for the first save. */
export const isUnsaved = (id: string | undefined) => !!id && id.startsWith('new:');

/** RD-6.2: the report around an open sub-report (the master, or the sub-report it is in). */
export function parentReport(doc: DesignerDocument): DesignerElement | null {
  if (!doc.focus || !doc.whole) return null;
  const path = pathTo(doc.whole, doc.focus);
  return path.length > 1 ? path[path.length - 2] : doc.whole.report;
}

/** Whether a list passes every field. */
export const passesAll = (list: ParameterMapping[] | undefined) => (list ?? []).some((m) => m.name === '*' && m.alias === '*');

/** Why the mappings can't be applied (the server's rules), or null. A mapping the report already has is kept as it is. */
export function mappingsReason(list: ParameterMapping[], imports: boolean, stored: ParameterMapping[] = []): string | null {
  const targets = new Set<string>();
  for (const m of list) {
    const target = imports ? m.alias : m.name;
    if (targets.has(target) && target) return t(imports ? 'subreports.reasons.twoImports' : 'subreports.reasons.twoExports', { target });
    targets.add(target);
    if (stored.some((s) => s.name === m.name && s.alias === m.alias)) continue;
    if (!m.name.trim() || !m.alias.trim()) return t(imports ? 'subreports.reasons.importNeeds' : 'subreports.reasons.exportNeeds');
    if ((m.name === '*') !== (m.alias === '*')) return t('subreports.reasons.star');
    if (!imports && (m.name === '*' || m.name !== m.alias)) return m.name === '*' ? t('subreports.reasons.allExport') : t('subreports.reasons.rename', { alias: m.alias, name: m.name });
    if (target.startsWith('env::')) return t('subreports.reasons.system', { target });
  }
  return null;
}
