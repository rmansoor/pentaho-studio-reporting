import type { DesignerDocument, DesignerElement } from './designerApi';
import { CORE } from './canvasStyle';
import { WIZARD, XT } from './crosstab';
import { newId, type Op } from './ops';

/**
 * An element's id is its place in the saved file (r.0.2; a new element has a new: id until it is saved), and so are
 * the ids of a report's functions (f0) and data sources (d0). A save changes those places: after one, the browser's
 * document and its undo history take the ids of the saved file, so that the next save names the right elements.
 */
/** Whether two nodes are the same part of a crosstab: the header, label or cell for the same fields. */
function samePart(a: DesignerElement, b: DesignerElement): boolean {
  const what = (e: DesignerElement) => JSON.stringify([e.type, e.fields ?? [], e.attributes[CORE]?.field, e.attributes[WIZARD]?.['label-for'], e.attributes[XT]?.['row-field'], e.attributes[XT]?.['column-field']]);
  return what(a) === what(b);
}

/** A crosstab's node as the file has it, except where it was changed while the save ran. */
function merged(now: DesignerElement, sent: DesignerElement, saved: DesignerElement): DesignerElement {
  const own = (e: DesignerElement) => JSON.stringify({ ...e, children: undefined, crosstab: undefined, query: undefined, name: undefined });
  const n = now.children ?? [];
  const s = sent.children ?? [];
  const f = saved.children ?? [];
  const pairs = n.length === s.length && s.length === f.length && s.every((e, i) => samePart(e, f[i]));
  const changed = now.name !== sent.name || own(now) !== own(sent);
  return {
    ...(changed && !now.crosstab ? { ...now, id: saved.id } : saved),
    ...(saved.children ? { children: pairs ? n.map((e, i) => merged(e, s[i], f[i])) : saved.children } : {}),
  };
}

export class SavedIds {
  private ids = new Map<string, string>();
  /** Functions and data sources, whose ids are only unique in their report: "<report's old id> <old id>". */
  private lists = new Map<string, string>();
  /** Elements that the saved file no longer has; an undo adds them as new ones. */
  private gone = new Map<string, string>();

  private crosstabs = new Map<string, { sent: DesignerElement; saved: DesignerElement }>();

  /** The ids of the document that was sent, as the saved file now gives them; null when the two don't have the same shape. */
  static between(sent: DesignerDocument, saved: DesignerDocument): SavedIds | null {
    const m = new SavedIds();
    return m.pair(sent.report, saved.report) ? m : null;
  }

  private pair(a: DesignerElement, b: DesignerElement): boolean {
    if (a.type !== b.type) return false;
    this.ids.set(a.id, b.id);
    if (a.crosstab) {
      // RD-9.1: the server made its headers and cells again from the definition that was sent
      this.crosstabs.set(a.id, { sent: a, saved: b });
      this.parts(a, b);
      return true;
    }
    for (const k of ['expressions', 'dataSources'] as const) {
      const x: { id?: string }[] = a[k] ?? [];
      const y: { id?: string }[] = b[k] ?? [];
      if (x.length !== y.length) return false;
      x.forEach((e, i) => { if (e.id && y[i].id) this.lists.set(`${a.id} ${e.id}`, y[i].id!); });
    }
    return (['children', 'subreports'] as const).every((k) => {
      const x = a[k] ?? [];
      const y = b[k] ?? [];
      return x.length === y.length && x.every((e, i) => this.pair(e, y[i]));
    });
  }

  /** The ids of a crosstab's headers and cells that are the same ones in the saved file. */
  private parts(a: DesignerElement, b: DesignerElement) {
    const x = a.children ?? [];
    const y = b.children ?? [];
    if (x.length !== y.length) return;
    x.forEach((e, i) => {
      if (!samePart(e, y[i])) return;
      this.ids.set(e.id, y[i].id);
      this.parts(e, y[i]);
    });
  }

  id = (old: string): string => {
    const now = this.ids.get(old) ?? this.gone.get(old);
    if (now) return now;
    if (old.startsWith('new:')) return old; // added since the document was sent
    const fresh = newId();
    this.gone.set(old, fresh);
    return fresh;
  };

  private list<T extends { id?: string }>(report: string, items: T[]): T[] {
    return items.map((x) => {
      if (!x.id || x.id.startsWith('new:') && !this.lists.has(`${report} ${x.id}`)) return x;
      return { ...x, id: this.lists.get(`${report} ${x.id}`) ?? newId() };
    });
  }

  element = (e: DesignerElement): DesignerElement => {
    const x = this.crosstabs.get(e.id);
    if (x && e.crosstab) {
      // as it is in the file; a change made during the save stays on top of it
      const same = JSON.stringify(e.crosstab) === JSON.stringify(x.sent.crosstab);
      return { ...merged(e, x.sent, x.saved), ...(e.name === x.sent.name ? {} : { name: e.name }), query: e.query, ...(same ? {} : { crosstab: e.crosstab }) };
    }
    return this.renamed(e);
  };

  private renamed = (e: DesignerElement): DesignerElement => ({
    ...e, id: this.id(e.id),
    ...(e.children ? { children: e.children.map(this.element) } : {}),
    ...(e.subreports ? { subreports: e.subreports.map(this.element) } : {}),
    ...(e.expressions ? { expressions: this.list(e.id, e.expressions) } : {}),
    ...(e.dataSources ? { dataSources: this.list(e.id, e.dataSources) } : {}),
  });

  op = (op: Op): Op => {
    switch (op.kind) {
      case 'batch':
        return { ...op, ops: op.ops.map(this.op) };
      case 'insert':
        return { ...op, parent: this.id(op.parent), element: this.element(op.element) };
      case 'move':
        return { ...op, id: this.id(op.id), parent: this.id(op.parent) };
      case 'groups':
        return { ...op, report: this.id(op.report), rootGroup: this.element(op.rootGroup) };
      case 'data':
        return { ...op, id: this.id(op.id), dataSources: this.list(op.id, op.dataSources) };
      case 'functions':
        return { ...op, ...(op.report ? { report: this.id(op.report) } : {}), expressions: this.list(op.report ?? 'r', op.expressions) };
      case 'addFunction':
        return { ...op, ...(op.report ? { report: this.id(op.report) } : {}), expression: this.list(op.report ?? 'r', [op.expression as { id?: string }])[0] as typeof op.expression };
      case 'removeFunction':
        return op.report ? { ...op, report: this.id(op.report) } : op;
      case 'parameters':
      case 'property':
        return op;
      default:
        return { ...op, id: this.id(op.id) };
    }
  };
}
