/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { CHART, chartUses, pasteableChart } from './charts';
import type { DesignerDocument, DesignerElement, DesignerMetadata, DocValue } from './designerApi';
import { messageFields } from '@studio/common/report/formatPatterns';
import { CONTAINERS, newId, type Op } from './ops';
import { designerTexts as tx } from '../i18n/designer';

/**
 * Copy, cut, paste, duplicate and paste format (RD-1.7, CWBA-236). The clipboard holds elements as JSON: in this page,
 * in this browser (other tabs) and on the system clipboard, so elements move between reports. Pasted elements are new
 * elements (new: ids), so the server checks every value as for an insert: types, converters, image sources,
 * expressions. Clipboard text from elsewhere is untrusted: it is size-capped and rebuilt from a known shape before it
 * touches a document.
 */

export const CLIP_KIND = 'pentaho-report-elements';
/** The largest clipboard text read (an embedded upload of 5 MB is about 6.7 MB of base64). */
export const MAX_CLIP_CHARS = 8 * 1024 * 1024;
export const MAX_ELEMENTS = 500;
export const MAX_DEPTH = 8;
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

/** Types that can be pasted: those the palette inserts (RD-1.3); others are read-only on the web. */
export const PASTEABLE = new Set(['label', 'text-field', 'number-field', 'date-field', 'message', 'content', 'content-field', 'rectangle', 'ellipse', 'horizontal-line', 'vertical-line', 'band', CHART, 'simple-barcodes', 'bar-sparkline', 'line-sparkline', 'pie-sparkline', 'survey-scale', 'resource-label', 'resource-field', 'resource-message']);

export interface Clip {
  kind: typeof CLIP_KIND;
  version: 1;
  /** The report the elements were copied from (an image file inside it doesn't exist in another report). */
  source: string;
  elements: DesignerElement[];
}

/** The selected elements that can be copied: inside a band, outermost only (a band's elements come with it). */
export function copyable(report: DesignerElement, ids: string[]): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (e: DesignerElement, parentIsBand: boolean) => {
    if (parentIsBand && ids.includes(e.id)) {
      out.push(e);
      return;
    }
    for (const c of e.children ?? []) walk(c, CONTAINERS.has(e.type));
  };
  walk(report, false);
  return out;
}

export function copyClip(doc: DesignerDocument, ids: string[]): Clip | null {
  const elements = copyable(doc.report, ids);
  return elements.length ? { kind: CLIP_KIND, version: 1, source: doc.path, elements: structuredClone(elements) } : null;
}

/** Clipboard text as a clip, rebuilt from its known parts only, or why it isn't one. */
export function parseClip(text: string | null | undefined): { clip: Clip } | { error: string } {
  if (!text) return { error: tx('clipboard.empty') };
  if (text.length > MAX_CLIP_CHARS) return { error: tx('clipboard.tooMuch') };
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch {
    return { error: tx('clipboard.notElements') };
  }
  if (!isObj(raw) || raw.kind !== CLIP_KIND || raw.version !== 1 || !Array.isArray(raw.elements)) return { error: tx('clipboard.notElements') };
  const count = { n: 0 };
  try {
    const elements = raw.elements.map((e) => element(e, 0, count));
    if (!elements.length) return { error: tx('clipboard.noElements') };
    return { clip: { kind: CLIP_KIND, version: 1, source: typeof raw.source === 'string' ? raw.source.slice(0, 2000) : '', elements } };
  } catch (e) {
    return { error: tx('clipboard.cantPaste', { reason: (e as Error).message }) };
  }
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);

function element(v: unknown, depth: number, count: { n: number }): DesignerElement {
  if (!isObj(v)) throw new Error('an element is not an object');
  if (++count.n > MAX_ELEMENTS) throw new Error(`more than ${MAX_ELEMENTS} elements`);
  if (depth > MAX_DEPTH) throw new Error('elements nested too deeply');
  if (typeof v.type !== 'string' || !/^[a-z][a-z0-9-]{0,60}$/.test(v.type)) throw new Error('an element has no valid type');
  const out: DesignerElement = {
    id: typeof v.id === 'string' ? v.id.slice(0, 200) : 'x',
    type: v.type,
    attributes: nested(v.attributes, value),
    styles: flat(v.styles, value),
    attributeExpressions: nested(v.attributeExpressions, expression),
    styleExpressions: flat(v.styleExpressions, expression),
  };
  if (typeof v.name === 'string') out.name = v.name.slice(0, 1000);
  if (typeof v.readOnly === 'string') out.readOnly = v.readOnly.slice(0, 500);
  if (v.subreports !== undefined || v.query !== undefined || v.dataSources !== undefined) throw new Error('sub-reports can\'t be pasted');
  if (v.children !== undefined) {
    if (!Array.isArray(v.children)) throw new Error('an element\'s children are not a list');
    out.children = v.children.map((c) => element(c, depth + 1, count));
  }
  return out;
}

function flat<T>(v: unknown, each: (x: unknown) => T): Record<string, T> {
  if (v === undefined) return {};
  if (!isObj(v)) throw new Error('a value list is not an object');
  const out: Record<string, T> = {};
  for (const [k, x] of Object.entries(v)) {
    if (k.length > 200) throw new Error('a name is too long');
    out[k] = each(x);
  }
  return out;
}

function nested<T>(v: unknown, each: (x: unknown) => T): Record<string, Record<string, T>> {
  return flat(v, (ns) => flat(ns, each));
}

/** A value: a string, or a structured value of plain JSON (the server decides what it may be). */
function value(v: unknown): DocValue {
  if (typeof v === 'string') return v;
  if (isObj(v)) return JSON.parse(JSON.stringify(v)) as DocValue;
  throw new Error('a value is neither text nor a structured value');
}

function expression(v: unknown): unknown {
  if (!isObj(v) || typeof v.class !== 'string') throw new Error('an expression has no class');
  const out: Record<string, unknown> = { class: v.class.slice(0, 300), properties: flat(v.properties, (p) => (typeof p === 'string' ? p : value(p))) };
  if (typeof v.name === 'string') out.name = v.name.slice(0, 500);
  return out;
}

/** Field names a report already uses: its elements' fields, group fields, parameters and expressions' names. */
export function knownFields(doc: DesignerDocument): Set<string> {
  const out = new Set<string>(doc.parameters.map((p) => p.name));
  const walk = (e: DesignerElement) => {
    usedFields(e).forEach((x) => out.add(x));
    (e.fields ?? []).forEach((x) => out.add(x));
    const ex = (e as unknown as { expressions?: { name?: string }[] }).expressions;
    if (Array.isArray(ex)) ex.forEach((x) => x?.name && out.add(x.name));
    [...(e.children ?? []), ...(e.subreports ?? [])].forEach(walk);
  };
  walk(doc.report);
  return out;
}

/** The fields an element shows: its field, the $(FIELD) references of a message, or a chart's data. */
function usedFields(e: DesignerElement): string[] {
  const core = e.attributes[CORE] ?? {};
  const out: string[] = [];
  if (typeof core.field === 'string' && core.field) out.push(core.field);
  if (e.type === 'message' && typeof core.value === 'string') out.push(...messageFields(core.value).map((f) => f.field));
  out.push(...chartUses(e));
  return out;
}

export interface Paste {
  ops: Op[];
  /** The new elements' ids (to select them). */
  ids: string[];
  /** Elements left out, and why. */
  refused: string[];
  /** What pasted elements had to leave behind (a chart's script). */
  notes: string[];
  /** Fields the pasted elements use that the report doesn't (check its query has them). */
  missingFields: string[];
}

/**
 * The operations that paste a clip into a band: each element a new element (new ids at every depth), last in the band;
 * moved by `offset` (duplicate). Read-only types, images embedded in a report, and image files of another report are
 * left out with the reason.
 */
export function pasteOps(clip: Clip, doc: DesignerDocument, band: DesignerElement, offset = { x: 0, y: 0 }): Paste {
  const out: Paste = { ops: [], ids: [], refused: [], notes: [], missingFields: [] };
  const known = knownFields(doc);
  const fields = new Set<string>();
  const label = (e: DesignerElement) => `${e.type}${e.name && !e.name.startsWith('anonymous') ? ` "${e.name}"` : ''}`;
  const problem = (e: DesignerElement): string | null => {
    if (e.readOnly || !PASTEABLE.has(e.type)) return tx('clipboard.cantAdd', { element: label(e) });
    for (const ns of Object.values(e.attributes)) {
      for (const v of Object.values(ns)) {
        if (isObj(v) && '$embedded' in v) return tx('clipboard.embedded', { element: label(e) });
        if (isObj(v) && '$resource' in v && clip.source !== doc.path) return tx('clipboard.otherReport', { element: label(e) });
      }
    }
    for (const c of e.children ?? []) {
      const p = problem(c);
      if (p) return p;
    }
    return null;
  };
  const renew = (from: DesignerElement, top: boolean): DesignerElement => {
    const { el: e, notes } = pasteableChart(from, clip.source === doc.path);
    out.notes.push(...notes);
    usedFields(e).forEach((x) => fields.add(x));
    const styles = { ...e.styles };
    if (top) {
      for (const [k, d] of [['x', offset.x], ['y', offset.y]] as const) {
        const n = Number(styles[k] ?? '0');
        if (d && typeof styles[k] !== 'object' && Number.isFinite(n) && n >= 0) styles[k] = String(Math.round((n + d) * 100) / 100);
      }
    }
    const { readOnly: _r, ...rest } = e;
    return { ...structuredClone(rest), id: newId(), styles, ...(e.children ? { children: e.children.map((c) => renew(c, false)) } : {}) };
  };
  let index = band.children?.length ?? 0;
  for (const e of clip.elements) {
    const p = problem(e);
    if (p) {
      out.refused.push(p);
      continue;
    }
    const n = renew(e, true);
    out.ops.push({ kind: 'insert', parent: band.id, index: index++, element: n });
    out.ids.push(n.id);
  }
  out.missingFields = [...fields].filter((f) => !known.has(f)).sort();
  return out;
}

/** Report Designer's paste format leaves out position, size and layout (PasteFormatAction.isFiltered). */
const NOT_FORMAT = new Set(['x', 'y', 'min-width', 'min-height', 'width', 'height', 'max-width', 'max-height', 'layout']);

/**
 * Paste format: the first copied element's styles onto the selected elements (those each one's type has), and its
 * format string onto elements of the same type, as Report Designer's PasteFormatAction.
 */
export function pasteFormatOps(source: DesignerElement, targets: DesignerElement[], md: DesignerMetadata | undefined): Op[] {
  const ops: Op[] = [];
  const stylesOf = (type: string) => new Set(md?.elements.find((e) => e.name === type)?.styles ?? []);
  const format = source.attributes[CORE]?.['format-string'];
  for (const t of targets) {
    const has = stylesOf(t.type);
    for (const [k, v] of Object.entries(source.styles)) {
      if (NOT_FORMAT.has(k) || !has.has(k) || typeof v !== 'string') continue;
      if (t.styles[k] !== v) ops.push({ kind: 'style', id: t.id, name: k, value: v });
    }
    if (t.type === source.type && t.attributes[CORE]?.['format-string'] !== format && (format === undefined || typeof format === 'string')) {
      ops.push({ kind: 'attribute', id: t.id, ns: CORE, name: 'format-string', value: format });
    }
  }
  return ops;
}

// ---------- the clipboard itself: this page, other tabs (localStorage), the system clipboard ----------

const STORE = 'studio-reporting.designer.clipboard';
let memory: string | null = null;

export function remember(clip: Clip): string {
  const text = JSON.stringify(clip);
  memory = text;
  try {
    if (text.length <= 4 * 1024 * 1024) window.localStorage.setItem(STORE, text);
    else window.localStorage.removeItem(STORE);
  } catch {
    /* storage full or blocked: this page still has it */
  }
  return text;
}

/** What was copied last in the designer: in any tab of this browser, else (storage blocked or full) in this page. */
export function recalled(): string | null {
  try {
    return window.localStorage.getItem(STORE) ?? memory;
  } catch {
    return memory;
  }
}
