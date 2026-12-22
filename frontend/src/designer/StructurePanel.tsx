import { CROSSTAB, crosstabLabel } from './crosstab';
import { afterEdit } from './dataChange';
import { Calendar, ChevronDown, ChevronRight, Database, EyeOff, ListChecks, FunctionSquare, Hash, ListTree, Rows3, SlidersHorizontal, Type as TextIcon } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState, type DragEvent, type MouseEvent as ReactMouseEvent } from 'react';
import { PointMenu, cx, toast, type MenuItem } from '@studio/common/components/ui';
import { BAND_LABEL, fieldsApi, type DataSource, type DesignerDocument, type DesignerMetadata, type DesignerElement, type ParameterMapping, type ReportField } from './designerApi';
import { DataSourcesPanel } from './DataSourcesPanel';
import { ParameterEditor } from './ParameterEditor';
import { GroupEditor } from './GroupEditor';
import { FunctionEditor } from './FunctionEditor';
import { specsOf } from './groups';
import { BANDED_IN, INDEX, isSubReport, isUnsaved, newSubReport, newSubReportName, newTocIndex, passesAll, subReportLabel, TOC } from './subreports';
import { MappingEditor } from './MappingEditor';
import { InspectionsPanel, useInspections } from './InspectionsPanel';
import { isStored } from './dataSources';
import { FIELD_MIME, elementTypeFor } from './fieldsModel';
import { layerOps } from './arrange';
import { CONTAINERS, inCrosstab, lockedBy, type Op, type Edited } from './ops';
import { hideOp, isHiddenInDesigner, parentOf, pathTo, treeDrop, whereOnRow, type Where } from './structure';

/**
 * The structure panel (RD-1.8, CWBA-237): a Report tab with every element of the report (bands, groups, elements,
 * sub-reports), its selection the canvas's selection; drag to reorder (the order is the drawing order) or to move
 * into another band; a context menu; hiding bands and elements in the designer. A Data tab lists the fields, the data
 * sources and their queries (RD-3.1: the data sources panel), the parameters and the functions.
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
  if (e.type === CROSSTAB) return crosstabLabel(e);
  if (e.type === TOC || e.type === INDEX) return subReportLabel(e);
  if (e.type === 'relational-group') return `Group: ${(e.fields ?? []).join(', ') || e.name || '(no fields)'}`;
  return e.name && !e.name.startsWith('anonymous') ? `${base}  ${e.name}` : base;
}

export function StructurePanel({ doc, stored, selection, onSelect, edit, actions, onOpen, onLook, md, overlaps }: {
  doc: DesignerDocument;
  /** RD-12.3: what the Checks tab inspects with (the metadata, and the elements drawn over another). */
  md?: DesignerMetadata;
  overlaps?: Set<string>;
  /** RD-9.1: open a crosstab's headers and cells in its own tab. */
  onLook?: (id: string) => void;
  /** RD-6.1: open a sub-report in its own tab. */
  onOpen?: (id: string) => void;
  /** RD-3.1: the master report's data sources as last saved. */
  stored?: DataSource[];
  selection: string[];
  onSelect: (ids: string[]) => void;
  edit: (op: Op) => Edited;
  actions: TreeActions;
}) {
  const [chosen, setTab] = useState<'report' | 'data' | 'checks'>('report');
  // a crosstab has no data of its own here: its query and fields are chosen in its dialog
  const tabs = doc.report.crosstab ? (['report'] as const) : (['report', 'data', 'checks'] as const);
  const tab = doc.report.crosstab ? 'report' : chosen;
  return (
    <div className="flex min-h-0 flex-col">
      <div role="tablist" aria-label="Structure" className="flex gap-1 px-3 pb-1">
        {tabs.map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)}
            className={cx('flex items-center gap-1 border-b-2 px-1.5 py-1 text-[11px] font-semibold uppercase tracking-wide', tab === t ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
            {t === 'report' ? <ListTree size={12} /> : t === 'data' ? <Database size={12} /> : <ListChecks size={12} />} {t === 'report' ? 'Report' : t === 'data' ? 'Data' : 'Checks'}
          </button>
        ))}
      </div>
      {tab === 'report' ? <ReportTree doc={doc} selection={selection} onSelect={onSelect} edit={edit} actions={actions} onOpen={onOpen} onLook={onLook} />
        : tab === 'data' ? <DataTab doc={doc} stored={stored} edit={edit} />
        : <ChecksTab doc={doc} md={md} overlaps={overlaps ?? NO_OVERLAPS} onSelect={(id) => onSelect([id])} />}
    </div>
  );
}

const NO_OVERLAPS: Set<string> = new Set();

/** RD-12.3: the inspections, worked out only while the tab is shown (they list the fields and check the formulas). */
function ChecksTab({ doc, md, overlaps, onSelect }: { doc: DesignerDocument; md?: DesignerMetadata; overlaps: Set<string>; onSelect: (id: string) => void }) {
  const { list, notes } = useInspections(doc, md, overlaps);
  return <InspectionsPanel inspections={list} notes={notes} onSelect={onSelect} />;
}

function ReportTree({ doc, selection, onSelect, edit, actions, onOpen, onLook }: {
  doc: DesignerDocument; selection: string[]; onSelect: (ids: string[]) => void; edit: (op: Op) => Edited; actions: TreeActions;
  onOpen?: (id: string) => void;
  onLook?: (id: string) => void;
}) {
  // open: the first two levels, and always the way to what is selected (on the canvas too)
  const [open, setOpen] = useState<Set<string>>(() => {
    const s = new Set<string>(['r']);
    (doc.report.children ?? []).forEach((c) => s.add(c.id));
    return s;
  });
  // the first Quick change gives every element a new id (CWBA-383): the bands stay open
  const bands = useRef(doc.report.children);
  useEffect(() => {
    const now = doc.report.children ?? [];
    const before = new Set(bands.current?.map((c) => c.id));
    bands.current = now;
    if (before.size && !now.some((c) => before.has(c.id))) setOpen((o) => new Set([...o, ...now.map((c) => c.id)]));
  }, [doc.report]);
  const primary = selection[selection.length - 1];
  const treeRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!primary) return;
    const way = pathTo(doc.report, primary).slice(0, -1).map((e) => e.id);
    setOpen((o) => (way.every((id) => o.has(id)) ? o : new Set([...o, ...way])));
    // the selected row into view, once it is rendered
    requestAnimationFrame(() => treeRef.current?.querySelector(`[data-tree-row="${CSS.escape(primary)}"]`)?.scrollIntoView({ block: 'nearest' }));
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
  const subReportItems = (el: DesignerElement): MenuItem[] => {
    const items: MenuItem[] = [];
    const add = (sub: DesignerElement, op: Op) => {
      afterEdit(edit(op), () => onOpen?.(sub.id));
    };
    if (CONTAINERS.has(el.type) && !lockedBy(doc.report, el.id)) {
      items.push({ label: 'Add a sub-report here', onSelect: () => {
        const sub = newSubReport(newSubReportName(doc.whole?.report ?? doc.report), true);
        add(sub, { kind: 'insert', parent: el.id, index: (el.children ?? []).length, element: sub });
      } });
      // RD-11.1: a table of contents or an index, inline as Report Designer places them
      for (const [type, what, base] of [[TOC, 'a table of contents', 'Table of contents'], [INDEX, 'an index', 'Index']] as const) {
        items.push({ label: `Add ${what} here`, onSelect: () => {
          const sub = newTocIndex(type, newSubReportName(doc.whole?.report ?? doc.report, base));
          add(sub, { kind: 'insert', parent: el.id, index: (el.children ?? []).length, element: sub });
        } });
      }
    }
    if (BANDED_IN.has(el.type) && !lockedBy(doc.report, el.id)) {
      items.push({ label: 'Add a banded sub-report', hint: 'runs after the band', onSelect: () => {
        const sub = newSubReport(newSubReportName(doc.whole?.report ?? doc.report), false);
        add(sub, { kind: 'subreports', band: el.id, subreports: [...(el.subreports ?? []), sub] });
      } });
    }
    const owner = bandedOwner(doc.report, el.id);
    if (isSubReport(el) && owner) {
      items.push({ label: `Delete ${el.type === TOC ? 'table of contents' : el.type === INDEX ? 'index' : 'sub-report'}`, danger: true, onSelect: () => run({ kind: 'subreports', band: owner.id, subreports: (owner.subreports ?? []).filter((s) => s.id !== el.id) }) });
    }
    return items.length ? [...items, { separator: true } as MenuItem] : [];
  };

  const menuItems = (el: DesignerElement): MenuItem[] => {
    const parent = parentOf(doc.report, el.id);
    const element = !!parent && CONTAINERS.has(parent.type) && !inCrosstab(doc.report, el.id);
    const lock = lockedBy(doc.report, el.id);
    const band = !!BAND_LABEL[el.type] || el.type === 'band';
    const hidden = isHiddenInDesigner(el);
    const layer = (how: 'top' | 'bottom') => () => { const ops = layerOps(doc.report, selection.includes(el.id) ? selection : [el.id], how); if (ops.length) run({ kind: 'batch', ops }); };
    return [
      // RD-6.1: a sub-report opens in its own tab (its data, groups, functions and bands)
      ...(isSubReport(el) && el.id !== doc.report.id && onOpen ? [{ label: `Open ${el.type === TOC ? 'table of contents' : el.type === INDEX ? 'index' : 'sub-report'}`, onSelect: () => onOpen(el.id) }, { separator: true } as MenuItem] : []),
      // RD-6.1: adding one, inline in a band or banded after it; removing a banded one
      ...subReportItems(el),
      // RD-9.1: a crosstab is changed in its dialog
      ...(el.type === CROSSTAB && onOpen ? [{ label: 'Edit crosstab…', disabled: !!lock, onSelect: () => onOpen(el.id) }] : []),
      ...(el.type === CROSSTAB && onLook && el.id !== doc.report.id ? [{ label: 'Headers and cells…', disabled: !!lock, onSelect: () => onLook(el.id) }] : []),
      ...(el.type === CROSSTAB ? [{ separator: true } as MenuItem] : []),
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
      { label: 'Delete', danger: true, disabled: !(element || el.type === CROSSTAB) || (!!lock && lock.id !== el.id), onSelect: actions.del },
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
          <button className="min-w-0 flex-1 truncate text-left" onClick={(e) => click(e, el.id)}
            onDoubleClick={() => { if ((isSubReport(el) && el.id !== doc.report.id) || (el.type === CROSSTAB && !lockedBy(doc.report, el.id))) onOpen?.(el.id); }}>{label(el)}</button>
          {hidden && <EyeOff size={12} aria-label="hidden in the designer" className="shrink-0" />}
        </div>
        {isOpen && kids.map((k) => row(k, depth + 1))}
      </div>
    );
  };

  return (
    <div ref={treeRef} role="tree" aria-label="Report structure" aria-multiselectable="true" className="pb-2">
      {row(doc.report, 0)}
      <PointMenu at={menu?.at ?? null} items={menu ? menuItems(menu.el) : []} onClose={() => setMenu(null)} />
    </div>
  );
}

const ICON = { 'number-field': <Hash size={12} />, 'date-field': <Calendar size={12} />, 'text-field': <TextIcon size={12} /> };

/**
 * The field selector (RD-1.9, CWBA-238): the stored report's query columns, functions and parameters, as the server
 * reads them (as the signed-in user). Drag one onto a band to place a matching field there.
 */
function Fields({ doc, stored }: { doc: DesignerDocument; stored?: DataSource[] }) {
  // RD-3.1: the fields of the query the report uses; a new or renamed one is read once saved
  const active = doc.report.query ?? null;
  const source = (doc.report.dataSources ?? []).find((s) => active !== null && s.queries.includes(active));
  // RD-6.1: a new sub-report's fields come from the server once the report is saved
  const readable = !isUnsaved(doc.focus) && ( active === null || !source || isStored(source, active, stored) );
  const q = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus), staleTime: Infinity, retry: false, enabled: readable });
  const groups: [string, ReportField[]][] = [
    ['Query columns', (q.data?.fields ?? []).filter((f) => f.source === 'table')],
    ['Functions', (q.data?.fields ?? []).filter((f) => f.source === 'expression')],
    ['Parameters', (q.data?.fields ?? []).filter((f) => f.source === 'parameter')],
    // RD-4.3: who runs the report, the server's address, the locale (env::username, env::roles...)
    ['System values', (q.data?.fields ?? []).filter((f) => f.source === 'environment')],
  ];
  return (
    <section aria-label="Fields">
      <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><ListTree size={12} /> Fields</h3>
      {!readable && <p className="text-xs text-ink-faint">{isUnsaved(doc.focus) ? 'Save the report to see this new sub-report\'s fields.' : `Save the report to see the fields of ${active}.`}</p>}
      {readable && q.isLoading && <p className="text-xs text-ink-faint">Reading the report's fields…</p>}
      {q.error && <p role="alert" className="text-xs text-danger">{(q.error as Error).message}</p>}
      {q.data?.error && <p role="alert" className="mb-1 text-xs text-danger">{q.data.error}</p>}
      {q.data?.notes.map((n) => <p key={n} className="mb-1 text-xs text-[#7a5300]">{n}</p>)}
      {q.data && groups.map(([title, list]) => list.length > 0 && (
        <div key={title} className="mb-1.5">
          <div className="text-[11px] text-ink-faint">{title}</div>
          <ul>
            {list.map((f) => (
              <li key={f.name} draggable title={`${f.name} · ${short(f.type)}. Drag it onto a band to place a ${elementTypeFor(f.type).replace('-', ' ')}.`}
                onDragStart={(e) => { e.dataTransfer.setData(FIELD_MIME, JSON.stringify(f)); e.dataTransfer.effectAllowed = 'copy'; }}
                className="flex cursor-grab items-center gap-1.5 rounded px-1 py-0.5 hover:bg-sunken">
                <span aria-hidden="true" className="text-ink-faint">{ICON[elementTypeFor(f.type)]}</span>
                <span className="min-w-0 flex-1 truncate">{f.label ? `${f.label}` : f.name}</span>
                {/* a column's id is in the tooltip (CWBA-432): a Metadata column's is long and leaves no room for its name */}
                {f.label && f.source !== 'table' && <span className="truncate text-[11px] text-ink-faint">{f.name}</span>}
              </li>
            ))}
          </ul>
        </div>
      ))}
    </section>
  );
}

const short = (cls: string) => cls.slice(cls.lastIndexOf('.') + 1);

/** RD-6.1: the band whose banded sub-reports include this one, or null. */
function bandedOwner(root: DesignerElement, id: string): DesignerElement | null {
  if ((root.subreports ?? []).some((s) => s.id === id)) return root;
  for (const c of [...(root.children ?? []), ...(root.subreports ?? [])]) {
    const f = bandedOwner(c, id);
    if (f) return f;
  }
  return null;
}

/** RD-6.2: a sub-report's imports or exports; own: the side that receives the value. */
function Passed({ title, list, own }: { title: string; list: ParameterMapping[] | undefined; own: 'name' | 'alias' }) {
  const from = own === 'name' ? 'alias' : 'name';
  return (
    <div className="mb-1.5">
      <div className="text-[11px] text-ink-faint">{title}</div>
      {passesAll(list) ? <p className="text-xs">Every field</p> : !list?.length && <p className="text-xs text-ink-faint">None</p>}
      {!passesAll(list) && (list ?? []).map((m) => (
        <div key={m[own]} className="flex justify-between gap-2"><span className="truncate">{m[own]}</span><span className="shrink-0 truncate text-xs text-ink-faint">{m.name === m.alias ? '' : `from ${m[from]}`}</span></div>
      ))}
    </div>
  );
}

/** The report's data: its data sources with their queries (the one it uses marked), parameters and functions. */
function DataTab({ doc, stored, edit }: { doc: DesignerDocument; stored?: DataSource[]; edit: (op: Op) => Edited }) {
  /** RD-4.1: the parameter editor. */
  const [params, setParams] = useState(false);
  /** RD-6.2: the editor of a sub-report's imports and exports. */
  const [mappings, setMappings] = useState(false);
  /** RD-5.1: the group editor. */
  const [groups, setGroups] = useState(false);
  /** RD-5.2: the function editor. */
  const [functions, setFunctions] = useState(false);
  const r = doc.report;
  const fns = useMemo(() => r.expressions ?? [], [r.expressions]);
  const short = (cls: string) => cls.slice(cls.lastIndexOf('.') + 1);
  return (
    <div className="flex flex-col gap-3 px-3 pb-3 text-[13px]">
      <Fields doc={doc} stored={stored} />
      <DataSourcesPanel doc={doc} stored={stored} edit={edit} />
      {doc.focus && (r.type === TOC || r.type === INDEX) ? (
        // RD-11.1: what fills it comes from the report as it runs, not from parameters
        <p className="text-xs text-ink-faint">{r.type === TOC
          ? 'Lists each value of its levels (Group fields in its properties) with the page it starts on. Place item-title, item-page, item-index or group-value-0 to 9 in its details.'
          : 'Lists each value of its data field (or formula) with the pages it is on. Place item-key and item-pages in its details.'}</p>
      ) : doc.focus ? (
        // RD-6.2: a sub-report's parameters are what it imports from its parent; it can also export to it
        <>
          <section aria-label="Sub-report parameters">
            <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><SlidersHorizontal size={12} /> Parameters<button aria-label="Edit the sub-report's parameters" title="Edit the sub-report's parameters" className="ml-auto text-[10px] font-normal normal-case text-accent hover:underline" onClick={() => setMappings(true)}>Edit…</button></h3>
            <Passed title="Imported from the parent" list={r.inputMappings} own="alias" />
            <Passed title="Exported to the parent" list={r.exportMappings} own="name" />
          </section>
          <MappingEditor doc={doc} open={mappings} edit={edit} onClose={() => setMappings(false)} />
        </>
      ) : (
        <>
      <section aria-label="Parameters">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><SlidersHorizontal size={12} /> Parameters<button aria-label="Edit the parameters" title="Edit the parameters" className="ml-auto text-[10px] font-normal normal-case text-accent hover:underline" onClick={() => setParams(true)}>Edit…</button></h3>
        {doc.parameters.length === 0 && <p className="text-xs text-ink-faint">None</p>}
        {doc.parameters.map((p) => (
          <div key={p.name} className="flex justify-between gap-2"><span className="truncate">{p.name}{p.mandatory && <span className="text-danger"> *</span>}</span><span className="shrink-0 text-xs text-ink-faint">{short(p.valueType ?? p.class)}</span></div>
        ))}
      </section>
      <ParameterEditor doc={doc} open={params} edit={edit} onClose={() => setParams(false)} />
        </>
      )}
      <section aria-label="Groups">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><Rows3 size={12} /> Groups<button aria-label="Edit the groups" title="Edit the groups" className="ml-auto text-[10px] font-normal normal-case text-accent hover:underline" onClick={() => setGroups(true)}>Edit…</button></h3>
        {specsOf(r).map((g, i) => (
          <div key={g.id} className="flex justify-between gap-2" style={{ paddingLeft: i * 8 }}><span className="truncate">{g.name || '(no name)'}</span><span className="shrink-0 truncate text-xs text-ink-faint">{g.fields.join(', ') || 'whole report'}</span></div>
        ))}
      </section>
      <GroupEditor doc={doc} open={groups} edit={edit} onClose={() => setGroups(false)} />
      <section aria-label="Functions">
        <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><FunctionSquare size={12} /> Functions<button aria-label="Edit the functions" title="Edit the functions" className="ml-auto text-[10px] font-normal normal-case text-accent hover:underline" onClick={() => setFunctions(true)}>Edit…</button></h3>
        {fns.length === 0 && <p className="text-xs text-ink-faint">None</p>}
        {fns.map((f, i) => (
          <div key={i} className="flex justify-between gap-2"><span className="truncate">{f.name ?? '(unnamed)'}</span><span className="shrink-0 text-xs text-ink-faint">{short(f.class)}</span></div>
        ))}
      </section>
      <FunctionEditor doc={doc} open={functions} edit={edit} onClose={() => setFunctions(false)} />
    </div>
  );
}
