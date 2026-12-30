/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { crosstabLabel } from './crosstab';
import { find, isSubReport, subReportLabel } from './subreports';
import { useQueries, useQuery } from '@tanstack/react-query';
import { metaApi } from '@studio/common/lib/api';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent as ReactDragEvent, type MutableRefObject, type PointerEvent as ReactPointerEvent } from 'react';
import { ErrorBox, cx } from '@studio/common/components/ui';
import { bands, fieldsApi, layoutApi, points, type DesignLayout, type DesignerDocument, type DesignerElement, type ReportField } from './designerApi';
import { SHAPES, cssFor, designText, fieldLabels, fieldOf, inherit, modelLabels, mqlModels, pageWidth, withRules, type StyleMap } from './canvasStyle';
import { CHART } from './charts';
import { lockedBy, type Op, type Edited } from './ops';
import { HANDLES, batch, movable, placeOps, placements, rect, resized, rubberBand, type Box as Geom, type Handle, type Placed, type Target } from './arrange';
import type { CanvasSettings } from './canvasSettings';
import { RULER, Ruler } from './Ruler';
import { DESIGNER_NS, X_GUIDES, Y_GUIDES, formatGuides, guidesOf, movingEdges, overlaps, snapEdges, snapLines, union, type Guide } from './snap';
import { PALETTE_MIME, previewSrc } from './paletteModel';
import { FIELD_MIME } from './fieldsModel';
import { isHiddenInDesigner } from './structure';
import { designerTexts as tx } from '../i18n/designer';

/**
 * What the editor's Arrange menu asks of the canvas (RD-1.6): new boxes for the selection, made from where the canvas
 * draws it, applied as one undo step like a drag.
 */
export interface CanvasApi {
  arrange: (make: (placed: Map<string, Placed>, ids: string[], primary: string) => Map<string, Geom>, sized: boolean) => void;
}

/** A palette entry (RD-1.3) or a field (RD-1.9) dropped on a band, at a point in that band (points). */
export type Dropped = { palette: string } | { field: ReportField };
export type DropHandler = (what: Dropped, band: DesignerElement, at: { x: number; y: number }) => void;

/**
 * The band canvas (RD-1.2, CWBA-231): the report's bands top to bottom, each with its title, height and a resize
 * handle, and its elements where Report Designer's design view draws them. Geometry comes from the server's design
 * layout (RD-1.1): the stored report's while nothing has changed, the edited document's after an edit. Elements are
 * HTML boxes styled from the document, showing field names and label text, never data.
 *
 * RD-1.4 (CWBA-233): click, shift-click and rubber-band selection; drag to move (onto another band reparents);
 * resize handles; arrow keys nudge by 1 pt, shift+arrow by the grid step. Each gesture is one undo step. Until the
 * edited document's layout arrives, the canvas draws the boxes where the gesture put them.
 *
 * RD-1.5 (CWBA-234): rulers, a grid, snapping to the grid, to other elements and to guide lines (dragged from the
 * rulers and saved in the report, as Report Designer saves them), alignment hints and overlapping elements, each
 * switched in the view settings.
 */

/** Points to CSS pixels at 100% (72 pt per inch, 96 px per inch). */
const PX_PER_PT = 96 / 72;
const TITLE_W = 132;
/** Empty bands still get room for their title and resize handle (Report Designer keeps them visible too). */
const MIN_BAND_PX = 22;

const NONE: Set<string> = new Set();

export function BandCanvas({ doc, edited, zoom, selection, onSelect, edit, onDrop, settings, api, onMenu, onOpen, onOverlaps, onRuled }: {
  doc: DesignerDocument;
  /** Whether the document differs from the stored file (the layout then comes from the document). */
  edited: boolean;
  zoom: number;
  /** Selected element ids; the last is the one the details panel shows. */
  selection: string[];
  onSelect: (ids: string[]) => void;
  /** Applies an edit (repeats of `mergeKey` join one undo step); false when it was refused (the editor says why). */
  edit: (op: Op, mergeKey?: string) => Edited;
  /** RD-1.3: a palette entry dropped on a band. */
  onDrop?: DropHandler;
  /** RD-1.5: the view settings. */
  settings: CanvasSettings;
  /** RD-5.3: an element right-clicked, at the pointer (the app shows its menu). */
  onMenu?: (el: DesignerElement, at: { x: number; y: number }) => void;
  /** RD-6.1: a sub-report double-clicked: open it in its own tab. */
  onOpen?: (id: string) => void;
  /** RD-12.3: the elements drawn over another in their band, whenever the layout changes (the inspections panel). */
  onOverlaps?: (ids: Set<string>) => void;
  /** RD-1.6: filled with what the Arrange menu calls. */
  api?: MutableRefObject<CanvasApi | null>;
  /** RD-10.1: told the styles the stylesheet's rules give elements, as each layout comes. */
  onRuled?: (ruled: DesignLayout['ruled']) => void;
}) {
  const layout = useLayout(doc, edited);
  const scale = zoom * PX_PER_PT;
  const width = pageWidth(doc.report) * scale;
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const ruled = layout.data?.ruled;
  useEffect(() => onRuled?.(ruled), [ruled, onRuled]);
  const inheritedOf = useMemo(() => inheritance(doc.report, ruled), [doc.report, ruled]);
  // CWBA-454: fields show their names from the field list the Data tab reads; the canvas never runs the query itself
  const active = doc.report.query ?? null;
  const fieldList = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus),
    enabled: false, staleTime: Infinity, retry: false });
  // CWBA-785 R2: a Metadata query's fields are named from its model (no query runs); the field list's names win
  const focused = doc.focus ? find(doc.report, doc.focus) : null;
  const models = useMemo(() => mqlModels([...(doc.report.dataSources ?? []), ...(focused?.dataSources ?? [])]), [doc.report.dataSources, focused?.dataSources]);
  const modelQs = useQueries({ queries: models.map((m) => ({ queryKey: ['metaModel', m.domain, m.model], queryFn: () => metaApi.model(m.domain, m.model), staleTime: 600_000, retry: false })) });
  const modelData = modelQs.map((q) => q.data);
  const modelKey = modelQs.map((q) => q.dataUpdatedAt).join();
  const fieldNames = useMemo(() => new Map([...modelLabels(modelData), ...fieldLabels(fieldList.data?.fields)]),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [fieldList.data, modelKey]);
  // a failed re-layout (an edit the server refuses, a lost connection) keeps the last good one on screen
  const lastGood = useRef<(DesignLayout & { v: number }) | undefined>(undefined);
  if (layout.data) lastGood.current = layout.data;
  const l = layout.data ?? lastGood.current;

  // boxes a gesture produced, shown until the layout of the document it produced arrives
  const shown = useRef<{ base: DesignerDocument; doc?: DesignerDocument; boxes: Map<string, Geom> } | null>(null);
  if (shown.current && !shown.current.doc && doc !== shown.current.base) shown.current.doc = doc;
  const own = shown.current?.doc === doc && l?.v !== versionOf(doc) ? shown.current.boxes : undefined;
  const placed = useMemo(() => placements(doc.report, l, own, pageWidth(doc.report)), [doc.report, l, own]);

  /** This report's canvas: the ones of other open reports are on the page too, hidden, with the same element ids. */
  const canvasRef = useRef<HTMLDivElement>(null);
  const [gesture, setGesture] = useState<Gesture | null>(null);
  const xGuides = useMemo(() => guidesOf(doc.report, X_GUIDES), [doc.report]);
  const live = useRef({ doc, placed, selection, scale, edit, onSelect, own, settings, xGuides, layout: l });
  live.current = { doc, placed, selection, scale, edit, onSelect, own, settings, xGuides, layout: l };

  /** Applies a move or resize: the operations, as one undo step, and the boxes to show until the new layout. */
  const commit = useCallback((boxes: Map<string, Geom>, targetOf: (p: Placed) => Target | null, sized: boolean, mergeKey?: string) => {
    const { doc, placed, edit, own } = live.current;
    const ops: Op[] = [];
    const next = new Map(own ?? []);
    for (const [id, box] of boxes) {
      const p = placed.get(id)!;
      ops.push(...placeOps(p, box, targetOf(p), sized));
      next.set(id, box);
      // what is inside a band moves with it
      const dx = box.x - p.box.x;
      const dy = box.y - p.box.y;
      for (const [cid, c] of placed) {
        if (cid !== id && within(p.el, cid)) next.set(cid, { ...c.box, x: c.box.x + dx, y: c.box.y + dy });
      }
    }
    const op = batch(ops);
    if (!op) return;
    shown.current = { base: doc, boxes: next };
    if (edit(op, mergeKey) === false) shown.current = null;
  }, []);

  if (api) {
    api.current = {
      arrange: (make, sized) => {
        const { doc, placed, selection } = live.current;
        const boxes = make(placed, movable(doc.report, placed, selection), selection[selection.length - 1]);
        if (boxes.size) commit(boxes, () => null, sized);
      },
    };
  }

  // arrow keys nudge the selection: 1 pt, or the grid step with shift
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const d = ({ ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] } as Record<string, number[]>)[e.key];
      const t = e.target as HTMLElement | null;
      if (!d || e.ctrlKey || e.metaKey || e.altKey) return;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable)) return;
      if (document.querySelector('[role=dialog]')) return;
      const { doc, placed, selection, settings } = live.current;
      const ids = movable(doc.report, placed, selection);
      if (!ids.length) return;
      e.preventDefault();
      const step = e.shiftKey ? settings.gridSize : 1;
      // holding an arrow key, or pressing it again and again, is one undo step for the same selection
      commit(new Map(ids.map((id) => {
        const b = placed.get(id)!.box;
        return [id, { ...b, x: Math.max(0, b.x + d[0] * step), y: Math.max(0, b.y + d[1] * step) }];
      })), () => null, false, `nudge:${[...ids].sort().join(',')}`);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [commit]);

  // a gesture follows the pointer anywhere on the page until it is released (Escape cancels it)
  useEffect(() => {
    if (!gesture) return;
    const move = (e: PointerEvent) => setGesture((g) => g && follow(g, e));
    const up = (e: PointerEvent) => {
      setGesture(null);
      finish(follow(gesture, e), e);
    };
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') setGesture(null); };
    window.addEventListener('pointermove', move);
    window.addEventListener('pointerup', up);
    window.addEventListener('keydown', key);
    return () => {
      window.removeEventListener('pointermove', move);
      window.removeEventListener('pointerup', up);
      window.removeEventListener('keydown', key);
    };
    // the listeners belong to one gesture; follow() keeps its own state
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [gesture?.started]);

  const finish = (g: Gesture, e: PointerEvent) => {
    const { doc, placed, selection, scale, onSelect } = live.current;
    const { dx, dy } = snapped(g);
    if (g.kind === 'rubber') {
      if (!g.active) return onSelect([g.root]);
      const r = rubberRect(g, scale);
      const hit = rubberBand(placed, g.root, r);
      return onSelect(g.add ? [...new Set([...selection, ...hit])] : hit);
    }
    if (!g.active) {
      // a click on one of several selected elements selects just that one
      if (g.kind === 'move' && g.clickSelects) onSelect([g.clickSelects]);
      return;
    }
    if (g.kind === 'resize') {
      return commit(new Map(g.ids.map((id) => [id, resized(placed.get(id)!.box, g.handle, dx, dy)])), () => null, true);
    }
    // the band under the pointer takes the elements (not one of them, nor a band inside one of them)
    const moving = g.ids.map((id) => placed.get(id)!.el);
    const hit = document.elementsFromPoint(e.clientX, e.clientY)
      .map((n) => (n as HTMLElement).dataset?.dropBand)
      .find((id) => id && !g.ids.includes(id) && !moving.some((m) => within(m, id)));
    const target = hit ? targetFor(doc.report, placed, hit) : null;
    const rootRect = (root: string) => canvasRef.current?.querySelector(`[data-root="${CSS.escape(root)}"]`)?.getBoundingClientRect();
    const to = target ? rootRect(target.root) : undefined;
    // sub-reports stay in their band (moving one to another band isn't supported yet)
    const into = (p: Placed) => (target && target.band.id !== p.parent.id && !isSubReport(p.el) ? target : null);
    const boxes = new Map(g.ids.map((id) => {
      const p = placed.get(id)!;
      const t = into(p);
      const from = rootRect(p.root);
      // in the target's root band: shifted by how far apart the two root bands are on screen
      const sx = t && to && from && target!.root !== p.root ? (from.left - to.left) / scale : 0;
      const sy = t && to && from && target!.root !== p.root ? (from.top - to.top) / scale : 0;
      return [id, { ...p.box, x: Math.max(0, p.box.x + dx + sx), y: Math.max(0, p.box.y + dy + sy) }];
    }));
    commit(boxes, into, false);
  };

  /**
   * How far a move or resize goes (points): the pointer's travel, rounded to points, then snapped to the grid, other
   * elements' edges and guides of the band the elements are in, as switched on; with the lines it snapped to.
   */
  function snapped(g: Gesture): { dx: number; dy: number; hints: { x?: number; y?: number; root?: string } } {
    const { doc, placed, scale, settings, xGuides, layout } = live.current;
    let dx = Math.round((g.x - g.x0) / scale);
    let dy = Math.round((g.y - g.y0) / scale);
    const items = g.ids.map((id) => placed.get(id)).filter((p): p is Placed => !!p);
    if (g.kind === 'rubber' || !items.length) return { dx, dy, hints: {} };
    const root = items[0].root;
    const handle = g.kind === 'resize' ? g.handle : null;
    const base = union(items.map((p) => p.box));
    const moved = handle ? resized(base, handle, dx, dy) : { ...base, x: base.x + dx, y: base.y + dy };
    const exclude = new Set(g.ids);
    for (const p of items) for (const [cid] of placed) if (within(p.el, cid)) exclude.add(cid);
    const band = bands(doc.report).find((b) => b.el.id === root)?.el;
    const lines = snapLines(placed, root, exclude, settings, { x: xGuides, y: band ? guidesOf(band, Y_GUIDES) : [] },
      { width: pageWidth(doc.report), height: layout?.bands[root]?.height ?? 0 });
    const grid = settings.snapToGrid ? settings.gridSize : null;
    const edges = movingEdges(moved, handle);
    const sx = snapEdges(edges.x, lines.x, grid, settings.snapThreshold);
    const sy = snapEdges(edges.y, lines.y, grid, settings.snapThreshold);
    if (sx) dx += sx.delta;
    if (sy) dy += sy.delta;
    return { dx: round2(dx), dy: round2(dy), hints: { x: sx?.line, y: sy?.line, root } };
  }

  /** Where the gesture currently draws each element it changes (CSS pixels, in its root band). */
  const snap = gesture?.active && gesture.kind !== 'rubber' ? snapped(gesture) : null;
  const preview = useMemo(() => {
    const out = new Map<string, Geom>();
    if (!gesture || !gesture.active || gesture.kind === 'rubber' || !snap) return out;
    const { dx, dy } = snap;
    for (const id of gesture.ids) {
      const p = placed.get(id);
      if (!p) continue;
      const b = gesture.kind === 'move' ? { ...p.box, x: p.box.x + dx, y: p.box.y + dy } : resized(p.box, gesture.handle, dx, dy);
      out.set(id, b);
      for (const [cid, c] of placed) {
        if (cid !== id && within(p.el, cid)) out.set(cid, { ...c.box, x: c.box.x + b.x - p.box.x, y: c.box.y + b.y - p.box.y });
      }
    }
    return out;
    // snap is derived from the gesture and the placements
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [gesture, placed, scale, snap?.dx, snap?.dy]);

  const allOverlaps = useMemo(() => overlaps(placed), [placed]);
  const overlapping = settings.showOverlaps ? allOverlaps : NONE;
  useEffect(() => onOverlaps?.(allOverlaps), [allOverlaps, onOverlaps]);
  const setGuides = (el: DesignerElement, name: string, gs: Guide[]) =>
    edit({ kind: 'attribute', id: el.id, ns: DESIGNER_NS, name, value: formatGuides([...gs].sort((a, b) => a.position - b.position)) });
  const ctx: Ctx = {
    placed, preview, scale, selection, inheritedOf, ruled, onDrop, settings, overlapping, xGuides, fieldNames,
    hints: settings.alignmentHints && snap ? snap.hints : {},
    setYGuides: (band, gs) => setGuides(band, Y_GUIDES, gs),
    handlesFor: new Set(movable(doc.report, placed, selection)),
    moving: gesture?.active && gesture.kind === 'move',
    select: onSelect,
    menu: onMenu,
    open: onOpen,
    startMove: (id, e) => {
      if (e.button !== 0) return;
      let sel = selection;
      let clickSelects: string | undefined;
      if (e.shiftKey) {
        sel = selection.includes(id) ? selection.filter((x) => x !== id) : [...selection, id];
        onSelect(sel);
        if (!sel.includes(id)) return;
      } else if (!selection.includes(id)) {
        sel = [id];
        onSelect(sel);
      } else if (selection.length > 1) {
        clickSelects = id;
      }
      setGesture({ kind: 'move', ids: movable(doc.report, placed, sel), x0: e.clientX, y0: e.clientY, x: e.clientX, y: e.clientY, active: false, started: Date.now(), clickSelects });
    },
    startResize: (handle, e) => {
      if (e.button !== 0) return;
      setGesture({ kind: 'resize', handle, ids: [...movable(doc.report, placed, selection)], x0: e.clientX, y0: e.clientY, x: e.clientX, y: e.clientY, active: false, started: Date.now() });
    },
    startRubber: (root, e) => {
      if (e.button !== 0) return;
      const r = e.currentTarget.getBoundingClientRect();
      setGesture({ kind: 'rubber', root, left: r.left, top: r.top, add: e.shiftKey, ids: [], x0: e.clientX, y0: e.clientY, x: e.clientX, y: e.clientY, active: false, started: Date.now() });
    },
  };

  if (layout.error && !l) return <ErrorBox error={layout.error} />;
  return (
    // the canvas is a drawing: dragging on it moves or selects elements, never page text
    <div ref={canvasRef} className="inline-block min-w-full select-none pb-10" style={{ paddingLeft: TITLE_W }}>
      {layout.error && <div role="alert" className="mb-2 text-xs text-danger">{tx('canvas.layoutError', { message: (layout.error as Error).message })}</div>}
      {settings.rulers && (
        <Ruler orientation="h" label={tx('ruler.horizontal')} lengthPt={pageWidth(doc.report)} scale={scale} unit={settings.unit}
          guides={xGuides} onChange={(gs) => setGuides(doc.report, X_GUIDES, gs)} />
      )}
      <div className={cx('relative bg-surface shadow-sm transition-opacity', layout.isFetching && 'opacity-80')} style={{ width }}>
        {bands(doc.report).map(({ el, label, group }) => (
          <Band key={el.id} el={el} label={label} group={group} layout={l} width={width} ctx={ctx}
            rubber={gesture?.kind === 'rubber' && gesture.root === el.id && gesture.active ? rubberRect(gesture, scale) : null}
            collapsed={collapsed.has(el.id)}
            onToggle={() => setCollapsed((c) => { const n = new Set(c); if (n.has(el.id)) n.delete(el.id); else n.add(el.id); return n; })}
            edit={edit} />
        ))}
      </div>
    </div>
  );
}

type Gesture = { x0: number; y0: number; x: number; y: number; active: boolean; started: number; ids: string[] } & (
  | { kind: 'move'; clickSelects?: string }
  | { kind: 'resize'; handle: Handle }
  | { kind: 'rubber'; root: string; left: number; top: number; add: boolean }
);

/** A gesture after the pointer moved: it starts once the pointer has moved 3 px, so a click stays a click. */
function follow(g: Gesture, e: PointerEvent): Gesture {
  const active = g.active || Math.abs(e.clientX - g.x0) > 3 || Math.abs(e.clientY - g.y0) > 3;
  return { ...g, x: e.clientX, y: e.clientY, active };
}

/** The rubber band in its root band's points. */
function rubberRect(g: Extract<Gesture, { kind: 'rubber' }>, scale: number): Geom {
  return rect((g.x0 - g.left) / scale, (g.y0 - g.top) / scale, (g.x - g.left) / scale, (g.y - g.top) / scale);
}

/** A band elements can be moved into: a root band, or a band inside one (with its origin in its root band). */
function targetFor(report: DesignerElement, placed: Map<string, Placed>, id: string): (Target & { root: string }) | null {
  const root = bands(report).find((b) => b.el.id === id);
  if (root) {
    // any element of the band knows the band's size; an empty band: the page width and the band's own height
    const inIt = [...placed.values()].find((p) => p.parent.id === id);
    const size = inIt?.size ?? { width: pageWidth(report), height: points(root.el.styles['min-height']) ?? 0 };
    return root.el.readOnly ? null : { band: root.el, origin: { x: 0, y: 0 }, size, root: id };
  }
  const p = placed.get(id);
  if (!p || p.el.type !== 'band' || lockedBy(report, p.el.id)) return null;
  return { band: p.el, origin: { x: p.box.x, y: p.box.y }, size: { width: p.box.width, height: p.box.height }, root: p.root };
}

/** Whether an element is inside another (at any depth). */
function within(e: DesignerElement, id: string): boolean {
  return (e.children ?? []).some((c) => c.id === id || within(c, id));
}

/** What every band and box needs from the canvas. */
interface Ctx {
  settings: CanvasSettings;
  menu?: (el: DesignerElement, at: { x: number; y: number }) => void;
  open?: (id: string) => void;
  /** Elements that overlap another one of their band (highlighted when switched on). */
  overlapping: Set<string>;
  /** Vertical guide lines (x positions, across every band). */
  xGuides: Guide[];
  setYGuides: (band: DesignerElement, gs: Guide[]) => void;
  /** Alignment hints: the lines a gesture snapped to, in its root band. */
  hints: { x?: number; y?: number; root?: string };
  placed: Map<string, Placed>;
  preview: Map<string, Geom>;
  scale: number;
  selection: string[];
  inheritedOf: Map<string, StyleMap>;
  /** RD-10.1: the styles the stylesheet's rules give elements (the layout's). */
  ruled?: DesignLayout['ruled'];
  /** CWBA-454: field ids to the names the field list gives them. */
  fieldNames: ReadonlyMap<string, string>;
  onDrop?: DropHandler;
  /** Selected elements that get resize handles (those a move or resize changes). */
  handlesFor: Set<string>;
  moving?: boolean;
  select: (ids: string[]) => void;
  startMove: (id: string, e: ReactPointerEvent) => void;
  startResize: (h: Handle, e: ReactPointerEvent) => void;
  startRubber: (root: string, e: ReactPointerEvent<HTMLElement>) => void;
}

/** The layout for the current document, re-asked shortly after edits stop. */
export function useLayout(doc: DesignerDocument, edited: boolean) {
  const [debounced, setDebounced] = useState(doc);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(doc), 250);
    return () => clearTimeout(t);
  }, [doc]);
  // every edit makes a new document object (ops.apply never mutates), so its identity is its version: a small key
  // instead of hashing the whole document on every render
  return useQuery({
    // the stored one too: a save changes the file, so the layout read when the report was opened no longer fits it
    queryKey: ['designerLayout', doc.path, doc.focus ?? '', edited ? versionOf(debounced) : `stored-${versionOf(doc.whole ?? doc)}`],
    // the version of the document the layout is for, so the canvas knows when its own boxes are out of date
    queryFn: async ({ signal }) => ({ ...(await (edited ? layoutApi.edited(debounced, signal) : layoutApi.stored(doc.path, signal, doc.focus))), v: edited ? versionOf(debounced) : -1 }),
    placeholderData: (prev) => prev,
    staleTime: Infinity,
    gcTime: 60_000,
    retry: false,
    refetchOnWindowFocus: false,
  });
}

const versions = new WeakMap<object, number>();
let nextVersion = 1;
function versionOf(doc: DesignerDocument): number {
  let v = versions.get(doc);
  if (v === undefined) {
    v = nextVersion++;
    versions.set(doc, v);
  }
  return v;
}

/** Each element's inherited text styles, from the report down through its bands. */
function inheritance(report: DesignerElement, ruled?: DesignLayout['ruled']): Map<string, StyleMap> {
  const out = new Map<string, StyleMap>();
  const walk = (e: DesignerElement, parent: StyleMap) => {
    out.set(e.id, parent);
    const mine = inherit(parent, withRules(e, ruled));
    (e.children ?? []).forEach((c) => walk(c, mine));
  };
  walk(report, {});
  return out;
}

function Band({ el, label, group, layout, width, collapsed, onToggle, edit, ctx, rubber }: {
  el: DesignerElement; label: string; group?: string; layout: DesignLayout | undefined; width: number;
  collapsed: boolean; onToggle: () => void; edit: (op: Op) => Edited; ctx: Ctx; rubber: Geom | null;
}) {
  const { scale, selection } = ctx;
  const [over, setOver] = useState(false);
  const drop = dropTarget(el, scale, ctx.onDrop, setOver);
  const box = layout?.bands[el.id];
  const styleHeight = points(el.styles['min-height']) ?? 0;
  // a band is never shorter than its own minimum height, so a resize shows at once, before the new layout arrives
  const heightPt = Math.max(box?.height ?? 0, styleHeight, 0);
  const [drag, setDrag] = useState<number | null>(null);
  const start = useRef<{ y: number; h: number } | null>(null);
  const hidden = el.styles.visible === 'false';
  // the band's own background, so that text made for it can be read here too (CWBA-432)
  const paper = typeof el.styles['background-color'] === 'string' ? el.styles['background-color'] : undefined;
  const shownPt = drag ?? heightPt;
  // what is hidden in the designer (RD-1.8: Report Designer's hideInLayoutGUI) isn't drawn, nor what is inside it
  const elements = descendants(el).filter((d) => ctx.placed.has(d.id) && !hiddenWithin(el, d.id));
  const hiddenBand = isHiddenInDesigner(el);
  const selected = selection.includes(el.id);
  // a second line needs the room of a second line, or it runs into the next band's name
  const roomy = !collapsed && !hiddenBand && shownPt * scale >= 28;
  const yGuides = useMemo(() => guidesOf(el, Y_GUIDES), [el]);

  const onDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    e.preventDefault();
    (e.target as HTMLElement).setPointerCapture(e.pointerId);
    start.current = { y: e.clientY, h: heightPt };
    setDrag(heightPt);
  };
  const onMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!start.current) return;
    setDrag(Math.max(0, Math.round(start.current.h + (e.clientY - start.current.y) / scale)));
  };
  const onUp = () => {
    if (start.current && drag != null && drag !== Math.round(heightPt)) {
      edit({ kind: 'style', id: el.id, name: 'min-height', value: String(drag) });
    }
    start.current = null;
    setDrag(null);
  };

  return (
    <section aria-label={label} className={cx('relative border-b border-dashed border-line', hidden && 'opacity-45')} data-band={el.id}>
      <div className="absolute top-0 flex items-start gap-1 text-right text-xs font-semibold text-ink-soft" style={{ left: -TITLE_W, width: TITLE_W - 10 - (ctx.settings.rulers ? RULER : 0) }}>
        <button aria-label={collapsed ? tx('canvas.expand', { band: label }) : tx('canvas.collapse', { band: label })} aria-expanded={!collapsed} className="ml-auto mt-0.5 text-ink-faint hover:text-ink" onClick={onToggle}>
          {collapsed ? <ChevronRight size={12} /> : <ChevronDown size={12} />}
        </button>
        <button className={cx('min-w-0 text-right leading-tight hover:text-accent', selected && 'text-accent')} title={group ? `${label}: ${group}` : undefined} onClick={() => ctx.select([el.id])}>
          {label}{group && roomy && <span className="block truncate font-normal">{group}</span>}{hidden && <span className="block font-normal italic">{tx('canvas.hidden')}</span>}
        </button>
      </div>
      {ctx.settings.rulers && !collapsed && !hiddenBand && (
        // outside the band's clipped drawing area, against its left edge
        <div className="absolute top-0 z-10" style={{ left: -RULER - 1, height: Math.max(shownPt * scale, MIN_BAND_PX) }}>
          <Ruler orientation="v" label={tx('ruler.band', { band: label })} lengthPt={Math.max(shownPt, MIN_BAND_PX / scale)} scale={scale} unit={ctx.settings.unit}
            guides={yGuides} onChange={(gs) => ctx.setYGuides(el, gs)} />
        </div>
      )}
      {hiddenBand ? (
        <div className="flex h-5 items-center bg-sunken px-2 text-xs italic text-ink-faint">{tx('canvas.hiddenBand')}</div>
      ) : collapsed ? (
        <div className="h-4 bg-sunken" />
      ) : (
        <div className={cx('relative', ctx.moving ? 'overflow-visible' : 'overflow-hidden', selected && (paper ? 'outline outline-2 -outline-offset-2 outline-accent/60' : 'bg-accent-soft/40'), over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')}
          style={{ height: Math.max(shownPt * scale, MIN_BAND_PX), width, ...gridBackground(ctx.settings, scale), ...(paper ? { backgroundColor: paper } : {}) }} data-drop-band={el.id} data-root={el.id} {...drop}
          onPointerDown={(e) => { if (e.target === e.currentTarget) ctx.startRubber(el.id, e); }}>
          {ctx.settings.showGuides && ctx.xGuides.map((g, i) => <span key={`gx${i}`} aria-hidden="true" className={cx('pointer-events-none absolute inset-y-0 z-[5] border-l border-dashed border-[#0a84ff]', !g.active && 'opacity-30')} style={{ left: g.position * scale }} />)}
          {ctx.settings.showGuides && yGuides.map((g, i) => <span key={`gy${i}`} aria-hidden="true" className={cx('pointer-events-none absolute inset-x-0 z-[5] border-t border-dashed border-[#0a84ff]', !g.active && 'opacity-30')} style={{ top: g.position * scale }} />)}
          {ctx.hints.root === el.id && ctx.hints.x != null && <span aria-hidden="true" data-hint="x" className="pointer-events-none absolute inset-y-0 z-40 border-l border-[#ff2d55]" style={{ left: ctx.hints.x * scale }} />}
          {ctx.hints.root === el.id && ctx.hints.y != null && <span aria-hidden="true" data-hint="y" className="pointer-events-none absolute inset-x-0 z-40 border-t border-[#ff2d55]" style={{ top: ctx.hints.y * scale }} />}
          {elements.map((d) => <Box key={d.id} el={d} ctx={ctx} />)}
          {elements.filter((d) => ctx.handlesFor.has(d.id)).map((d) => <Handles key={`h-${d.id}`} box={ctx.preview.get(d.id) ?? ctx.placed.get(d.id)!.box} ctx={ctx} />)}
          {rubber && <div aria-hidden="true" className="pointer-events-none absolute z-40 border border-accent bg-accent/10"
            style={{ left: rubber.x * scale, top: rubber.y * scale, width: rubber.width * scale, height: rubber.height * scale }} />}
        </div>
      )}
      {!collapsed && !hiddenBand && !!el.subreports?.length && (
        // what prints below the band's elements: sub-reports and crosstabs (RD-9.1)
        <div className="flex flex-wrap gap-1 bg-sunken px-1 py-0.5" style={{ width }}>
          {el.subreports.map((s) => (
            <button key={s.id} type="button" data-subreport={s.id} aria-pressed={selection.includes(s.id)} title={s.crosstab ? tx('canvas.editBelow') : tx('canvas.openBelow')}
              className={cx('max-w-full truncate rounded border bg-surface px-1.5 py-0.5 text-xs text-ink-soft hover:border-accent', selection.includes(s.id) ? 'border-accent text-accent-strong' : 'border-line')}
              onClick={() => ctx.select([s.id])} onDoubleClick={() => { if (s.crosstab || isSubReport(s)) ctx.open?.(s.id); }}>{s.crosstab ? crosstabLabel(s) : isSubReport(s) ? subReportLabel(s) : s.type}</button>
          ))}
        </div>
      )}
      {!collapsed && !hiddenBand && (
        <div role="separator" aria-orientation="horizontal" aria-label={tx('canvas.resize', { band: label })} aria-valuenow={Math.round(shownPt)}
          className="absolute inset-x-0 -bottom-1 z-20 h-2 cursor-ns-resize hover:bg-accent/30" onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} />
      )}
      {drag != null && <span className="absolute -bottom-5 right-0 rounded bg-ink px-1 text-xs text-surface">{drag} pt</span>}
    </section>
  );
}

const CURSOR: Record<Handle, string> = { n: 'ns-resize', s: 'ns-resize', e: 'ew-resize', w: 'ew-resize', ne: 'nesw-resize', sw: 'nesw-resize', nw: 'nwse-resize', se: 'nwse-resize' };

/** The resize handles around a selected element. */
function Handles({ box, ctx }: { box: Geom; ctx: Ctx }) {
  const { scale } = ctx;
  const x = box.x * scale;
  const y = box.y * scale;
  const w = box.width * scale;
  const h = box.height * scale;
  const at: Record<Handle, [number, number]> = { nw: [x, y], n: [x + w / 2, y], ne: [x + w, y], e: [x + w, y + h / 2], se: [x + w, y + h], s: [x + w / 2, y + h], sw: [x, y + h], w: [x, y + h / 2] };
  return (
    <>
      {HANDLES.map((hd) => (
        <span key={hd} role="presentation" data-handle={hd} className="absolute z-30 h-[7px] w-[7px] -translate-x-1/2 -translate-y-1/2 border border-accent bg-white"
          style={{ left: at[hd][0], top: at[hd][1], cursor: CURSOR[hd] }}
          onPointerDown={(e) => { e.stopPropagation(); e.preventDefault(); ctx.startResize(hd, e); }} />
      ))}
    </>
  );
}

/**
 * Drag-and-drop handlers that accept palette entries on a band (the root band, or a band inside it); the drop point
 * becomes the new element's position in that band, in points, as Report Designer places a dropped element.
 */
function dropTarget(band: DesignerElement, scale: number, onDrop: DropHandler | undefined, setOver: (o: boolean) => void) {
  if (!onDrop || band.readOnly) return {};
  const accepts = (e: ReactDragEvent) => e.dataTransfer.types.includes(PALETTE_MIME) || e.dataTransfer.types.includes(FIELD_MIME);
  return {
    onDragOver: (e: ReactDragEvent<HTMLElement>) => {
      if (!accepts(e)) return;
      e.preventDefault();
      e.stopPropagation();
      e.dataTransfer.dropEffect = 'copy';
      setOver(true);
    },
    onDragLeave: () => setOver(false),
    onDrop: (e: ReactDragEvent<HTMLElement>) => {
      if (!accepts(e)) return;
      e.preventDefault();
      e.stopPropagation();
      setOver(false);
      const r = e.currentTarget.getBoundingClientRect();
      const at = { x: (e.clientX - r.left) / scale, y: (e.clientY - r.top) / scale };
      if (e.dataTransfer.types.includes(FIELD_MIME)) {
        try {
          const f = JSON.parse(e.dataTransfer.getData(FIELD_MIME)) as ReportField;
          if (typeof f?.name === 'string' && typeof f.type === 'string') onDrop({ field: { name: f.name, type: f.type, source: String(f.source ?? ''), ...(typeof f.label === 'string' ? { label: f.label } : {}) } }, band, at);
        } catch {
          /* not a field */
        }
      } else onDrop({ palette: e.dataTransfer.getData(PALETTE_MIME) }, band, at);
    },
  };
}

/** Whether an element, or a band it is in (below `root`), is hidden in the designer. */
function hiddenWithin(root: DesignerElement, id: string): boolean {
  const walk = (e: DesignerElement, hidden: boolean): boolean | undefined => {
    for (const c of e.children ?? []) {
      const h = hidden || isHiddenInDesigner(c);
      if (c.id === id) return h;
      const r = walk(c, h);
      if (r !== undefined) return r;
    }
    return undefined;
  };
  return walk(root, false) ?? false;
}

/** A band's elements at every depth (nested bands' boxes are also relative to the root band). */
function descendants(e: DesignerElement): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (x: DesignerElement) => (x.children ?? []).forEach((c) => { out.push(c); walk(c); });
  walk(e);
  return out;
}

function Box({ el, ctx }: { el: DesignerElement; ctx: Ctx }) {
  const { scale } = ctx;
  const [over, setOver] = useState(false);
  // a band inside a band takes drops too (its position is the drop point inside it)
  const drop = el.type === 'band' ? dropTarget(el, scale, ctx.onDrop, setOver) : {};
  const preview = el.type === 'content' ? previewSrc(el) : null;
  const b = ctx.preview.get(el.id) ?? ctx.placed.get(el.id)!.box;
  const moving = ctx.preview.has(el.id);
  const css = cssFor(withRules(el, ctx.ruled), ctx.inheritedOf.get(el.id) ?? {}, scale);
  const shape = SHAPES.has(el.type);
  const text = shape ? '' : designText(el, ctx.fieldNames);
  const field = fieldOf(el);
  const readOnly = !!el.readOnly;
  const selected = ctx.selection.includes(el.id);
  const overlap = ctx.overlapping.has(el.id);
  return (
    <button type="button" title={`${el.type}${field ? tx('canvas.field', { field }) : ''}${el.name && !el.name.startsWith('anonymous') ? ` · ${el.name}` : ''}${readOnly ? tx('canvas.readOnly', { reason: el.readOnly }) : ''}`}
      aria-pressed={selected} data-element={el.id} data-overlap={overlap || undefined} data-drop-band={el.type === 'band' ? el.id : undefined}
      onPointerDown={(e) => { e.stopPropagation(); if (e.button === 0) ctx.startMove(el.id, e); }}
      onContextMenu={(e) => { if (!ctx.menu) return; e.preventDefault(); e.stopPropagation(); if (!ctx.selection.includes(el.id)) ctx.select([el.id]); ctx.menu(el, { x: e.clientX, y: e.clientY }); }}
      onDoubleClick={(e) => { if ((isSubReport(el) || el.type === CHART) && ctx.open) { e.stopPropagation(); ctx.open(el.id); } }}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); ctx.select(e.shiftKey ? toggle(ctx.selection, el.id) : [el.id]); } }}
      className={cx('absolute box-border overflow-hidden whitespace-nowrap text-left', el.type === 'band' ? 'border border-dashed border-line' : !css.borderTop && !css.borderLeft && !shape && 'outline outline-1 outline-line/70',
        el.type === 'ellipse' && 'rounded-[50%] border border-ink', el.type === 'rectangle' && !css.borderTop && 'border border-ink',
        readOnly && 'bg-[repeating-linear-gradient(135deg,#fdf3d8_0_6px,#fffaf0_6px_12px)] outline-[#c9a54a]',
        overlap && !selected && 'outline outline-1 outline-[#ff3b30] bg-[#ff3b30]/10', selected && 'z-10 outline outline-2 outline-accent', moving && 'pointer-events-none z-20 opacity-80',
        over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')} {...drop}
      style={{ ...css, left: b.x * scale, top: b.y * scale, width: Math.max(b.width * scale, 1), height: Math.max(b.height * scale, 1), padding: css.paddingTop ? undefined : `0 ${2 * scale}px` }}>
      {el.type === 'horizontal-line' && <span aria-hidden="true" className="absolute inset-x-0 top-1/2 border-t border-ink" />}
      {el.type === 'vertical-line' && <span aria-hidden="true" className="absolute inset-y-0 left-1/2 border-l border-ink" />}
      {readOnly ? <span className="text-xs font-semibold text-[#7a5300]">{tx('canvas.readOnlyBox', { type: el.type })}</span>
        : preview ? <img src={preview} alt="" className="pointer-events-none h-full w-full object-contain" /> : text}
    </button>
  );
}

const toggle = (sel: string[], id: string) => (sel.includes(id) ? sel.filter((x) => x !== id) : [...sel, id]);

const round2 = (n: number) => Math.round(n * 100) / 100;

/**
 * The grid as the band's background: a line every grid step and a darker one every `gridDivisions` steps (minor lines
 * closer than 4 px are left out), as Report Designer draws it.
 */
function gridBackground(s: CanvasSettings, scale: number): Record<string, string> {
  if (!s.showGrid) return {};
  const minor = s.gridSize * scale;
  const major = minor * s.gridDivisions;
  // images and sizes only, so a selected band keeps its background colour
  const layers: [string, number][] = [['rgba(0,0,0,0.10)', major], ...(minor >= 4 ? [['rgba(0,0,0,0.045)', minor] as [string, number]] : [])];
  return {
    backgroundImage: layers.flatMap(([c]) => [`linear-gradient(to right, ${c} 1px, transparent 1px)`, `linear-gradient(to bottom, ${c} 1px, transparent 1px)`]).join(', '),
    backgroundSize: layers.flatMap(([, st]) => [`${st}px ${st}px`, `${st}px ${st}px`]).join(', '),
  };
}
