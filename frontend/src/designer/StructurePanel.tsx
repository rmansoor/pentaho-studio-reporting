import { ChevronDown, ChevronRight, Database, EyeOff, FunctionSquare, ListTree, SlidersHorizontal } from 'lucide-react';
import { useEffect, useMemo, useRef, useState, type DragEvent, type MouseEvent as ReactMouseEvent } from 'react';
import { PointMenu, cx, toast, type MenuItem } from '@studio/common/components/ui';
import { BAND_LABEL, type DesignerDocument, type DesignerElement } from './designerApi';
import { layerOps } from './arrange';
import { CONTAINERS, lockedBy, type Op } from './ops';
import { hideOp, isHiddenInDesigner, parentOf, pathTo, treeDrop, whereOnRow, type Where } from './structure';

/**
 * The structure panel (RD-1.8, CWBA-237): a Report tab with every element of the report (bands, groups, elements,
 * sub-reports), its selection the canvas's selection; drag to reorder (the order is the drawing order) or to move
 * into another band; a context menu; hiding bands and elements in the designer. A Data tab lists the data sources and
 * their queries, the parameters and the functions (their editors come with RD-3 and RD-4).
 */
const DRAG = 'application/x-pentaho-tree';

export interface TreeActions {
  cut: () => void;
  copy: () => void;
  paste: () => void;
  duplicate: () => void;
  del: () => void;
}

export function label(e: DesignerElement): string {
  const base = BAND_LABEL[e.type] ?? e.type;
  if (e.type === 'relational-group') return `Group: ${(e.fields ?? []).join(', ') || e.name || '(no fields)'}`;
  return e.name && !e.name.startsWith('anonymous') ? `${base}  ${e.name}` : base;
}

export function StructurePanel({ doc, selection, onSelect, edit, actions }: {
  doc: DesignerDocument;
  selection: string[];
  onSelect: (ids: string[]) => void;
  edit: (op: Op) => boolean | void;
  actions: TreeActions;
}) {
  const [tab, setTab] = useState<'report' | 'data'>('report');
  return (
    <div className="flex min-h-0 flex-col">
      <div role="tablist" aria-label="Structure" className="flex gap-1 px-3 pb-1">
        {(['report', 'data'] as const).map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
            className={cx('flex items-center gap-1 border-b-2 px-1.5 py-1 text-[11px] font-semibold uppercase tracking-wide', tab === t ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
            {t === 'report' ? <ListTree size={12} /> : <Database size={12} />} {t === 'report' ? 'Report' : 'Data'}
          </button>
        ))}
      </div>
      {tab === 'report' ? <ReportTree doc={doc} selection={selection} onSelect={onSelect} edit={edit} actions={actions} /> : <DataTab doc={doc} />}
    </div>
  );
}

function ReportTree({ doc, selection, onSelect, edit, actions }: {
  doc: DesignerDocument; selection: string[]; onSelect: (ids: string[]) => void; edit: (op: Op) => boolean | void; actions: TreeActions;
}) {
  // open: the first two levels, and always the way to what is selected (on the canvas too)
  const [open, setOpen] = useState<Set<string>>(() => {
    const s = new Set<string>(['r']);
    (doc.report.children ?? []).forEach((c) => s.add(c.id));
    return s;
  });
  const primary = selection[selection.length - 1];
  useEffect(() => {
    if (!primary) return;
    const way = pathTo(doc.report, primary).slice(0, -1).map((e) => e.id);
    setOpen((o) => (way.every((id) => o.has(id)) ? o : new Set([...o, ...way])));
    // the selected row into view, once it is rendered
    requestAnimationFrame(() => document.querySelector(`[data-tree-row="${CSS.escape(primary)}"]`)?.scrollIntoView({ block: 'nearest' }));
  }, [primary, doc.report]);
  const [menu, setMenu] = useState<{ at: { x: number; y: number }; el: DesignerElement } | null>(null);
  const [drop, setDrop] = useState<{ id: string; where: Where } | null>(null);
  const dragging = useRef<string[]>([]);

  const toggle = (id: string) => setOpen((o) => { const n = new Set(o); if (n.has(id)) n.delete(id); else n.add(id); return n; });
  const click = (e: ReactMouseEvent, id: string) => onSelect(e.shiftKey || e.metaKey || e.ctrlKey ? (selection.includes(id) ? selection.filter((x) => x !== id) : [...selection, id]) : [id]);
  const run = (op: Op | { error: string } | null) => {
    if (!op) return;
    if ('error' in op) return toast(op.error, 'error');
    edit(op);
  };
  const menuItems = (el: DesignerElement): MenuItem[] => {
    const parent = parentOf(doc.report, el.id);
    const element = !!parent && CONTAINERS.has(parent.type);
    const lock = lockedBy(doc.report, el.id);
    const band = !!BAND_LABEL[el.type] || el.type === 'band';
    const hidden = isHiddenInDesigner(el);
    const layer = (how: 'top' | 'bottom') => () => { const ops = layerOps(doc.report, selection.includes(el.id) ? selection : [el.id], how); if (ops.length) run({ kind: 'batch', ops }); };
    return [
      { label: 'Cut', disabled: !element, onSelect: actions.cut },
      { label: 'Copy', disabled: !element, onSelect: actions.copy },
      { label: 'Paste', disabled: !band && !element, onSelect: actions.paste },
      { label: 'Duplicate', disabled: !element, onSelect: actions.duplicate },
      { separator: true },
      { label: 'Bring to front', disabled: !element, onSelect: layer('top') },
      { label: 'Send to back', disabled: !element, onSelect: layer('bottom') },
      { separator: true },
      { label: hidden ? 'Show in the designer' : 'Hide in the designer', icon: <EyeOff size={14} />, disabled: el.id === 'r' || (!!lock && lock.id !== el.id) || !(band || element),
        hint: 'still printed', onSelect: () => run(hideOp(el, !hidden)) },
      { separator: true },
      { label: 'Delete', danger: true, disabled: !element || (!!lock && lock.id !== el.id), onSelect: actions.del },
    ];
  };

  const onDragStart = (e: DragEvent, el: DesignerElement) => {
    const ids = selection.includes(el.id) ? selection : [el.id];
    if (!selection.includes(el.id)) onSelect([el.id]);
    dragging.current = ids;
    e.dataTransfer.setData(DRAG, ids.join(','));
    e.dataTransfer.effectAllowed = 'move';
  };
  const whereOf = (e: DragEvent, el: DesignerElement) => {
    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
    return whereOnRow(el, (e.clientY - r.top) / Math.max(1, r.height));
  };
  const onDragOver = (e: DragEvent, el: DesignerElement) => {
    if (!e.dataTransfer.types.includes(DRAG)) return;
    e.preventDefault();
    e.dataTransfer.dropEffect = 'move';
    const where = whereOf(e, el);
    if (drop?.id !== el.id || drop.where !== where) setDrop({ id: el.id, where });
  };
  const onDrop = (e: DragEvent, el: DesignerElement) => {
    if (!e.dataTransfer.types.includes(DRAG)) return;
    e.preventDefault();
    setDrop(null);
    const r = treeDrop(doc.report, dragging.current, el.id, whereOf(e, el));
    if ('error' in r) return toast(r.error, 'error');
    if (r.ops.length && edit({ kind: 'batch', ops: r.ops }) !== false && whereOf(e, el) === 'inside') setOpen((o) => new Set([...o, el.id]));
  };

  const row = (el: DesignerElement, depth: number): React.ReactNode => {
    const kids = [...(el.children ?? []), ...(el.subreports ?? [])];
    const isOpen = open.has(el.id);
    const sel = selection.includes(el.id);
    const parent = parentOf(doc.report, el.id);
    const draggable = !!parent && CONTAINERS.has(parent.type);
    const hidden = isHiddenInDesigner(el);
    const d = drop?.id === el.id ? drop.where : null;
    return (
      <div key={el.id} role="treeitem" aria-selected={sel} aria-expanded={kids.length ? isOpen : undefined} aria-level={depth + 1}>
        <div data-tree-row={el.id} draggable={draggable}
          onDragStart={(e) => onDragStart(e, el)} onDragOver={(e) => onDragOver(e, el)} onDragLeave={() => setDrop(null)} onDrop={(e) => onDrop(e, el)} onDragEnd={() => setDrop(null)}
          onContextMenu={(e) => { e.preventDefault(); if (!selection.includes(el.id)) onSelect([el.id]); setMenu({ at: { x: e.clientX, y: e.clientY }, el }); }}
          className={cx('relative flex items-center gap-1 py-0.5 pr-2 text-[13px]', sel ? 'bg-accent-soft text-accent-strong' : 'hover:bg-sunken', d === 'inside' && 'outline outline-2 -outline-offset-2 outline-accent', hidden && 'text-ink-faint')}
          style={{ paddingLeft: 8 + depth * 14 }}>
          {d === 'before' && <span aria-hidden="true" className="absolute inset-x-1 top-0 h-0.5 bg-accent" />}
          {d === 'after' && <span aria-hidden="true" className="absolute inset-x-1 bottom-0 h-0.5 bg-accent" />}
          {kids.length > 0 ? (
            <button aria-label={isOpen ? 'Collapse' : 'Expand'} className="text-ink-faint" onClick={() => toggle(el.id)}>{isOpen ? <ChevronDown size={13} /> : <ChevronRight size={13} />}</button>
          ) : <span className="w-[13px]" />}
          <button className="min-w-0 flex-1 truncate text-left" onClick={(e) => click(e, el.id)}>{label(el)}</button>
          {hidden && <EyeOff size={12} aria-label="hidden in the designer" className="shrink-0" />}
        </div>
        {isOpen && kids.map((k) => row(k, depth + 1))}
      </div>
    );
  };

  return (
    <div role="tree" aria-label="Report structure" aria-multiselectable="true" className="pb-2">
      {row(doc.report, 0)}
      <PointMenu at={menu?.at ?? null} items={menu ? menuItems(menu.el) : []} onClose={() => setMenu(null)} />
    </div>
  );
}

/** The report's data: its data sources with their queries (the one it uses marked), parameters and functions. */
function DataTab({ doc }: { doc: DesignerDocument }) {
  const r = doc.report;
  const fns = useMemo(() => r.expressions ?? [], [r.expressions]);
  const short = (cls: string) => cls.slice(cls.lastIndexOf('.') + 1);
  return (
    <div className="flex flex-col gap-3 px-3 pb-3 text-[13px]">
      <section aria-label="Data sources">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><Database size={12} /> Data sources</h3>
        {(r.dataSources ?? []).length === 0 && <p className="text-xs text-ink-faint">None</p>}
        {(r.dataSources ?? []).map((s, i) => (
          <div key={i} className="mb-1">
            <div className="font-medium">{s.label}{s.restricted && <span className="ml-1 text-xs text-[#7a5300]">restricted</span>}</div>
            {s.queries.map((q) => (
              <div key={q} className={cx('pl-3 text-xs', q === r.query ? 'font-semibold text-accent-strong' : 'text-ink-soft')}>{q}{q === r.query && ' · used by the report'}</div>
            ))}
          </div>
        ))}
      </section>
      <section aria-label="Parameters">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><SlidersHorizontal size={12} /> Parameters</h3>
        {doc.parameters.length === 0 && <p className="text-xs text-ink-faint">None</p>}
        {doc.parameters.map((p) => (
          <div key={p.name} className="flex justify-between gap-2"><span className="truncate">{p.name}{p.mandatory && <span className="text-danger"> *</span>}</span><span className="shrink-0 text-xs text-ink-faint">{short(p.valueType ?? p.class)}</span></div>
        ))}
      </section>
      <section aria-label="Functions">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><FunctionSquare size={12} /> Functions</h3>
        {fns.length === 0 && <p className="text-xs text-ink-faint">None</p>}
        {fns.map((f, i) => (
          <div key={i} className="flex justify-between gap-2"><span className="truncate">{f.name ?? '(unnamed)'}</span><span className="shrink-0 text-xs text-ink-faint">{short(f.class)}</span></div>
        ))}
      </section>
      <p className="text-xs text-ink-faint">Editing data sources, parameters and functions comes in a later release.</p>
    </div>
  );
}
