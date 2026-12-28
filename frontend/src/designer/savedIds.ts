/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DataSource, DesignerDocument, DesignerElement } from './designerApi';
import { CORE } from './canvasStyle';
import { WIZARD, XT } from './crosstab';
import { newId, type Op } from './ops';
import type { StyleRule } from './styles';

/**
 * Each item of a list with the one it became in the saved file, which may list them in another order (CWBA-425): the
 * same by `exact`, else the only one left by `loose`; null when that leaves any without one.
 */
function matched<T>(sent: T[], saved: T[], exact: (t: T) => unknown, loose: (t: T) => unknown): [T, T][] | null {
  if (sent.length !== saved.length) return null;
  const left = [...saved];
  const pairs: [T, T][] = [];
  const rest = sent.filter((x) => {
    const i = left.findIndex((y) => JSON.stringify(exact(y)) === JSON.stringify(exact(x)));
    if (i >= 0) pairs.push([x, left.splice(i, 1)[0]]);
    return i < 0;
  });
  for (const x of rest) {
    const same = (y: T) => JSON.stringify(loose(y)) === JSON.stringify(loose(x));
    if (rest.filter(same).length !== 1 || left.filter(same).length !== 1) return null;
    pairs.push([x, left.find(same)!]);
  }
  return pairs;
}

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
  /** Properties a function has in the saved file and didn't have when it was sent (the engine's defaults, such as active), by the same key. */
  private added = new Map<string, Record<string, unknown>>();
  /** The MQL the server wrote for the query builder's queries, by the same key: what "Edit as MQL" starts from. */
  private mql = new Map<string, Record<string, string>>();
  /** Elements that the saved file no longer has; an undo adds them as new ones. */
  private gone = new Map<string, string>();

  private crosstabs = new Map<string, { sent: DesignerElement; saved: DesignerElement }>();
  /** RD-10.1: style rules ("<style file, or empty for the report's own> <old id>"), whose ids are their places as stored. */
  private rules = new Map<string, string>();

  /** The ids of the document that was sent, as the saved file now gives them; null when the two don't have the same shape. */
  static between(sent: DesignerDocument, saved: DesignerDocument): SavedIds | null {
    const m = new SavedIds();
    if (!m.pair(sent.report, saved.report)) return null;
    m.ruleIds('', sent.stylesheet?.rules, saved.stylesheet?.rules);
    for (const f of sent.resources ?? []) m.ruleIds(f.path, f.rules, saved.resources?.find((x) => x.path === f.path)?.rules);
    return m;
  }

  /** A sheet's rules are saved in the order they were sent, each at its place. */
  private ruleIds(sheet: string, sent: StyleRule[] | undefined, saved: StyleRule[] | undefined) {
    if (!sent || !saved || sent.length !== saved.length) return;
    sent.forEach((r, i) => {
      if (r.id && saved[i].id) this.rules.set(`${sheet} ${r.id}`, saved[i].id!);
    });
  }

  /** Rules of an older state: a rule the save kept takes its new place; one it no longer has is made anew. */
  private ruleList(sheet: string, rules: StyleRule[]): StyleRule[] {
    return rules.map((r) => {
      if (!r.id) return r;
      const now = this.rules.get(`${sheet} ${r.id}`);
      if (now) return { ...r, id: now };
      const { id: _gone, ...rest } = r;
      return rest;
    });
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
    const fns = matched(a.expressions ?? [], b.expressions ?? [], (f) => [f.class, f.name ?? '', f.properties ?? {}], (f) => [f.class, f.name ?? '']);
    const sources = matched(a.dataSources ?? [], b.dataSources ?? [], (s) => [s.class, [...(s.queries ?? [])].sort()], (s) => [s.class]);
    if (!fns || !sources) return false;
    for (const [x, y] of [...fns, ...sources] as [{ id?: string }, { id?: string }][]) {
      if (x.id && y.id) this.lists.set(`${a.id} ${x.id}`, y.id);
    }
    for (const [x, y] of fns) {
      const more = Object.entries(y.properties ?? {}).filter(([k]) => !(k in (x.properties ?? {})));
      if (x.id && more.length) this.added.set(`${a.id} ${x.id}`, Object.fromEntries(more));
    }
    for (const [x, y] of sources) if (x.id && y.mql) this.mql.set(`${a.id} ${x.id}`, y.mql.texts);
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

  private functions<T extends { id?: string; properties?: Record<string, unknown> }>(report: string, items: T[]): T[] {
    return this.list(report, items).map((f, i) => {
      const more = this.added.get(`${report} ${items[i].id}`);
      return more ? { ...f, properties: { ...more, ...f.properties } } : f;
    });
  }

  private sources(report: string, items: DataSource[]): DataSource[] {
    return this.list(report, items).map((s, i) => {
      const texts = this.mql.get(`${report} ${items[i].id}`);
      if (!s.mql || !texts) return s;
      const now = Object.fromEntries(Object.entries(s.mql.texts).map(([q, t]) => [q, s.mql!.builder[q] ? texts[q] ?? t : t]));
      return { ...s, mql: { ...s.mql, texts: now } };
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
    ...(e.expressions ? { expressions: this.functions(e.id, e.expressions) } : {}),
    ...(e.dataSources ? { dataSources: this.sources(e.id, e.dataSources) } : {}),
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
      case 'subreports':
        return { ...op, band: this.id(op.band), subreports: op.subreports.map(this.element) };
      case 'data':
        return { ...op, id: this.id(op.id), dataSources: this.sources(op.id, op.dataSources) };
      case 'functions':
        return { ...op, ...(op.report ? { report: this.id(op.report) } : {}), expressions: this.functions(op.report ?? 'r', op.expressions) };
      case 'addFunction':
        return { ...op, ...(op.report ? { report: this.id(op.report) } : {}), expression: this.functions(op.report ?? 'r', [op.expression as { id?: string }])[0] as typeof op.expression };
      case 'removeFunction':
        return op.report ? { ...op, report: this.id(op.report) } : op;
      case 'parameters':
      case 'property':
        return op;
      case 'resources':
        return { ...op, resources: op.resources.map((f) => (f.rules ? { ...f, rules: this.ruleList(f.path, f.rules) } : f)) };
      case 'stylesheet':
        return { ...op, stylesheet: { ...op.stylesheet, rules: this.ruleList('', op.stylesheet.rules) } };
      default:
        return { ...op, id: this.id(op.id) };
    }
  };
}
