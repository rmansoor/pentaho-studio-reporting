import { useQuery } from '@tanstack/react-query';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { useEffect, useMemo, useRef, useState, type DragEvent as ReactDragEvent, type PointerEvent as ReactPointerEvent } from 'react';
import { ErrorBox, cx } from '@studio/common/components/ui';
import { bands, layoutApi, points, type DesignLayout, type DesignerDocument, type DesignerElement } from './designerApi';
import { SHAPES, cssFor, designText, inherit, pageWidth, type StyleMap } from './canvasStyle';
import type { Op } from './ops';
import { PALETTE_MIME, previewSrc } from './paletteModel';

/** A palette entry dropped on a band, at a point in that band (points). */
export type DropHandler = (type: string, band: DesignerElement, at: { x: number; y: number }) => void;

/**
 * The band canvas (RD-1.2, CWBA-231): the report's bands top to bottom, each with its title, height and a resize
 * handle, and its elements where Report Designer's design view draws them. Geometry comes from the server's design
 * layout (RD-1.1): the stored report's while nothing has changed, the edited document's after an edit. Elements are
 * HTML boxes styled from the document, showing field names and label text, never data.
 */

/** Points to CSS pixels at 100% (72 pt per inch, 96 px per inch). */
const PX_PER_PT = 96 / 72;
const TITLE_W = 132;
/** Empty bands still get room for their title and resize handle (Report Designer keeps them visible too). */
const MIN_BAND_PX = 22;

export function BandCanvas({ doc, edited, zoom, selected, onSelect, edit, onDrop }: {
  doc: DesignerDocument;
  /** Whether the document differs from the stored file (the layout then comes from the document). */
  edited: boolean;
  zoom: number;
  selected: string;
  onSelect: (id: string) => void;
  edit: (op: Op) => void;
  /** RD-1.3: a palette entry dropped on a band. */
  onDrop?: DropHandler;
}) {
  const layout = useLayout(doc, edited);
  const scale = zoom * PX_PER_PT;
  const width = pageWidth(doc.report) * scale;
  const [collapsed, setCollapsed] = useState<Set<string>>(new Set());
  const inheritedOf = useMemo(() => inheritance(doc.report), [doc.report]);
  // a failed re-layout (an edit the server refuses, a lost connection) keeps the last good one on screen
  const lastGood = useRef<DesignLayout | undefined>(undefined);
  if (layout.data) lastGood.current = layout.data;
  const l = layout.data ?? lastGood.current;
  if (layout.error && !l) return <ErrorBox error={layout.error} />;
  return (
    <div className="inline-block min-w-full pb-10" style={{ paddingLeft: TITLE_W }}>
      {layout.error && <div role="alert" className="mb-2 text-xs text-danger">The layout couldn't be updated: {(layout.error as Error).message}</div>}
      <div className={cx('relative bg-surface shadow-sm transition-opacity', layout.isFetching && 'opacity-80')} style={{ width }}>
        {bands(doc.report).map(({ el, label, group }) => (
          <Band key={el.id} el={el} label={label} group={group} layout={l} scale={scale} width={width}
            collapsed={collapsed.has(el.id)}
            onToggle={() => setCollapsed((c) => { const n = new Set(c); if (n.has(el.id)) n.delete(el.id); else n.add(el.id); return n; })}
            selected={selected} onSelect={onSelect} edit={edit} inheritedOf={inheritedOf} onDrop={onDrop} />
        ))}
      </div>
    </div>
  );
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
    queryFn: ({ signal }) => (edited ? layoutApi.edited(debounced, signal) : layoutApi.stored(doc.path, signal)),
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

function Band({ el, label, group, layout, scale, width, collapsed, onToggle, selected, onSelect, edit, inheritedOf, onDrop }: {
  el: DesignerElement; label: string; group?: string; layout: DesignLayout | undefined; scale: number; width: number;
  collapsed: boolean; onToggle: () => void; selected: string; onSelect: (id: string) => void; edit: (op: Op) => void;
  inheritedOf: Map<string, StyleMap>; onDrop?: DropHandler;
}) {
  const [over, setOver] = useState(false);
  const drop = dropTarget(el, scale, onDrop, setOver);
  const box = layout?.bands[el.id];
  const styleHeight = points(el.styles['min-height']) ?? 0;
  // a band is never shorter than its own minimum height, so a resize shows at once, before the new layout arrives
  const heightPt = Math.max(box?.height ?? 0, styleHeight, 0);
  const [drag, setDrag] = useState<number | null>(null);
  const start = useRef<{ y: number; h: number } | null>(null);
  const hidden = el.styles.visible === 'false';
  const shownPt = drag ?? heightPt;
  const elements = layout ? descendants(el).filter((d) => layout.elements[d.id]) : [];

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
        <button className={cx('text-right leading-tight hover:text-accent', selected === el.id && 'text-accent')} onClick={() => onSelect(el.id)}>
          {label}{group && <span className="block font-normal">{group}</span>}{hidden && <span className="block font-normal italic">hidden</span>}
        </button>
      </div>
      {collapsed ? (
        <div className="h-4 bg-sunken" />
      ) : (
        <div className={cx('relative overflow-hidden', selected === el.id && 'bg-accent-soft/40', over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')}
          style={{ height: Math.max(shownPt * scale, MIN_BAND_PX), width }} data-drop-band={el.id} {...drop}
          onClick={(e) => { if (e.target === e.currentTarget) onSelect(el.id); }}>
          {elements.map((d) => {
            const b = layout!.elements[d.id];
            return <Box key={d.id} el={d} scale={scale} left={b.x * scale} top={b.y * scale} w={b.width * scale} h={b.height * scale}
              selected={selected === d.id} onSelect={onSelect} inherited={inheritedOf.get(d.id) ?? {}} onDrop={onDrop} />;
          })}
        </div>
      )}
      {!collapsed && (
        <div role="separator" aria-orientation="horizontal" aria-label={`Resize ${label}`} aria-valuenow={Math.round(shownPt)}
          className="absolute inset-x-0 -bottom-1 h-2 cursor-ns-resize hover:bg-accent/30" onPointerDown={onDown} onPointerMove={onMove} onPointerUp={onUp} />
      )}
      {drag != null && <span className="absolute -bottom-5 right-0 rounded bg-ink px-1 text-[10px] text-white">{drag} pt</span>}
    </section>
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

function Box({ el, scale, left, top, w, h, selected, onSelect, inherited, onDrop }: {
  el: DesignerElement; scale: number; left: number; top: number; w: number; h: number; selected: boolean;
  onSelect: (id: string) => void; inherited: StyleMap; onDrop?: DropHandler;
}) {
  const [over, setOver] = useState(false);
  // a band inside a band takes drops too (its position is the drop point inside it)
  const drop = el.type === 'band' ? dropTarget(el, scale, onDrop, setOver) : {};
  const preview = el.type === 'content' ? previewSrc(el) : null;
  const css = cssFor(el, inherited, scale);
  const shape = SHAPES.has(el.type);
  const text = shape ? '' : designText(el);
  const readOnly = !!el.readOnly;
  return (
    <button type="button" title={`${el.type}${el.name && !el.name.startsWith('anonymous') ? ` · ${el.name}` : ''}${readOnly ? ` · read-only: ${el.readOnly}` : ''}`}
      onClick={(e) => { e.stopPropagation(); onSelect(el.id); }}
      className={cx('absolute box-border overflow-hidden whitespace-nowrap text-left', el.type === 'band' ? 'border border-dashed border-line' : !css.borderTop && !css.borderLeft && !shape && 'outline outline-1 outline-line/70',
        el.type === 'ellipse' && 'rounded-[50%] border border-ink', el.type === 'rectangle' && !css.borderTop && 'border border-ink',
        readOnly && 'bg-[repeating-linear-gradient(135deg,#fdf3d8_0_6px,#fffaf0_6px_12px)] outline-[#c9a54a]',
        selected && 'z-10 outline outline-2 outline-accent', over && 'bg-accent-soft/60 outline-2 outline-dashed outline-accent')} {...drop}
      style={{ ...css, left, top, width: Math.max(w, 1), height: Math.max(h, 1), padding: css.paddingTop ? undefined : `0 ${2 * scale}px` }}>
      {el.type === 'horizontal-line' && <span aria-hidden="true" className="absolute inset-x-0 top-1/2 border-t border-ink" />}
      {el.type === 'vertical-line' && <span aria-hidden="true" className="absolute inset-y-0 left-1/2 border-l border-ink" />}
      {readOnly ? <span className="text-[10px] font-semibold text-[#7a5300]">{el.type} · read-only</span>
        : preview ? <img src={preview} alt="" className="pointer-events-none h-full w-full object-contain" /> : text}
    </button>
  );
}
