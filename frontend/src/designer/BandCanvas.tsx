import { useQuery } from '@tanstack/react-query';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent as ReactDragEvent, type PointerEvent as ReactPointerEvent } from 'react';
import { ErrorBox, cx } from '@studio/common/components/ui';
import { bands, layoutApi, points, type DesignLayout, type DesignerDocument, type DesignerElement } from './designerApi';
import { SHAPES, cssFor, designText, inherit, pageWidth, type StyleMap } from './canvasStyle';
import { lockedBy, type Op } from './ops';
import { GRID, HANDLES, batch, movable, placeOps, placements, rect, resized, rubberBand, type Box as Geom, type Handle, type Placed, type Target } from './arrange';
import { PALETTE_MIME, previewSrc } from './paletteModel';

/** A palette entry dropped on a band, at a point in that band (points). */
export type DropHandler = (type: string, band: DesignerElement, at: { x: number; y: number }) => void;

/**
 * The band canvas (RD-1.2, CWBA-231): the report's bands top to bottom, each with its title, height and a resize
 * handle, and its elements where Report Designer's design view draws them. Geometry comes from the server's design
 * layout (RD-1.1): the stored report's while nothing has changed, the edited document's after an edit. Elements are
 * HTML boxes styled from the document, showing field names and label text, never data.
 *
 * RD-1.4 (CWBA-233): click, shift-click and rubber-band selection; drag to move (onto another band reparents);
 * resize handles; arrow keys nudge by 1 pt, shift+arrow by the grid step. Each gesture is one undo step. Until the
 * edited document's layout arrives, the canvas draws the boxes where the gesture put them.
 */

/** Points to CSS pixels at 100% (72 pt per inch, 96 px per inch). */
const PX_PER_PT = 96 / 72;
const TITLE_W = 132;
/** Empty bands still get room for their title and resize handle (Report Designer keeps them visible too). */
const MIN_BAND_PX = 22;

export function BandCanvas({ doc, edited, zoom, selection, onSelect, edit, onDrop }: {
  doc: DesignerDocument;
  /** Whether the document differs from the stored file (the layout then comes from the document). */
  edited: boolean;
  zoom: number;
  /** Selected element ids; the last is the one the details panel shows. */
  selection: string[];
  onSelect: (ids: string[]) => void;
  /** Applies an edit; false when it was refused (the editor says why). */
  edit: (op: Op) => boolean | void;
  /** RD-1.3: a palette entry dropped on a band. */
  onDrop?: DropHandler;
}) {
  const layout = useLayout(doc, edited);
  const scale = zoom * PX_PER_PT;
  const width = pageWidth(doc.report) * scale;
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const inheritedOf = useMemo(() => inheritance(doc.report), [doc.report]);
  // a failed re-layout (an edit the server refuses, a lost connection) keeps the last good one on screen
  const lastGood = useRef<(DesignLayout & { v: number }) | undefined>(undefined);
  if (layout.data) lastGood.current = layout.data;
  const l = layout.data ?? lastGood.current;

  // boxes a gesture produced, shown until the layout of the document it produced arrives
  const shown = useRef<{ base: DesignerDocument; doc?: DesignerDocument; boxes: Map<string, Geom> } | null>(null);
  if (shown.current && !shown.current.doc && doc !== shown.current.base) shown.current.doc = doc;
  const own = shown.current?.doc === doc && l?.v !== versionOf(doc) ? shown.current.boxes : undefined;
  const placed = useMemo(() => placements(doc.report, l, own, pageWidth(doc.report)), [doc.report, l, own]);

  const [gesture, setGesture] = useState<Gesture | null>(null);
  const live = useRef({ doc, placed, selection, scale, edit, onSelect, own });
  live.current = { doc, placed, selection, scale, edit, onSelect, own };

  /** Applies a move or resize: the operations, as one undo step, and the boxes to show until the new layout. */
  const commit = useCallback((boxes: Map<string, Geom>, targetOf: (p: Placed) => Target | null, sized: boolean) => {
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
    if (edit(op) === false) shown.current = null;
  }, []);

  // arrow keys nudge the selection: 1 pt, or the grid step with shift
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const d = ({ ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] } as Record<string, number[]>)[e.key];
      const t = e.target as HTMLElement | null;
      if (!d || e.ctrlKey || e.metaKey || e.altKey) return;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable)) return;
      if (document.querySelector('[role=dialog]')) return;
      const { doc, placed, selection } = live.current;
      const ids = movable(doc.report, placed, selection);
      if (!ids.length) return;
      e.preventDefault();
      const step = e.shiftKey ? GRID : 1;
      commit(new Map(ids.map((id) => {
        const b = placed.get(id)!.box;
        return [id, { ...b, x: Math.max(0, b.x + d[0] * step), y: Math.max(0, b.y + d[1] * step) }];
      })), () => null, false);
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
    const dx = Math.round((g.x - g.x0) / scale);
    const dy = Math.round((g.y - g.y0) / scale);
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
    const rootRect = (root: string) => document.querySelector(`[data-root="${CSS.escape(root)}"]`)?.getBoundingClientRect();
    const to = target ? rootRect(target.root) : undefined;
    // sub-reports stay in their band (moving one to another band isn't supported yet)
    const into = (p: Placed) => (target && target.band.id !== p.parent.id && p.el.type !== 'sub-report' ? target : null);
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

  /** Where the gesture currently draws each element it changes (CSS pixels, in its root band). */
  const preview = useMemo(() => {
    const out = new Map<string, Geom>();
    if (!gesture || !gesture.active || gesture.kind === 'rubber') return out;
    const dx = (gesture.x - gesture.x0) / scale;
    const dy = (gesture.y - gesture.y0) / scale;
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
  }, [gesture, placed, scale]);

  const ctx: Ctx = {
    placed, preview, scale, selection, inheritedOf, onDrop,
    handlesFor: new Set(movable(doc.report, placed, selection)),
    moving: gesture?.active && gesture.kind === 'move',
    select: onSelect,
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
    <div className="inline-block min-w-full select-none pb-10" style={{ paddingLeft: TITLE_W }}>
      {layout.error && <div role="alert" className="mb-2 text-xs text-danger">The layout couldn't be updated: {(layout.error as Error).message}</div>}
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
  placed: Map<string, Placed>;
  preview: Map<string, Geom>;
  scale: number;
  selection: string[];
  inheritedOf: Map<string, StyleMap>;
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
function useLayout(doc: DesignerDocument, edited: boolean) {
  const [debounced, setDebounced] = useState(doc);
  useEffect(() => {
    const t = setTimeout(() => setDebounced(doc), 250);
    return () => clearTimeout(t);
  }, [doc]);
  // every edit makes a new document object (ops.apply never mutates), so its identity is its version: a small key
  // instead of hashing the whole document on every render
  return useQuery({
    queryKey: ['designerLayout', doc.path, edited ? versionOf(debounced) : 'stored'],
    // the version of the document the layout is for, so the canvas knows when its own boxes are out of date
    queryFn: async ({ signal }) => ({ ...(await (edited ? layoutApi.edited(debounced, signal) : layoutApi.stored(doc.path, signal))), v: edited ? versionOf(debounced) : -1 }),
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
function inheritance(report: DesignerElement): Map<string, StyleMap> {
  const out = new Map<string, StyleMap>();
  const walk = (e: DesignerElement, parent: StyleMap) => {
    out.set(e.id, parent);
    const mine = inherit(parent, e);
    (e.children ?? []).forEach((c) => walk(c, mine));
  };
  walk(report, {});
  return out;
}

function Band({ el, label, group, layout, width, collapsed, onToggle, edit, ctx, rubber }: {
  el: DesignerElement; label: string; group?: string; layout: DesignLayout | undefined; width: number;
  collapsed: boolean; onToggle: () => void; edit: (op: Op) => boolean | void; ctx: Ctx; rubber: Geom | null;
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
  const shownPt = drag ?? heightPt;
  const elements = descendants(el).filter((d) => ctx.placed.has(d.id));
  const selected = selection.includes(el.id);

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
      <div className="absolute top-0 flex items-start gap-1 text-right text-[11px] font-semibold text-ink-soft" style={{ left: -TITLE_W, width: TITLE_W - 10 }}>
        <button aria-label={collapsed ? `Expand ${label}` : `Collapse ${label}`} aria-expanded={!collapsed} className="ml-auto mt-0.5 text-ink-faint hover:text-ink" onClick={onToggle}>
          {collapsed ? <ChevronRight size={12} /> : <ChevronDown size={12} />}
        </button>
        <button className={cx('text-right leading-tight hover:text-accent', selected && 'text-accent')} onClick={() => ctx.select([el.id])}>
          {label}{group && <span className="block font-normal">{group}</span>}{hidden && <span className="block font-normal italic">hidden</span>}
        </button>
      </div>
      {collapsed ? (
        <div className="h-4 bg-sunken" />
      ) : (
        <div className={cx('relative', ctx.moving ? 'overflow-visible' : 'overflow-hidden', selected && 'bg-accent-soft/40', over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')}
          style={{ height: Math.max(shownPt * scale, MIN_BAND_PX), width }} data-drop-band={el.id} data-root={el.id} {...drop}
          onPointerDown={(e) => { if (e.target === e.currentTarget) ctx.startRubber(el.id, e); }}>
          {elements.map((d) => <Box key={d.id} el={d} ctx={ctx} />)}
          {elements.filter((d) => ctx.handlesFor.has(d.id)).map((d) => <Handles key={`h-${d.id}`} box={ctx.preview.get(d.id) ?? ctx.placed.get(d.id)!.box} ctx={ctx} />)}
          {rubber && <div aria-hidden="true" className="pointer-events-none absolute z-40 border border-accent bg-accent/10"
            style={{ left: rubber.x * scale, top: rubber.y * scale, width: rubber.width * scale, height: rubber.height * scale }} />}
        </div>
      )}
      {!collapsed && (
        <div role="separator" aria-orientation="horizontal" aria-label={`Resize ${label}`} aria-valuenow={Math.round(shownPt)}
          className="absolute inset-x-0 -bottom-1 z-20 h-2 cursor-ns-resize hover:bg-accent/30" onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} />
      )}
      {drag != null && <span className="absolute -bottom-5 right-0 rounded bg-ink px-1 text-[10px] text-white">{drag} pt</span>}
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
  const accepts = (e: ReactDragEvent) => e.dataTransfer.types.includes(PALETTE_MIME);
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
      onDrop(e.dataTransfer.getData(PALETTE_MIME), band, { x: (e.clientX - r.left) / scale, y: (e.clientY - r.top) / scale });
    },
  };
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
  const css = cssFor(el, ctx.inheritedOf.get(el.id) ?? {}, scale);
  const shape = SHAPES.has(el.type);
  const text = shape ? '' : designText(el);
  const readOnly = !!el.readOnly;
  const selected = ctx.selection.includes(el.id);
  return (
    <button type="button" title={`${el.type}${el.name && !el.name.startsWith('anonymous') ? ` · ${el.name}` : ''}${readOnly ? ` · read-only: ${el.readOnly}` : ''}`}
      aria-pressed={selected} data-element={el.id} data-drop-band={el.type === 'band' ? el.id : undefined}
      onPointerDown={(e) => { e.stopPropagation(); ctx.startMove(el.id, e); }}
      onKeyDown={(e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); ctx.select(e.shiftKey ? toggle(ctx.selection, el.id) : [el.id]); } }}
      className={cx('absolute box-border overflow-hidden whitespace-nowrap text-left', el.type === 'band' ? 'border border-dashed border-line' : !css.borderTop && !css.borderLeft && !shape && 'outline outline-1 outline-line/70',
        el.type === 'ellipse' && 'rounded-[50%] border border-ink', el.type === 'rectangle' && !css.borderTop && 'border border-ink',
        readOnly && 'bg-[repeating-linear-gradient(135deg,#fdf3d8_0_6px,#fffaf0_6px_12px)] outline-[#c9a54a]',
        selected && 'z-10 outline outline-2 outline-accent', moving && 'pointer-events-none z-20 opacity-80',
        over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')} {...drop}
      style={{ ...css, left: b.x * scale, top: b.y * scale, width: Math.max(b.width * scale, 1), height: Math.max(b.height * scale, 1), padding: css.paddingTop ? undefined : `0 ${2 * scale}px` }}>
      {el.type === 'horizontal-line' && <span aria-hidden="true" className="absolute inset-x-0 top-1/2 border-t border-ink" />}
      {el.type === 'vertical-line' && <span aria-hidden="true" className="absolute inset-y-0 left-1/2 border-l border-ink" />}
      {readOnly ? <span className="text-[10px] font-semibold text-[#7a5300]">{el.type} · read-only</span>
        : preview ? <img src={preview} alt="" className="pointer-events-none h-full w-full object-contain" /> : text}
    </button>
  );
}

const toggle = (sel: string[], id: string) => (sel.includes(id) ? sel.filter((x) => x !== id) : [...sel, id]);
