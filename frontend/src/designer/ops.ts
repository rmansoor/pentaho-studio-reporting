import type { DesignerDocument, DesignerElement, DocValue } from './designerApi';

/**
 * Every edit in the web Report Designer is an operation on the document (RD-0.5, CWBA-227), so it can be undone and
 * redone, and a save sends the document they produced. Applying an operation returns the new document (the old one
 * is untouched) and the operation that undoes it.
 */
export type Op =
  | { kind: 'attribute'; id: string; ns: string; name: string; value: DocValue | undefined }
  | { kind: 'style'; id: string; name: string; value: DocValue | undefined }
  | { kind: 'attributeExpression'; id: string; ns: string; name: string; value: unknown }
  | { kind: 'styleExpression'; id: string; name: string; value: unknown }
  | { kind: 'rename'; id: string; name: string | undefined }
  /** RD-2.5: a function added at the end of the report's functions (the server builds it through its allow-list). */
  /** report: RD-6.1, the (sub-)report the function belongs to; the master report when left out. */
  | { kind: 'addFunction'; expression: { class: string; name: string; properties?: Record<string, unknown> }; report?: string }
  | { kind: 'removeFunction'; name: string; report?: string }
  /** RD-5.2: the report's functions as a whole (added, edited, renamed, reordered, removed). */
  | { kind: 'functions'; expressions: import('./designerApi').ReportFunction[]; report?: string }
  /** RD-3.1: a report's data sources (their queries) and active query, as one change. */
  | { kind: 'data'; id: string; dataSources: import('./designerApi').DataSource[]; query: string | null; queryLimit?: number; queryTimeout?: number }
  /** RD-4.1: the report's parameters (the whole list: added, changed, reordered, deleted). */
  | { kind: 'parameters'; parameters: import('./designerApi').ReportParameter[] }
  /** RD-2.6: one of the report's properties (title, author, …, encodings); undefined clears it. */
  | { kind: 'property'; name: import('./reportSettings').PropertyKey; value: string | undefined }
  /** RD-1.6: morph, an element becoming another basic type in place (its values are separate operations). */
  | { kind: 'retype'; id: string; type: string }
  /** RD-9.1: a crosstab's definition and query (the server makes its headers and cells from them). */
  | { kind: 'crosstab'; id: string; query: string; definition: import('./designerApi').CrosstabDefinition }
  | { kind: 'insert'; parent: string; index: number; element: DesignerElement }
  | { kind: 'delete'; id: string }
  | { kind: 'move'; id: string; parent: string; index: number }
  /** RD-5.1: a report's groups as a whole (added, removed, reordered, nested, their fields and options): its root group replaced. */
  | { kind: 'groups'; report: string; rootGroup: DesignerElement }
  /** RD-6.1: a root-level band's banded sub-reports as a whole (added, removed). */
  | { kind: 'subreports'; band: string; subreports: DesignerElement[] }
  /** RD-6.2: what a sub-report imports from its parent and exports to it, as one change. */
  | { kind: 'mappings'; id: string; inputMappings: import('./designerApi').ParameterMapping[]; exportMappings: import('./designerApi').ParameterMapping[] }
  /** Several operations as one undo step (for example a paste or an alignment of many elements). */
  /** RD-10.2: the report's own files, as the save sends them */
  | { kind: 'resources'; resources: import('./resources').BundleFile[] }
  /** RD-10.1: the report's style rules and the style file it uses. */
  | { kind: 'stylesheet'; stylesheet: import('./styles').StyleSheet }
  | { kind: 'batch'; ops: Op[] };

/** What an edit answers: whether it was made; later, when the author is asked first (a change of the data, CWBA-383). */
export type Edited = boolean | void | Promise<boolean>;

/** Element types whose children can change (the fixed structure can't: report, groups, group bodies). */
export const CONTAINERS = new Set(['band', 'page-header', 'page-footer', 'report-header', 'report-footer', 'group-header', 'group-footer', 'details-header', 'details-footer', 'itemband', 'no-data-band', 'watermark']);

export class OpError extends Error {}

/** Types an element can be morphed between (WebEditable.MORPHABLE on the server): the palette's, except bands. */
export const MORPHABLE = new Set(['label', 'text-field', 'number-field', 'date-field', 'message', 'content', 'content-field', 'rectangle', 'ellipse', 'horizontal-line', 'vertical-line']);

let seq = 0;
/** An id for a new element: the server creates elements whose id starts with "new:" (DocumentApplier.NEW). */
export const newId = () => `new:${Date.now().toString(36)}-${(seq++).toString(36)}`;

/** A new, empty element of a palette type. */
export function newElement(type: string, extra: Partial<DesignerElement> = {}): DesignerElement {
  return { id: newId(), type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(type === 'band' ? { children: [] } : {}), ...extra };
}

interface Located {
  el: DesignerElement;
  parent: DesignerElement | null;
  index: number;
}

function locate(root: DesignerElement, id: string, parent: DesignerElement | null = null, index = -1): Located | null {
  if (root.id === id) return { el: root, parent, index };
  const kids = root.children ?? [];
  for (let i = 0; i < kids.length; i++) {
    const f = locate(kids[i], id, root, i);
    if (f) return f;
  }
  for (const s of root.subreports ?? []) {
    const f = locate(s, id, null, -1);
    if (f) return f;
  }
  return null;
}

/** Whether an element is read-only (RD-0.6): it, or an element it is inside, has no web editor yet. */
export function lockedBy(root: DesignerElement, id: string): DesignerElement | null {
  const walk = (e: DesignerElement, lock: DesignerElement | null): DesignerElement | null | undefined => {
    const l = lock ?? (e.readOnly ? e : null);
    if (e.id === id) return l;
    for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
      const r = walk(c, l);
      if (r !== undefined) return r;
    }
    return undefined;
  };
  return walk(root, null) ?? null;
}

/** Refuses edits inside a read-only part; the part itself may still be moved or deleted whole. */
function guard(root: DesignerElement, op: Op) {
  const editOf = (id: string) => {
    const l = lockedBy(root, id);
    if (l) throw new OpError(`${l.type} can't be edited on the web yet: ${l.readOnly}. Edit it in Report Designer.`);
  };
  // RD-9.1: the server makes a crosstab's headers and cells, so there they only change how they look
  const part = (id: string) => {
    if (inCrosstab(root, id)) throw new OpError("A crosstab's headers and cells are made from its fields: change them with Edit crosstab…");
  };
  if (op.kind === 'retype' || op.kind === 'delete' || op.kind === 'move') part(op.id);
  if (op.kind === 'insert' || op.kind === 'move') part(op.parent);
  switch (op.kind) {
    case 'attribute':
    case 'style':
    case 'attributeExpression':
    case 'styleExpression':
    case 'rename':
    case 'retype':
    case 'data':
    case 'crosstab':
    case 'mappings':
      return editOf(op.id);
    case 'insert':
      if (op.element.readOnly) throw new OpError(`A ${op.element.type} can't be added on the web yet`);
      return editOf(op.parent);
    case 'delete':
    case 'move': {
      const l = lockedBy(root, op.id);
      if (l && l.id !== op.id) throw new OpError(`${l.type} can't be edited on the web yet. Edit it in Report Designer.`);
      if (op.kind === 'move') editOf(op.parent);
      return;
    }
    case 'groups':
      return editOf(op.report);
    case 'subreports':
      return editOf(op.band);
    case 'batch':
    case 'addFunction':
    case 'removeFunction':
    case 'functions':
    case 'property':
    case 'parameters':
    case 'resources':
    case 'stylesheet':
      return;
  }
}

/** Whether an element is a part of a crosstab (not the crosstab itself). */
export function inCrosstab(root: DesignerElement, id: string): boolean {
  const walk = (e: DesignerElement, inside: boolean): boolean | undefined => {
    if (e.id === id) return inside;
    for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
      const r = walk(c, inside || !!e.crosstab);
      if (r !== undefined) return r;
    }
    return undefined;
  };
  return walk(root, false) ?? false;
}

function isInside(root: DesignerElement, ancestorId: string, id: string): boolean {
  const a = locate(root, ancestorId);
  return !!a && !!locate(a.el, id);
}

/** Applies an operation; returns the new document and the operation that undoes it. */
export function apply(doc: DesignerDocument, op: Op): { doc: DesignerDocument; inverse: Op } {
  if (op.kind === 'batch') {
    let d = doc;
    const inverses: Op[] = [];
    for (const o of op.ops) {
      const r = apply(d, o);
      d = r.doc;
      inverses.unshift(r.inverse);
    }
    return { doc: d, inverse: { kind: 'batch', ops: inverses } };
  }
  guard(doc.report, op);
  const next: DesignerDocument = structuredClone(doc);
  const root = next.report;
  switch (op.kind) {
    case 'attribute': {
      const { el } = need(root, op.id);
      const ns = (el.attributes[op.ns] ??= {});
      const old = ns[op.name];
      setOrDelete(ns, op.name, op.value);
      if (!Object.keys(ns).length) delete el.attributes[op.ns];
      return { doc: next, inverse: { ...op, value: old } };
    }
    case 'style': {
      const { el } = need(root, op.id);
      const old = el.styles[op.name];
      setOrDelete(el.styles, op.name, op.value);
      return { doc: next, inverse: { ...op, value: old } };
    }
    case 'attributeExpression': {
      const { el } = need(root, op.id);
      const ns = (el.attributeExpressions[op.ns] ??= {});
      const old = ns[op.name];
      setOrDelete(ns, op.name, op.value);
      if (!Object.keys(ns).length) delete el.attributeExpressions[op.ns];
      return { doc: next, inverse: { ...op, value: old } };
    }
    case 'styleExpression': {
      const { el } = need(root, op.id);
      const old = el.styleExpressions[op.name];
      setOrDelete(el.styleExpressions, op.name, op.value);
      return { doc: next, inverse: { ...op, value: old } };
    }
    case 'rename': {
      const { el } = need(root, op.id);
      const old = el.name;
      if (op.name === undefined) delete el.name;
      else el.name = op.name;
      return { doc: next, inverse: { ...op, name: old } };
    }
    case 'data': {
      const { el } = need(root, op.id);
      const old: Op = { kind: 'data', id: op.id, dataSources: structuredClone(el.dataSources ?? []), query: el.query ?? null, queryLimit: el.queryLimit, queryTimeout: el.queryTimeout };
      el.dataSources = structuredClone(op.dataSources);
      if (op.query === null) delete el.query;
      else el.query = op.query;
      // RD-3.2: the report's row limit and query timeout
      // (a key that is present sets the value, or clears it when undefined: how an undo puts it back)
      for (const k of ['queryLimit', 'queryTimeout'] as const) {
        if (!(k in op)) continue;
        if (op[k] === undefined) delete el[k];
        else el[k] = op[k];
      }
      return { doc: next, inverse: old };
    }
    case 'parameters': {
      const old = structuredClone(next.parameters);
      next.parameters = structuredClone(op.parameters);
      return { doc: next, inverse: { kind: 'parameters', parameters: old } };
    }
    case 'resources': {
      const old = structuredClone(next.resources ?? []);
      next.resources = structuredClone(op.resources);
      return { doc: next, inverse: { kind: 'resources', resources: old } };
    }
    case 'stylesheet': {
      const old = structuredClone(next.stylesheet ?? { rules: [], reference: null });
      next.stylesheet = structuredClone(op.stylesheet);
      return { doc: next, inverse: { kind: 'stylesheet', stylesheet: old } };
    }
    case 'property': {
      const props = (next.properties ??= {});
      const old = props[op.name];
      if (op.value === undefined) delete props[op.name];
      else props[op.name] = op.value;
      return { doc: next, inverse: { ...op, value: old } };
    }
    case 'addFunction': {
      const rep = op.report ? need(root, op.report).el : root;
      const list = (rep.expressions ??= []);
      if (list.some((x) => x.name === op.expression.name)) throw new OpError(`The report already has a function named ${op.expression.name}`);
      list.push(structuredClone(op.expression));
      return { doc: next, inverse: { kind: 'removeFunction', name: op.expression.name, report: op.report } };
    }
    case 'removeFunction': {
      const list = (op.report ? need(root, op.report).el : root).expressions ?? [];
      const i = list.findIndex((x) => x.name === op.name);
      if (i < 0) throw new OpError(`No report function ${op.name}`);
      const [gone] = list.splice(i, 1);
      return { doc: next, inverse: { kind: 'addFunction', expression: gone as { class: string; name: string }, report: op.report } };
    }
    case 'functions': {
      const rep = op.report ? need(root, op.report).el : root;
      const old = structuredClone(rep.expressions ?? []);
      rep.expressions = structuredClone(op.expressions);
      return { doc: next, inverse: { kind: 'functions', expressions: old, report: op.report } };
    }
    case 'retype': {
      const { el } = need(root, op.id);
      if (!MORPHABLE.has(el.type) || !MORPHABLE.has(op.type)) throw new OpError(`A ${el.type} can't become a ${op.type}`);
      const old = el.type;
      el.type = op.type;
      return { doc: next, inverse: { kind: 'retype', id: op.id, type: old } };
    }
    case 'crosstab': {
      const { el } = need(root, op.id);
      const old: Op = { kind: 'crosstab', id: op.id, query: el.query ?? '', definition: el.crosstab! };
      el.query = op.query;
      el.crosstab = structuredClone(op.definition);
      return { doc: next, inverse: old };
    }
    case 'insert': {
      const parent = container(root, op.parent);
      if (locate(root, op.element.id)) throw new OpError(`${op.element.id} is already in the report`);
      if (op.element.crosstab) {
        const list = (parent.subreports ??= []);
        list.splice(clamp(op.index, list.length), 0, structuredClone(op.element));
        return { doc: next, inverse: { kind: 'delete', id: op.element.id } };
      }
      const kids = (parent.children ??= []);
      const at = clamp(op.index, kids.length);
      kids.splice(at, 0, structuredClone(op.element));
      return { doc: next, inverse: { kind: 'delete', id: op.element.id } };
    }
    case 'delete': {
      const loc = need(root, op.id);
      if (loc.el.crosstab) {
        const band = bandOf(root, op.id)!;
        const index = band.subreports!.findIndex((s) => s.id === op.id);
        band.subreports!.splice(index, 1);
        if (!band.subreports!.length) delete band.subreports;
        return { doc: next, inverse: { kind: 'insert', parent: band.id, index, element: loc.el } };
      }
      if (!loc.parent || !CONTAINERS.has(loc.parent.type)) throw new OpError(`${op.id} is part of the report's fixed structure`);
      loc.parent.children!.splice(loc.index, 1);
      return { doc: next, inverse: { kind: 'insert', parent: loc.parent.id, index: loc.index, element: loc.el } };
    }
    case 'subreports': {
      const { el } = need(root, op.band);
      const old = structuredClone(el.subreports ?? []);
      if (op.subreports.length) el.subreports = structuredClone(op.subreports);
      else delete el.subreports;
      return { doc: next, inverse: { kind: 'subreports', band: op.band, subreports: old } };
    }
    case 'mappings': {
      const { el } = need(root, op.id);
      if (el.type !== 'sub-report') throw new OpError(`${op.id} isn't a sub-report`);
      const old: Op = { kind: 'mappings', id: op.id, inputMappings: structuredClone(el.inputMappings ?? []), exportMappings: structuredClone(el.exportMappings ?? []) };
      el.inputMappings = structuredClone(op.inputMappings);
      el.exportMappings = structuredClone(op.exportMappings);
      return { doc: next, inverse: old };
    }
    case 'groups': {
      const { el } = need(root, op.report);
      const kids = el.children ?? [];
      // a report's children: page header, report header, the root group, report footer, page footer, watermark
      if (kids.length !== 6 || kids[2].type !== 'relational-group' || op.rootGroup.type !== 'relational-group') throw new OpError("This report's groups can't be changed on the web");
      const old = kids[2];
      kids[2] = structuredClone(op.rootGroup);
      return { doc: next, inverse: { kind: 'groups', report: op.report, rootGroup: old } };
    }
    case 'move': {
      const loc = need(root, op.id);
      if (!loc.parent || !CONTAINERS.has(loc.parent.type)) throw new OpError(`${op.id} is part of the report's fixed structure`);
      if (op.parent === op.id || isInside(root, op.id, op.parent)) throw new OpError('An element can\'t move into itself');
      const target = container(root, op.parent);
      const from = { parent: loc.parent.id, index: loc.index };
      loc.parent.children!.splice(loc.index, 1);
      const kids = (target.children ??= []);
      kids.splice(clamp(op.index, kids.length), 0, loc.el);
      return { doc: next, inverse: { kind: 'move', id: op.id, parent: from.parent, index: from.index } };
    }
  }
}

function need(root: DesignerElement, id: string): Located {
  const l = locate(root, id);
  if (!l) throw new OpError(`No element ${id}`);
  return l;
}

/** The band a sub-report or crosstab is below. */
export function bandOf(root: DesignerElement, id: string): DesignerElement | null {
  if (root.subreports?.some((s) => s.id === id)) return root;
  for (const c of [...(root.children ?? []), ...(root.subreports ?? [])]) {
    const b = bandOf(c, id);
    if (b) return b;
  }
  return null;
}

function container(root: DesignerElement, id: string): DesignerElement {
  const { el } = need(root, id);
  if (!CONTAINERS.has(el.type)) throw new OpError(`${el.type} can't hold elements`);
  return el;
}

function setOrDelete(o: Record<string, unknown>, k: string, v: unknown) {
  if (v === undefined) delete o[k];
  else o[k] = v;
}

const clamp = (i: number, n: number) => Math.max(0, Math.min(i, n));

/** Undo and redo over operations; `dirty` is whether the document differs from the last save. */
/** A step of the history: an edit to run, or the whole report as it was, for a Quick change (CWBA-383). */
type Step = Op | { was: DesignerDocument };

export class History {
  private past: Step[] = [];
  private future: Step[] = [];
  private savedAt = 0;
  private depth = 0;
  /** The last edit's merge key and time: repeated edits with the same key (nudges) become one undo step. */
  private merge: { key: string; at: number } | null = null;

  constructor(public doc: DesignerDocument) {}

  get canUndo() {
    return this.past.length > 0;
  }
  get canRedo() {
    return this.future.length > 0;
  }
  get dirty() {
    return this.depth !== this.savedAt;
  }

  /**
   * Applies an edit; throws OpError (and changes nothing) when it can't be applied. With `mergeKey`, an edit that
   * repeats the previous one's key within `MERGE_MS` joins its undo step (holding an arrow key nudges many times;
   * one undo puts it all back), unless the document was saved in between.
   */
  do(op: Op, mergeKey?: string, now = Date.now()): DesignerDocument {
    const r = apply(this.doc, op);
    this.doc = r.doc;
    const m = this.merge;
    this.merge = mergeKey ? { key: mergeKey, at: now } : null;
    if (mergeKey && m && m.key === mergeKey && now - m.at <= History.MERGE_MS && this.past.length && this.savedAt !== this.depth) {
      // undoing runs the newest inverse first, then the earlier ones
      this.past.push({ kind: 'batch', ops: [r.inverse, this.past.pop() as Op] });
      this.future = [];
      return this.doc;
    }
    this.past.push(r.inverse);
    this.future = [];
    // undone past the saved state and then edited: the saved state can't be reached again
    if (this.depth < this.savedAt) this.savedAt = -1;
    this.depth++;
    return this.doc;
  }

  static readonly MERGE_MS = 1000;

  undo(): DesignerDocument {
    this.merge = null;
    const inv = this.past.pop();
    if (!inv) return this.doc;
    // a step that can't be undone any more (its part of a crosstab was made anew by a save) is dropped with an OpError
    this.future.push(this.run(inv));
    this.depth--;
    return this.doc;
  }

  redo(): DesignerDocument {
    this.merge = null;
    const op = this.future.pop();
    if (!op) return this.doc;
    this.past.push(this.run(op));
    this.depth++;
    return this.doc;
  }

  /** Runs a step and returns the one that takes it back. */
  private run(step: Step): Step {
    if ('was' in step) {
      const back = { was: this.doc };
      // the file as it is now: a save may have come after that state
      this.doc = { ...step.was, fileVersion: this.doc.fileVersion, lastModified: this.doc.lastModified };
      return back;
    }
    const r = apply(this.doc, step);
    this.doc = r.doc;
    return r.inverse;
  }

  /**
   * A change made in Quick (CWBA-383): one step, whatever it changed in the report. For the first one, `before` is the
   * present state with the ids that stay from now on, and `ids` gives them to the older steps; without `ids` those
   * steps name nothing any more and are dropped.
   */
  quick(next: DesignerDocument, before?: { doc: DesignerDocument; ids: { op: (op: Op) => Op } | null }): DesignerDocument {
    const file = { path: this.doc.path, fileVersion: this.doc.fileVersion, lastModified: this.doc.lastModified };
    if (before) {
      this.past = before.ids ? this.past.map((s) => ('was' in s ? s : before.ids!.op(s))) : [];
      this.doc = { ...before.doc, ...file };
    }
    this.past.push({ was: this.doc });
    this.future = [];
    this.merge = null;
    if (this.depth < this.savedAt) this.savedAt = -1;
    this.depth++;
    this.doc = { ...next, ...file };
    return this.doc;
  }

  /** The same report with the ids that stay (CWBA-384), before a change of its data: not a step of its own. */
  keep(before: DesignerDocument, ids: { op: (op: Op) => Op }) {
    const renamed = (s: Step): Step => ('was' in s ? s : ids.op(s));
    this.past = this.past.map(renamed);
    this.future = this.future.map(renamed);
    this.merge = null;
    this.doc = { ...before, path: this.doc.path, fileVersion: this.doc.fileVersion, lastModified: this.doc.lastModified };
  }

  /** The saved file's ids, in the document and in every step of the history. */
  renumber(ids: { element: (e: DesignerElement) => DesignerElement; op: (op: Op) => Op }) {
    this.doc = { ...this.doc, report: ids.element(this.doc.report) };
    const renamed = (s: Step): Step => ('was' in s ? s : ids.op(s));
    this.past = this.past.map(renamed);
    this.future = this.future.map(renamed);
  }

  /** What the server says about the saved report (CWBA-384). */
  mode(quick: DesignerDocument['quick'], layoutBase?: string) {
    this.doc = { ...this.doc, quick, layoutBase };
  }

  /** After a save: this state is the saved one; the file's new version goes into the document. */
  saved(fileVersion: string | null, lastModified: number) {
    this.doc = { ...this.doc, fileVersion, lastModified };
    this.savedAt = this.depth;
    this.merge = null;
  }
}
