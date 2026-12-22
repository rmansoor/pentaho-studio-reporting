import { DndContext, DragOverlay, PointerSensor, useDraggable, useDroppable, useSensor, useSensors, type DragEndEvent } from '@dnd-kit/core';
import { useQuery } from '@tanstack/react-query';
import {
  AlignCenter,
  AlignLeft,
  AlignRight,
  Bold,
  ChevronLeft,
  ChevronRight,
  Code2,
  Database,
  Download,
  FileText,
  Filter as FilterIcon,
  Italic,
  MoreHorizontal,
  Redo2,
  Search,
  Undo2,
  X,
  Calculator,
  Settings2,
  FileInput,
  Link2,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { AppHeader } from '@studio/common/components/AppHeader';
import { ImportDialog } from './ImportDialog';
import { MigrationDialog } from './MigrationDialog';
import { hasTokens, resolveTokens, tokenFields, tokenPrompts, unknownToken } from '@studio/common/report/titleTokens';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Divider, Empty, ErrorBox, Field, IconButton, Menu, Modal, PointMenu, Pop, Select, Spinner, Toggle, cx, inputCls, toast, type MenuItem } from '@studio/common/components/ui';
import { metaApi, pluginApi, postJson, sourcesApi } from '@studio/common/lib/api';
import { modelFromAddress, readableModel } from './newOnModel';
import { safeName } from '@studio/common/lib/export';
import { ScheduleDialog } from '@studio/common/components/ScheduleDialog';
import { uid } from '@studio/common/lib/history';
import { studioUrl } from '@studio/common/lib/route';
import { useFileDocument } from '@studio/common/lib/useFile';
import type { MetaColumn, MetaModel, ModelRef, ReportColumn, ReportFilter, ReportGroup, ReportSource, ReportSpec, SummaryType } from '@studio/common/lib/types';
import { ReportFilterDialog } from './ReportFilterDialog';
import { BandsSetup } from './BandsSetup';
import { PageSetup } from './PageSetup';
import { ColumnRules } from './ColumnRules';
import { ColumnFormat } from './ColumnFormat';
import { CalcDialog } from './CalcDialog';
import { ChartsEditor } from './ChartsEditor';
import { LinkButton } from './LinkEditor';
import { LayoutEditor } from './CrosstabEditor';
import { SubreportsEditor } from './SubreportsEditor';
import { CrosstabTable } from '@studio/common/report/CrosstabTable';
import { urlFilters } from '@studio/common/report/drill';
import { cascadeWhere, dependents, promptControl, validatePrompt } from '@studio/common/report/prompts';
import { PrintPreview } from './PrintPreview';
import { backLink, checkChoices, ignoredNote, readPromptHash, reportUrl, writePromptHash, type FromAddress } from './promptUrl';
import { OpenInDesignerDialog } from './OpenInDesignerDialog';
import { PrptDialog } from './PrptDialog';
import { RENDER_FORMATS, SCHEDULE_FORMATS, exportReport, setSourcePath, type RenderFormat } from './render';
import { SourceDialog, SourcesAdminDialog } from './SourceDialog';
import { ReportTable, useReportResult } from '@studio/common/report/ReportView';
import { AGG_LABEL, SUMMARY_LABEL, defaultSummary, summaryAllowed, describeReportFilter, isNumeric, newReport, paginate, reportExec, sourcePrompts, type ReportLine } from '@studio/common/report/reportModel';
import { quickApi } from '../designer/quickApi';
import { columnOf, sourceModel } from './columns';

export { sourceModel };

export function ReportApp({ path, mode }: { path: string | null; mode: 'edit' | 'view' }) {
  const file = useFileDocument<ReportSpec>('report', path);
  const spec = file.doc.value;
  const model = useQuery({ queryKey: ['metaModel', spec?.domain, spec?.model], queryFn: () => metaApi.model(spec!.domain, spec!.model), enabled: !!spec && !spec.source, staleTime: 600_000 });
  useEffect(() => setSourcePath(path), [path]);
  const address = useAddressPrompts(spec, !!spec && (!!spec.source || !!model.data));
  if (file.loading) return <Center><Spinner label="Opening report…" /></Center>;
  if (file.loadError) return <ErrorBox error={file.loadError} />;
  if (!spec) return <ModelPicker onPick={(m) => file.doc.replace(newReport(m.domain, m.model, m.name))} onSource={(source) => file.doc.replace({ ...newReport('', '', 'Query'), source })} openOnLoad={!path} />;
  // CWBA-104: a report on a query takes its fields from the query's columns
  if (spec.source) return address ? <Workspace file={file} spec={spec} model={sourceModel(spec.source)} initialMode={mode} address={address} /> : <Center><Spinner label="Checking the address…" /></Center>;
  if (model.error) return <ErrorBox error={model.error} />;
  if (!model.data) return <Center><Spinner label="Loading data model…" /></Center>;
  if (!address) return <Center><Spinner label="Checking the address…" /></Center>;
  return <Workspace file={file} spec={spec} model={model.data} initialMode={mode} address={address} />;
}

/**
 * CWBA-201: prompt values in the address (#f.<prompt>=…), read once when the report opens and checked before it
 * runs: against each prompt's type and rules, and a listed prompt's choices (the metadata values service).
 */
function useAddressPrompts(spec: ReportSpec | null, ready: boolean): FromAddress | null {
  const [state, setState] = useState<FromAddress | null>(null);
  const started = useRef(false);
  useEffect(() => {
    if (!spec || !ready || started.current) return;
    started.current = true;
    const prompts = (spec.source ? sourcePrompts(spec) : spec.filters).filter((f) => f.prompt);
    const read = readPromptHash(window.location.hash, prompts);
    if (!Object.keys(read.values).length) {
      setState(read);
      return;
    }
    checkChoices(read, prompts, (f, v) => metaApi.values(spec.domain, spec.model, f.column, v, 50).then((r) => r.values.map(String))).then(setState);
  }, [spec, ready]);
  return state;
}

const Center = ({ children }: { children: ReactNode }) => <div className="flex h-full items-center justify-center">{children}</div>;


function ModelPicker({ onPick, onSource, openOnLoad }: { onPick: (m: ModelRef) => void; onSource: (s: ReportSource) => void; openOnLoad?: boolean }) {
  const models = useQuery({ queryKey: ['metaModels'], queryFn: metaApi.models });
  // a new report on the model the address asks for (Studio Models' query tester), if the user can read it
  const [wanted] = useState(() => (openOnLoad ? modelFromAddress(window.location.search, window.location.hash) : null));
  const [unavailable, setUnavailable] = useState(false);
  useEffect(() => {
    if (!wanted || !models.data) return;
    const m = readableModel(wanted, models.data);
    if (m) onPick(m);
    else setUnavailable(true);
  }, [wanted, models.data]); // eslint-disable-line react-hooks/exhaustive-deps
  const sources = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list });
  const [queryOpen, setQueryOpen] = useState(false);
  const [adminOpen, setAdminOpen] = useState(false);
  return (
    <div className="mx-auto flex h-full max-w-3xl flex-col px-6 py-10">
      <h1 className="text-2xl font-semibold text-ink">New report</h1>
      <p className="mt-1 text-ink-soft">Choose the data model to report on. Its business views become the fields you can drag onto the report.</p>
      {unavailable && <p role="alert" className="mt-2 text-sm text-[#7a5300]">The model {wanted?.model} in {wanted?.domain} isn't one you can report on; choose another.</p>}
      {sources.data && (sources.data.author || sources.data.admin) && (
        <div className="mt-3 flex gap-2">
          {sources.data.author && <Button size="sm" onClick={() => setQueryOpen(true)}>Report on a query (approved SQL or OLAP source)…</Button>}
          {sources.data.admin && <Button size="sm" variant="ghost" onClick={() => setAdminOpen(true)}>Approved data sources…</Button>}
        </div>
      )}
      <SourceDialog open={queryOpen} onClose={() => setQueryOpen(false)} source={null} onSave={onSource} />
      <SourcesAdminDialog open={adminOpen} onClose={() => setAdminOpen(false)} />
      <div className="mt-6 min-h-0 flex-1 overflow-auto">
        {models.isLoading && <Spinner label="Loading models…" />}
        {models.error && <ErrorBox error={models.error} />}
        <div className="grid gap-2 sm:grid-cols-2">
          {models.data?.map((m) => (
            <button key={`${m.domain}/${m.model}`} onClick={() => onPick(m)} className="flex items-start gap-3 rounded-xl border border-line bg-surface p-4 text-left shadow-sm transition hover:border-accent hover:shadow-md">
              <Database size={20} className="mt-0.5 shrink-0 text-ok" />
              <span className="min-w-0">
                <span className="block truncate font-medium text-ink">{m.name}</span>
                <span className="block truncate text-xs text-ink-soft">{m.description || m.domain}</span>
              </span>
            </button>
          ))}
        </div>
        {models.data?.length === 0 && <p className="text-ink-soft">No metadata models are available. Create one with the Data Source Wizard.</p>}
      </div>
    </div>
  );
}

/** CWBA-386: on an .xtable once Quick reports are .prpt files. */
export const XTABLE_NOTE = 'This is an older Quick report (.xtable). New reports are .prpt files: “Save as” makes one, which opens in Quick and in Designer. An administrator can convert all Quick reports at once.';

/** CWBA-383: what a layout edited by hand leaves to Designer. */
const LIMITED = 'The layout was edited by hand: new columns, groups, charts and the layout are changed in Designer. Here you can replace or remove a field.';

type FileDoc = ReturnType<typeof useFileDocument<ReportSpec>>;
/** What the editor needs of a file: its own .xtable, or a .prpt open in the Report Designer (CWBA-383). */
export type WorkspaceFile = Pick<FileDoc, 'path' | 'dirty' | 'saveAsOpen' | 'setSaveAsOpen' | 'setPrepare'> & {
  save: () => unknown;
  saveTo: (path: string) => unknown;
  doc: Pick<FileDoc['doc'], 'set' | 'undo' | 'redo' | 'canUndo' | 'canRedo'>;
};
type DragData = { kind: 'field'; col: MetaColumn } | { kind: 'column'; id: string };

function FieldItem({ col, onAdd, menu }: { col: MetaColumn; onAdd: () => void; menu: MenuItem[] }) {
  const { attributes, listeners, setNodeRef, isDragging } = useDraggable({ id: `f:${col.id}`, data: { kind: 'field', col } satisfies DragData });
  return (
    <div className={cx('group flex items-center rounded-md hover:bg-sunken', isDragging && 'opacity-40')}>
      <div ref={setNodeRef} {...attributes} {...listeners} role="button" onDoubleClick={onAdd} title={col.description || 'Drag onto the report, or double-click to add'} className="min-w-0 flex-1 cursor-grab truncate px-2 py-1 text-[13px]">
        <span className={cx('mr-1.5 inline-block w-4 text-center font-mono text-[10px]', isNumeric(col.dataType) ? 'text-accent' : col.dataType === 'DATE' ? 'text-[#b38600]' : 'text-ink-faint')}>
          {isNumeric(col.dataType) ? '#' : col.dataType === 'DATE' ? '◷' : 'A'}
        </span>
        {col.name}
      </div>
      <Menu items={menu} align="end" trigger={<button aria-label={`${col.name} actions`} className="mr-1 rounded p-0.5 text-ink-faint opacity-0 hover:text-ink focus:opacity-100 group-hover:opacity-100"><MoreHorizontal size={14} /></button>} />
    </div>
  );
}

function Drop({ id, children, className, label }: { id: string; children: ReactNode; className?: string; label?: string }) {
  const { setNodeRef, isOver } = useDroppable({ id, data: { target: id } });
  return (
    <div ref={setNodeRef} aria-label={label} className={cx(className, isOver && 'ring-2 ring-accent ring-offset-1')}>
      {children}
    </div>
  );
}

/** @param embedded in the Report Designer, which has the file bar, undo, save and exports, and owns the address */
/** @param limited a layout edited by hand (CWBA-383): fields can be replaced or removed, nothing gets a new place */
export function Workspace({ file, spec, model, initialMode, address, embedded = false, limited = false }: { file: WorkspaceFile; spec: ReportSpec; model: MetaModel; initialMode: 'edit' | 'view'; address: FromAddress; embedded?: boolean; limited?: boolean }) {
  const set = file.doc.set;
  const [mode, setMode] = useState(initialMode);
  const edit = mode === 'edit';
  const [tab, setTab] = useState<'data' | 'format' | 'general'>('data');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<string | null>(null);
  const [menu, setMenu] = useState<{ at: { x: number; y: number }; items: MenuItem[] } | null>(null);
  const [filterDlg, setFilterDlg] = useState<{ col: MetaColumn; existing?: ReportFilter | null; prompt?: boolean } | null>(null);
  // a value from the address replaces the prompt's default (CWBA-201)
  const [promptValues, setPromptValues] = useState<Record<string, string[]>>(() => address.values);
  // prompts' defaults as this run worked them out (formula defaults), so the address only shows what the viewer changed
  const [formulaDefaults, setFormulaDefaults] = useState<Record<string, string[]>>({});
  const [addressNote, setAddressNote] = useState(() => ignoredNote(address.ignored));
  // opened from a dashboard link in this tab (CWBA-155): the way back, read once
  const [back] = useState(() => (embedded ? null : backLink(window.location.hash)));
  const [importOpen, setImportOpen] = useState(false);
  // RD-14.5 (CWBA-385): administrators convert Quick reports for good
  const [migrationOpen, setMigrationOpen] = useState(false);
  // CWBA-386: when Quick reports are .prpt files, no new .xtable is made: "Save as" saves a .prpt instead
  const quickOn = useQuery({ queryKey: ['quickEnabled'], queryFn: () => quickApi.enabled().then((r) => r.enabled, () => false), enabled: !embedded, staleTime: Infinity });
  const noNewXtable = !embedded && quickOn.data === true;
  const sources = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, staleTime: 60_000 });
  const [openDlg, setOpenDlg] = useState(false);
  const [queryDlg, setQueryDlg] = useState(false);
  const [dragLabel, setDragLabel] = useState<string | null>(null);
  const [scheduleOpen, setScheduleOpen] = useState(false);
  const [printLayout, setPrintLayout] = useState(false);
  const [prptOpen, setPrptOpen] = useState(false);
  const [designerOpen, setDesignerOpen] = useState(false);
  const [calcDlg, setCalcDlg] = useState<{ existing: ReportColumn | null } | null>(null);
  const withExec = useCallback((s: ReportSpec): ReportSpec => ({ ...s, exec: reportExec(s) }), []);
  // a query source's parameters are the report's prompts (CWBA-104)
  const promptFilters = useMemo(() => (spec.source ? sourcePrompts(spec) : spec.filters), [spec]);
  const [queryDlg2, setQueryDlg2] = useState(false);
  const { setPrepare } = file;
  useEffect(() => {
    setPrepare(withExec);
    return () => setPrepare(null);
  }, [setPrepare, withExec]);
  const cols = useMemo(() => new Map(model.categories.flatMap((c) => c.columns.map((col) => [col.id, col] as const))), [model]);
  // a drill link's target (CWBA-101): URL parameters set filter values or filter on model columns
  const fromUrl = useMemo(() => urlFilters(spec, embedded ? '' : window.location.search, cols), [spec, cols, embedded]);
  useEffect(() => {
    if (Object.keys(fromUrl.promptValues).length) setPromptValues((v) => ({ ...fromUrl.promptValues, ...v }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);
  // CWBA-103: formula defaults (evaluated by the server, like scheduled runs) for prompts without a value yet
  useEffect(() => {
    for (const f of spec.filters) {
      if (!f.prompt?.defaultFormula || fromUrl.promptValues[f.id] || address.values[f.id]) continue;
      postJson<{ values: string[] }>(`${pluginApi('report')}/formula/eval`, { formula: f.prompt.defaultFormula, control: f.prompt.control, dataType: f.dataType })
        .then((r) => {
          setFormulaDefaults((d) => ({ ...d, [f.id]: r.values }));
          setPromptValues((v) => (v[f.id] ? v : { ...v, [f.id]: r.values }));
        })
        .catch((e) => toast(`${f.prompt?.label}: ${(e as Error).message}`, 'error'));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [spec.filters.map((f) => `${f.id}:${f.prompt?.defaultFormula ?? ''}`).join('|')]);
  // invalid prompt values are shown with their message and not applied
  const promptErrors = useMemo(() => Object.fromEntries(promptFilters.filter((f) => f.prompt && promptValues[f.id]).map((f) => [f.id, validatePrompt(f, promptValues[f.id])] as const).filter(([, m]) => m)), [promptFilters, promptValues]);
  const validPromptValues = useMemo(() => Object.fromEntries(Object.entries(promptValues).filter(([id]) => !promptErrors[id])), [promptValues, promptErrors]);
  // CWBA-201: the viewer's prompt choices stay in the address (no history entries), so reload and bookmarks keep them
  useEffect(() => {
    if (embedded) return;
    const prompts = promptFilters.filter((f) => f.prompt);
    const h = writePromptHash(window.location.hash, prompts, promptValues, formulaDefaults);
    if (h !== window.location.hash && (h || window.location.hash)) window.history.replaceState(window.history.state, '', `${window.location.pathname}${window.location.search}${h}`);
  }, [promptFilters, promptValues, formulaDefaults, embedded]);
  const copyLink = () => {
    if (!file.path) return;
    const url = reportUrl(file.path, writePromptHash('', promptFilters.filter((f) => f.prompt), validPromptValues, null));
    navigator.clipboard?.writeText(url).then(() => toast('Link copied, with the current prompt values'), () => toast(`Copy this link: ${url}`));
  };
  const result = useReportResult(spec, validPromptValues, fromUrl.extraFilters.length ? fromUrl.extraFilters : undefined, file.path);
  // CWBA-176: {prompt:…} and {field:…} in the title and subtitle, filled as the server fills them
  const firstRow = useCallback((field: string): unknown => {
    const i = result.body?.columns.findIndex((c) => c.column === field) ?? -1;
    if (i >= 0) return result.data?.rows[0]?.[i] ?? null;
    const ci = spec.columns.findIndex((c) => c.column === field);
    const line = result.lines.find((l) => l.kind === 'data');
    return ci >= 0 && line ? line.values[ci] : null;
  }, [result.body, result.data, result.lines, spec.columns]);
  const withValues = (text: string) => (hasTokens(text) ? resolveTokens(text, spec, validPromptValues, firstRow) : text);
  const badToken = unknownToken(spec.title, spec) ?? unknownToken(spec.options.subtitle, spec);
  const titleTokenError = badToken ? `${badToken} is not a prompt or field of this report` : null;
  const pages = useMemo(() => paginate(result.lines, spec.options.pageSize, spec.groups), [result.lines, spec.options.pageSize, spec.groups]);
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }));

  const toColumn = columnOf;
  /** In a layout edited by hand a new column or group has no place: Designer adds it. */
  const noPlace = () => toast(LIMITED, 'error');
  const replaceField = (id: string, c: MetaColumn) => set((s) => ({ ...s, columns: s.columns.map((x) => (x.id === id ? { ...toColumn(c), id: x.id, style: x.style, rules: x.rules, sort: x.sort } : x)) }));
  const addColumn = (c: MetaColumn, at?: number) => (limited ? noPlace() : set((s) => { const list = [...s.columns]; list.splice(at ?? list.length, 0, toColumn(c)); return { ...s, columns: list }; }));
  const addGroup = (c: MetaColumn) => (limited ? noPlace() : set((s) => (s.groups.some((g) => g.column === c.id) ? s : { ...s, groups: [...s.groups, { id: uid('g'), column: c.id, category: c.category, caption: c.name, dataType: c.dataType, sort: 'ASC', showSummary: true }], columns: s.columns.filter((x) => x.column !== c.id) })));
  const patchCol = (id: string, p: Partial<ReportColumn>) => set((s) => ({ ...s, columns: s.columns.map((c) => (c.id === id ? { ...c, ...p } : c)) }));
  const moveCol = (id: string, d: -1 | 1) => (limited ? noPlace() : set((s) => { const i = s.columns.findIndex((c) => c.id === id); const j = i + d; if (j < 0 || j >= s.columns.length) return s; const list = [...s.columns]; [list[i], list[j]] = [list[j], list[i]]; return { ...s, columns: list }; }));
  const upsertFilter = (f: ReportFilter) => set((s) => ({ ...s, filters: s.filters.some((x) => x.id === f.id) ? s.filters.map((x) => (x.id === f.id ? f : x)) : [...s.filters, f] }));

  const fieldMenu = (c: MetaColumn): MenuItem[] => [
    ...(limited ? [] : [
      { label: 'Add as column', onSelect: () => addColumn(c) },
      { label: 'Group by', onSelect: () => addGroup(c) },
    ]),
    // a query report filters through its query's parameters (CWBA-104)
    ...(spec.source ? [] : [
      { label: 'Filter…', onSelect: () => setFilterDlg({ col: c }) },
      { label: 'Add as prompt…', onSelect: () => setFilterDlg({ col: c, prompt: true }) },
    ]),
  ];
  const upsertColumn = (col: ReportColumn) => set((s) => ({ ...s, columns: s.columns.some((x) => x.id === col.id) ? s.columns.map((x) => (x.id === col.id ? col : x)) : [...s.columns, col] }));
  /** Another field in the column's place: its heading, look and rules stay. */
  const replaceWith = (c: ReportColumn): MenuItem => ({ label: 'Replace with', children: model.categories.map((cat) => ({ label: cat.name, children: cat.columns.filter((x) => x.id !== c.column).map((x) => ({ label: x.name, onSelect: () => replaceField(c.id, x) })) })) });
  const columnMenu = (c: ReportColumn): MenuItem[] => {
    if (c.calc) {
      // Calculated columns: computed by the engine during the run, so they cannot be sorted, filtered or grouped.
      return [
        { label: 'Edit calculation…', onSelect: () => setCalcDlg({ existing: c }) },
        { label: 'Summary', children: (Object.keys(SUMMARY_LABEL) as SummaryType[]).filter((s) => isNumeric(c.dataType) || ['NONE', 'COUNT', 'COUNT_DISTINCT'].includes(s)).map((s) => ({ label: SUMMARY_LABEL[s], checked: c.summary === s, onSelect: () => patchCol(c.id, { summary: s }) })) },
        { label: 'Format…', onSelect: () => { setSelected(c.id); setTab('format'); } },
        { separator: true },
        { label: 'Move left', onSelect: () => moveCol(c.id, -1) },
        { label: 'Move right', onSelect: () => moveCol(c.id, 1) },
        { label: 'Remove', danger: true, onSelect: () => set((s) => ({ ...s, columns: s.columns.filter((x) => x.id !== c.id) })) },
      ];
    }
    const meta = cols.get(c.column);
    const aggs = ['NONE', ...(meta?.aggregations.length ? meta.aggregations.filter((a) => a !== 'NONE') : isNumeric(c.dataType) ? ['SUM', 'AVERAGE', 'COUNT', 'MINIMUM', 'MAXIMUM'] : ['COUNT', 'COUNT_DISTINCT'])];
    return [
      { label: 'Sort ascending', checked: c.sort === 'ASC', onSelect: () => patchCol(c.id, { sort: c.sort === 'ASC' ? null : 'ASC' }) },
      { label: 'Sort descending', checked: c.sort === 'DESC', onSelect: () => patchCol(c.id, { sort: c.sort === 'DESC' ? null : 'DESC' }) },
      { separator: true },
      // CWBA-511: a total that would add up averages, distinct counts, minimums or maximums is replaced, and not offered
      { label: 'Aggregation', children: aggs.map((a) => ({ label: AGG_LABEL[a] ?? a, checked: c.aggregation === a, onSelect: () => patchCol(c.id, { aggregation: a, summary: summaryAllowed(a, c.summary) ? c.summary : defaultSummary({ ...meta, dataType: c.dataType, defaultAggregation: a } as MetaColumn) }) })) },
      { label: 'Summary', children: (Object.keys(SUMMARY_LABEL) as SummaryType[]).filter((s) => (isNumeric(c.dataType) || ['NONE', 'COUNT', 'COUNT_DISTINCT'].includes(s)) && summaryAllowed(c.aggregation, s)).map((s) => ({ label: SUMMARY_LABEL[s], checked: c.summary === s, onSelect: () => patchCol(c.id, { summary: s }) })) },
      { separator: true },
      { label: 'Filter…', disabled: !meta || !!spec.source, onSelect: () => meta && setFilterDlg({ col: meta }) },
      { label: 'Prompt…', disabled: !meta || !!spec.source, onSelect: () => meta && setFilterDlg({ col: meta, prompt: true }) },
      ...(limited ? [replaceWith(c)] : [{ label: 'Group by this', disabled: !meta, onSelect: () => meta && addGroup(meta) }]),
      { label: 'Format…', onSelect: () => { setSelected(c.id); setTab('format'); } },
      { separator: true },
      ...(limited ? [] : [
        { label: 'Move left', onSelect: () => moveCol(c.id, -1) },
        { label: 'Move right', onSelect: () => moveCol(c.id, 1) },
      ]),
      { label: 'Remove', danger: true, onSelect: () => set((s) => ({ ...s, columns: s.columns.filter((x) => x.id !== c.id) })) },
    ];
  };

  const onDragEnd = (e: DragEndEvent) => {
    setDragLabel(null);
    const d = e.active.data.current as DragData | undefined;
    const target = (e.over?.data.current as { target?: string } | undefined)?.target;
    if (!d || !target) return;
    if (target === 'columns' && d.kind === 'field') addColumn(d.col);
    else if (target === 'groups' && d.kind === 'field') addGroup(d.col);
    else if (target === 'filters' && d.kind === 'field') setFilterDlg({ col: d.col });
    else if (target.startsWith('before:')) {
      const beforeId = target.slice(7);
      if (d.kind === 'field' && limited) replaceField(beforeId, d.col);
      else if (d.kind === 'field') addColumn(d.col, spec.columns.findIndex((c) => c.id === beforeId));
      else if (d.kind === 'column' && limited) { if (d.id !== beforeId) noPlace(); }
      else if (d.kind === 'column' && d.id !== beforeId)
        set((s) => {
          const list = s.columns.filter((c) => c.id !== d.id);
          list.splice(list.findIndex((c) => c.id === beforeId), 0, s.columns.find((c) => c.id === d.id)!);
          return { ...s, columns: list };
        });
    }
  };

  /** Every export is rendered by the Pentaho Reporting engine, with this run's prompt values (CWBA-88). */
  /** The report as shown (unsaved edits, current prompt values), for the engine: exports and print layout. */
  const run = useMemo(() => withExec({ ...spec, filters: [...spec.filters.map((f) => (validPromptValues[f.id] ? { ...f, values: validPromptValues[f.id] } : f)), ...fromUrl.extraFilters] }), [spec, validPromptValues, withExec, fromUrl]);
  const exportAs = (format: RenderFormat) => {
    exportReport(format, run, promptValues, safeName(spec.title)).catch((e) => toast((e as Error).message, 'error'));
  };

  const sel = spec.columns.find((c) => c.id === selected) ?? null;
  const prompts = promptFilters.filter((f) => f.prompt);
  const lc = q.toLowerCase();

  return (
    <div className="flex h-full flex-col">
      {embedded ? (
        <div className="flex items-center gap-2 border-b border-line bg-surface px-3 py-1">
          <input aria-label="Report title" className={cx(inputCls, '!w-80')} value={spec.title} onChange={(e) => { const title = e.target.value; set((s) => ({ ...s, title })); }} />
          {spec.source
            ? <Button size="sm" variant="ghost" onClick={() => setQueryDlg2(true)}><Code2 size={15} /> Query</Button>
            : <IconButton label="View query" onClick={() => setQueryDlg(true)}><Code2 size={17} /></IconButton>}
        </div>
      ) : <AppHeader kind="report" newItems={[{ label: 'Import Interactive Reports…', icon: <FileInput size={16} />, onSelect: () => setImportOpen(true) },
        ...(sources.data?.admin ? [{ label: 'Convert Quick reports…', icon: <FileInput size={16} />, onSelect: () => setMigrationOpen(true) }] : [])]} title={spec.title} onTitle={(t) => set((s) => ({ ...s, title: t }))} path={file.path} dirty={file.dirty} mode={mode} onMode={setMode} onOpen={() => setOpenDlg(true)} onSave={file.save} onSaveAs={() => (noNewXtable ? setPrptOpen(true) : file.setSaveAsOpen(true))}
        onSchedule={() => setScheduleOpen(true)}
        right={<>
          <Button size="sm" variant="ghost" disabled={!file.path} onClick={copyLink} title={file.path ? 'Copy a link to this report with the current prompt values' : 'Save the report first'}><Link2 size={15} /> Copy link</Button>
          <Button size="sm" variant={printLayout ? 'primary' : 'ghost'} aria-pressed={printLayout} disabled={!spec.columns.length} onClick={() => setPrintLayout((v) => !v)} title="Show the report paginated by the Pentaho Reporting engine"><FileText size={15} /> Print layout</Button>
          <Menu align="end" items={[...RENDER_FORMATS.map(({ format, label }) => ({ label, disabled: !spec.columns.length, onSelect: () => exportAs(format) })), { label: 'Save a copy for Report Designer (.prpt)…', disabled: !spec.columns.length, onSelect: () => setPrptOpen(true) }, { label: 'Open in Report Designer…', disabled: !spec.columns.length, onSelect: () => setDesignerOpen(true) }]} trigger={<Button size="sm" variant="ghost"><Download size={15} /> Export</Button>} />
        </>}
      >
        {edit && (
          <>
            <IconButton label="Undo" disabled={!file.doc.canUndo} onClick={file.doc.undo}><Undo2 size={17} /></IconButton>
            <IconButton label="Redo" disabled={!file.doc.canRedo} onClick={file.doc.redo}><Redo2 size={17} /></IconButton>
            <Divider vertical />
            {spec.queryHidden ? null : spec.source
              ? <Button size="sm" variant="ghost" onClick={() => setQueryDlg2(true)}><Code2 size={15} /> Query</Button>
              : <IconButton label="View query" onClick={() => setQueryDlg(true)}><Code2 size={17} /></IconButton>}
          </>
        )}
      </AppHeader>}

      <DndContext sensors={sensors} onDragStart={(e) => { const d = e.active.data.current as DragData; setDragLabel(d.kind === 'field' ? d.col.name : spec.columns.find((c) => c.id === d.id)?.caption ?? ''); }} onDragEnd={onDragEnd} onDragCancel={() => setDragLabel(null)}>
        <div className="flex min-h-0 flex-1">
          {edit && (
            <aside className="no-print flex w-64 shrink-0 flex-col border-r border-line bg-surface">
              <div className="flex gap-1 border-b border-line p-2" role="tablist">
                {(['data', 'format', 'general'] as const).map((t) => (
                  <button key={t} role="tab" aria-selected={tab === t} onClick={() => setTab(t)} className={cx('flex-1 rounded-md px-2 py-1 text-xs font-semibold capitalize', tab === t ? 'bg-accent-soft text-accent-strong' : 'text-ink-soft hover:bg-sunken')}>{t}</button>
                ))}
              </div>
              {tab === 'data' && (
                <div className="flex min-h-0 flex-1 flex-col">
                  <div className="p-2">
                    <div className="mb-1 truncate text-sm font-medium" title={spec.domain}>{model.name}</div>
                    <div className="relative">
                      <Search size={14} className="absolute left-2 top-2 text-ink-faint" />
                      <input className={cx(inputCls, 'pl-7')} placeholder="Find a field" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Find a field" />
                    </div>
                  </div>
                  <div className="px-2 pb-2">
                    <Button size="sm" variant="ghost" className="w-full justify-start" onClick={() => setCalcDlg({ existing: null })}><Calculator size={14} /> Add calculated column</Button>
                  </div>
                  <div className="min-h-0 flex-1 overflow-auto px-2 pb-2">
                    {model.categories.map((cat) => {
                      const items = cat.columns.filter((c) => !lc || c.name.toLowerCase().includes(lc) || cat.name.toLowerCase().includes(lc));
                      if (!items.length) return null;
                      return (
                        <div key={cat.id} className="mb-2">
                          <div className="px-1 py-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{cat.name}</div>
                          {items.map((c) => <FieldItem key={c.id} col={c} onAdd={() => addColumn(c)} menu={fieldMenu(c)} />)}
                        </div>
                      );
                    })}
                  </div>
                </div>
              )}
              {tab === 'format' && <FormatPanel col={sel} others={spec.columns} spec={spec} lines={result.lines} onPatch={(p) => sel && patchCol(sel.id, p)} />}
              {tab === 'general' && <GeneralPanel spec={spec} limited={limited} onChange={(o) => set((s) => ({ ...s, ...o }))} />}
            </aside>
          )}

          <main className="flex min-w-0 flex-1 flex-col">
            {back && !edit && (
              <nav aria-label="Back" className="no-print border-b border-line bg-surface px-4 py-1 text-xs">
                <a className="text-accent hover:underline" href={back.href}>← Back to {back.title}</a>
              </nav>
            )}
            {noNewXtable && (
              <div role="status" className="no-print border-b border-line bg-[#fdf3d8] px-4 py-1.5 text-xs text-[#7a5300]">{XTABLE_NOTE}</div>
            )}
            {addressNote && (
              <div role="status" className="no-print flex items-start gap-2 border-b border-line bg-sunken px-4 py-1.5 text-xs text-ink-soft">
                <span className="min-w-0 flex-1">{addressNote}</span>
                <button aria-label="Dismiss" className="text-ink-faint hover:text-ink" onClick={() => setAddressNote(null)}><X size={12} /></button>
              </div>
            )}
            {(prompts.length > 0 || (edit && spec.filters.length > 0)) && (
              <div className="no-print flex flex-wrap items-end gap-3 border-b border-line bg-surface px-4 py-2">
                {prompts.map((f) => (
                  <PromptControl key={f.id} spec={spec} filter={f} values={promptValues} value={promptValues[f.id] ?? f.values} error={promptErrors[f.id] ?? null}
                    onChange={(v) => {
                      // a cascading prompt's dependents start over when it changes
                      const reset = Object.fromEntries(dependents(f.id, spec.filters).map((id) => [id, [] as string[]]));
                      setPromptValues((p) => ({ ...p, ...reset, [f.id]: v }));
                      setPage(0);
                    }} />
                ))}
                {edit && spec.filters.filter((f) => !f.prompt).map((f) => (
                  <span key={f.id} className="inline-flex items-center gap-1 rounded-full border border-line bg-sunken px-2.5 py-1 text-xs">
                    <FilterIcon size={12} className="text-ink-soft" />
                    <button className="hover:text-accent" onClick={() => { const m = cols.get(f.column); if (m) setFilterDlg({ col: m, existing: f }); }}>{describeReportFilter(f)}</button>
                    <button aria-label="Remove filter" className="text-ink-faint hover:text-danger" onClick={() => set((s) => ({ ...s, filters: s.filters.filter((x) => x.id !== f.id) }))}><X size={12} /></button>
                  </span>
                ))}
                {edit && prompts.map((f) => (
                  <span key={`e${f.id}`} className="inline-flex items-center gap-1 text-xs text-ink-soft">
                    <button className="hover:text-accent" onClick={() => { const m = cols.get(f.column); if (m) setFilterDlg({ col: m, existing: f }); }}>Edit “{f.prompt?.label}”</button>
                    <button aria-label="Remove prompt" className="hover:text-danger" onClick={() => set((s) => ({ ...s, filters: s.filters.filter((x) => x.id !== f.id) }))}><X size={12} /></button>
                  </span>
                ))}
              </div>
            )}

            {/* The design view stays mounted under the print layout, so its selection and scroll survive the toggle. */}
            <div className="relative flex min-h-0 flex-1 flex-col">
            {printLayout && spec.columns.length > 0 && <PrintPreview run={run} params={promptValues} />}
            <div className="min-h-0 flex-1 overflow-auto p-4" inert={printLayout || undefined}>
              <div className="mx-auto max-w-[1100px] rounded-[14px] border border-line bg-surface p-6 shadow-sm">
                <div className="mb-1 flex items-baseline justify-between gap-4">
                  <h1 className="text-2xl font-semibold text-ink">{withValues(spec.title)}</h1>
                  <span className="shrink-0 text-xs text-ink-faint">{new Date().toLocaleString()}</span>
                </div>
                {spec.options.subtitle && <p className="mb-3 text-ink-soft">{withValues(spec.options.subtitle)}</p>}
                {edit && titleTokenError && <p role="alert" className="no-print mb-2 text-xs text-danger">{titleTokenError}</p>}
                {edit && !titleTokenError && (hasTokens(spec.title) || hasTokens(spec.options.subtitle)) && (
                  <p className="no-print mb-2 text-xs text-ink-faint">Title values: {'{prompt:…}'} shows a prompt’s values, {'{field:…}'} the first row’s value.</p>
                )}

                {edit && (
                  <div className="no-print mb-3 grid gap-2 sm:grid-cols-2">
                    <Drop id="groups" label="Group by" className="rounded-lg border border-dashed border-line p-2">
                      <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Groups</div>
                      <div className="flex flex-wrap gap-1">
                        {spec.groups.map((g, i) => (
                          <span key={g.id} className="chip chip-level h-7 text-xs">
                            {i + 1}. {g.caption}
                            <button className="text-ink-soft" title="Toggle sort" onClick={() => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, sort: x.sort === 'ASC' ? 'DESC' : 'ASC' } : x)) }))}>{g.sort === 'ASC' ? '↑' : '↓'}</button>
                            <button className={cx('text-[10px]', g.showSummary ? 'text-accent' : 'text-ink-faint')} title="Group totals" onClick={() => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, showSummary: !x.showSummary } : x)) }))}>Σ</button>
                            <GroupOptions spec={spec} group={g} onPatch={(p) => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, ...p } : x)) }))} />
                            <button aria-label={`Remove group ${g.caption}`} onClick={() => set((s) => {
                              // charts of this group go with it; charts of inner groups move up a level (CWBA-98)
                              const charts = s.charts?.filter((c) => c.group !== i).map((c) => (c.group > i ? { ...c, group: c.group - 1 } : c));
                              const subreports = s.subreports?.filter((x) => x.band === 'detail' || x.group !== i).map((x) => (x.band !== 'detail' && (x.group ?? 0) > i ? { ...x, group: (x.group ?? 0) - 1 } : x));
                              return { ...s, groups: s.groups.filter((x) => x.id !== g.id), charts: charts?.length ? charts : undefined, subreports: subreports?.length ? subreports : undefined };
                            })}><X size={12} /></button>
                          </span>
                        ))}
                        {!spec.groups.length && <span className="text-xs text-ink-faint">Drop a field to group rows</span>}
                      </div>
                    </Drop>
                    <Drop id="filters" label="Filters" className="rounded-lg border border-dashed border-line p-2">
                      <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Filters</div>
                      <span className="text-xs text-ink-faint">{spec.filters.length ? `${spec.filters.length} active (shown above)` : 'Drop a field to filter'}</span>
                    </Drop>
                  </div>
                )}

                <Drop id="columns" label="Columns" className="rounded-lg">
                  {!spec.columns.length ? (
                    <div className="rounded-lg border border-dashed border-line">
                      <Empty title="Drag fields here to add columns">Double-click a field to add it, then right-click a column header for sorting, totals and formatting.</Empty>
                    </div>
                  ) : result.error ? (
                    <ErrorBox error={result.error} />
                  ) : !result.data ? (
                    <div className="p-8"><Spinner label="Running report…" /></div>
                  ) : (
                    <>
                      {edit && (
                        <div className="no-print mb-1 flex gap-1 overflow-x-auto">
                          {spec.columns.map((c) => <ColumnTab key={c.id} c={c} selected={selected === c.id} onSelect={() => setSelected(c.id)} />)}
                        </div>
                      )}
                      {Object.keys(result.calcErrors).length > 0 && (
                        <div className="no-print mb-2 rounded-md border border-danger/40 bg-danger/5 p-2 text-xs" role="alert">
                          {Object.entries(result.calcErrors).map(([id, e]) => {
                            const c = spec.columns.find((x) => x.id === id);
                            return (
                              <div key={id}>
                                <button type="button" className="font-medium underline" onClick={() => c && setCalcDlg({ existing: c })}>{c?.caption ?? id}</button>: {e.message}
                                {e.column ? ` (position ${e.column})` : ''} — left out of exports until fixed.
                              </div>
                            );
                          })}
                        </div>
                      )}
                      {spec.options.layout === 'crosstab' && spec.crosstab ? (
                        <CrosstabTable spec={spec} data={result.data} />
                      ) : (
                      <ReportTable
                        spec={spec}
                        lines={result.lines}
                        page={page}
                        selected={edit ? selected : null}
                        onHeader={edit ? (c) => setSelected(c.id) : undefined}
                        onHeaderMenu={edit ? (c, e) => setMenu({ at: { x: e.clientX, y: e.clientY }, items: columnMenu(c) }) : undefined}
                      />
                      )}
                      {result.data.rows.length === 0 && <p className="p-6 text-center text-sm text-ink-soft">No rows match the current filters.</p>}
                    </>
                  )}
                </Drop>
              </div>
            </div>

            <footer className="no-print flex items-center justify-between border-t border-line bg-surface px-4 py-1.5 text-xs text-ink-soft" inert={printLayout || undefined}>
              <span>
                {result.data ? `${result.data.rows.length.toLocaleString()} rows${result.data.truncated ? ` (limited to ${spec.options.rowLimit.toLocaleString()})` : ''} · ${result.data.elapsedMs ?? 0} ms` : ''}
                {result.loading && <span className="ml-2 inline-block align-middle"><Spinner /></span>}
              </span>
              <span className="flex items-center gap-1">
                <IconButton label="Previous page" disabled={page === 0} onClick={() => setPage((p) => p - 1)}><ChevronLeft size={15} /></IconButton>
                Page {Math.min(page + 1, pages.length)} of {pages.length}
                <IconButton label="Next page" disabled={page >= pages.length - 1} onClick={() => setPage((p) => p + 1)}><ChevronRight size={15} /></IconButton>
              </span>
            </footer>
            </div>
          </main>
        </div>
        <DragOverlay dropAnimation={null}>{dragLabel && <div className="chip chip-measure shadow-lg">{dragLabel}</div>}</DragOverlay>
      </DndContext>

      <PointMenu at={menu?.at ?? null} items={menu?.items ?? []} onClose={() => setMenu(null)} />
      <ReportFilterDialog open={!!filterDlg} onClose={() => setFilterDlg(null)} domain={spec.domain} model={spec.model} column={filterDlg?.col ?? null} existing={filterDlg?.existing} asPrompt={filterDlg?.prompt} others={spec.filters} onSave={upsertFilter} />
      <Modal open={queryDlg} onOpenChange={setQueryDlg} title="Report query" description="The structured query sent to the server and the MQL constraints it produced." width={720} footer={<Button variant="primary" onClick={() => setQueryDlg(false)}>Close</Button>}>
        <pre className="overflow-auto rounded-md bg-sunken p-3 font-mono text-xs">{JSON.stringify(result.body, null, 2)}</pre>
        {result.data?.constraints?.length ? <pre className="mt-2 overflow-auto rounded-md bg-sunken p-3 font-mono text-xs">{result.data.constraints.join('\n')}</pre> : null}
      </Modal>
      <CalcDialog open={!!calcDlg} onClose={() => setCalcDlg(null)} spec={spec} model={cols} existing={calcDlg?.existing} onSave={upsertColumn} />
      {spec.source && <SourceDialog open={queryDlg2} onClose={() => setQueryDlg2(false)} source={spec.source} onSave={(source) => set((s) => ({ ...s, source }))} />}
      {!embedded && <>
      <PrptDialog open={prptOpen} onClose={() => setPrptOpen(false)} path={file.path} dirty={file.dirty} run={run} params={promptValues} />
      <OpenInDesignerDialog open={designerOpen} onClose={() => setDesignerOpen(false)} path={file.path} dirty={file.dirty} />
      <ScheduleDialog
        open={scheduleOpen}
        onClose={() => setScheduleOpen(false)}
        path={file.dirty ? null : file.path}
        title={spec.title}
        format={spec.options.scheduleFormat ?? 'pdf'}
        onFormat={(fmt) => set((s) => ({ ...s, options: { ...s.options, scheduleFormat: fmt } }))}
        formats={SCHEDULE_FORMATS}
        params={promptFilters
          .filter((f) => f.op !== 'IS_NULL' && f.op !== 'NOT_NULL')
          .map((f) => ({
            name: f.id,
            label: f.prompt?.label || f.caption,
            values: f.values.map((v) => ({ u: v, c: v })),
            op: f.op,
            allowAll: !f.prompt?.validation?.required,
            source: spec.source ? undefined : { type: 'meta' as const, domain: spec.domain, model: spec.model, column: f.column },
            // CWBA-103: the same controls, cascading, validation and formula default as the prompt bar
            control: f.prompt ? promptControl(f) : undefined,
            dependsOn: f.prompt?.dependsOn,
            defaultFormula: f.prompt?.defaultFormula,
            validate: f.prompt ? (vs: string[]) => validatePrompt(f, vs) : undefined,
          }))}
        alertFields={spec.columns.filter((c) => c.dataType === 'NUMERIC').map((c) => ({ key: c.column, label: c.caption }))}
      />
      <FileDialog open={openDlg} onOpenChange={setOpenDlg} mode="open" extensions={['xview', 'xtable', 'xboard']} title="Open" initialPath={file.path ?? undefined} onChoose={(p) => window.location.assign(studioUrl(null, p, 'edit'))} />
      <ImportDialog open={importOpen} onClose={() => setImportOpen(false)} />
      <MigrationDialog open={migrationOpen} onClose={() => setMigrationOpen(false)} />
      <FileDialog open={file.saveAsOpen && !noNewXtable} onOpenChange={file.setSaveAsOpen} mode="save" extensions={['xtable']} title="Save report as" initialPath={file.path ?? undefined} defaultName={file.path ? file.path.split('/').pop() : safeName(spec.title)} onChoose={(p) => { file.setSaveAsOpen(false); file.saveTo(p); }} />
      </>}
    </div>
  );
}

function ColumnTab({ c, selected, onSelect }: { c: ReportColumn; selected: boolean; onSelect: () => void }) {
  const drag = useDraggable({ id: `col:${c.id}`, data: { kind: 'column', id: c.id } satisfies DragData });
  const drop = useDroppable({ id: `before:${c.id}`, data: { target: `before:${c.id}` } });
  return (
    <div ref={drop.setNodeRef} className={cx('shrink-0', drop.isOver && 'border-l-2 border-accent')}>
      <button ref={drag.setNodeRef} {...drag.attributes} {...drag.listeners} onClick={onSelect} title="Drag to reorder" className={cx('cursor-grab rounded-md border px-2 py-0.5 text-[11px]', selected ? 'border-accent bg-accent-soft text-accent-strong' : 'border-line text-ink-soft hover:bg-sunken', drag.isDragging && 'opacity-40')}>
        ⠿ {c.caption}
      </button>
    </div>
  );
}

function PromptControl({ spec, filter, value, values, error, onChange }: { spec: ReportSpec; filter: ReportFilter; value: string[]; values: Record<string, string[]>; error: string | null; onChange: (v: string[]) => void }) {
  const control = promptControl(filter);
  const listed = ['dropdown', 'list', 'radio', 'buttons', 'checkbox'].includes(control);
  const where = cascadeWhere(filter, spec.filters, values);
  const vals = useQuery({
    queryKey: ['metaValues', spec.domain, spec.model, filter.column, '', JSON.stringify(where)],
    queryFn: () => metaApi.values(spec.domain, spec.model, filter.column, undefined, 500, where),
    enabled: listed,
    staleTime: 600_000,
  });
  const options = (vals.data?.values ?? []).map(String);
  const multi = control === 'list' || control === 'checkbox' || (control === 'buttons' && filter.prompt?.multi);
  const toggle = (v: string) => onChange(multi ? (value.includes(v) ? value.filter((x) => x !== v) : [...value, v]) : value[0] === v ? [] : [v]);
  const label = <span className="mb-1 block text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{filter.prompt?.label}</span>;
  const err = error ? <span className="mt-1 block text-[11px] text-danger" role="alert">{error}</span> : null;
  const box = cx(inputCls, error && 'border-danger');
  switch (control) {
    case 'date':
    case 'datetime':
      return (
        <label className="block">
          {label}
          <input className={cx(box, 'w-44')} type={control === 'datetime' ? 'datetime-local' : 'date'} aria-invalid={!!error} value={value[0] ?? ''}
            onChange={(e) => onChange(e.target.value ? [e.target.value, ...value.slice(1)] : [])} />
          {err}
        </label>
      );
    case 'textarea':
      return (
        <label className="block">
          {label}
          <textarea className={cx(box, 'h-16 w-56')} aria-invalid={!!error} value={value.join('\n')} placeholder="One value per line"
            onChange={(e) => onChange(e.target.value.split('\n').map((x) => x.trim()).filter(Boolean))} />
          {err}
        </label>
      );
    case 'radio':
    case 'checkbox':
      return (
        <fieldset>
          <legend>{label}</legend>
          <div className="flex max-w-md flex-wrap gap-x-3 gap-y-1 text-sm">
            {control === 'radio' && <label className="flex items-center gap-1"><input type="radio" checked={value.length === 0} onChange={() => onChange([])} />All</label>}
            {options.map((o) => (
              <label key={o} className="flex items-center gap-1">
                <input type={control} name={filter.id} checked={value.includes(o)} onChange={() => (control === 'radio' ? onChange([o]) : toggle(o))} />{o}
              </label>
            ))}
          </div>
          {err}
        </fieldset>
      );
    case 'buttons':
      return (
        <div>
          {label}
          <div className="flex max-w-lg flex-wrap gap-1" role="group" aria-label={filter.prompt?.label}>
            <button type="button" className={cx('chip h-7 text-xs', value.length === 0 && 'chip-level')} aria-pressed={value.length === 0} onClick={() => onChange([])}>All</button>
            {options.map((o) => (
              <button key={o} type="button" className={cx('chip h-7 text-xs', value.includes(o) && 'chip-level')} aria-pressed={value.includes(o)} onClick={() => toggle(o)}>{o}</button>
            ))}
          </div>
          {err}
        </div>
      );
    case 'list':
      return (
        <div>
          {label}
          <Menu
            items={[{ label: 'All', checked: value.length === 0, onSelect: () => onChange([]) }, { separator: true }, ...options.map((o) => ({ label: o, checked: value.includes(o), onSelect: () => toggle(o) }))]}
            trigger={<button className={cx(box, 'w-52 truncate text-left')}>{value.length ? value.join(', ') : 'All'}</button>}
          />
          {err}
        </div>
      );
    case 'dropdown':
      return (
        <label className="block">
          {label}
          <select className={cx(box, 'w-52')} value={value[0] ?? ''} onChange={(e) => onChange(e.target.value ? [e.target.value] : [])}>
            <option value="">All</option>
            {value[0] && !options.includes(value[0]) && <option value={value[0]}>{value[0]}</option>}
            {options.map((o) => <option key={o} value={o}>{o}</option>)}
          </select>
          {err}
        </label>
      );
    default:
      return (
        <label className="block">
          {label}
          <input className={cx(box, 'w-40')} aria-invalid={!!error} value={value[0] ?? ''} onChange={(e) => onChange(e.target.value ? [e.target.value, ...value.slice(1)] : [])} />
          {err}
        </label>
      );
  }
}

/** CWBA-97: how a group lays out across pages. */
function GroupOptions({ spec, group: g, onPatch }: { spec: ReportSpec; group: ReportGroup; onPatch: (p: Partial<ReportGroup>) => void }) {
  const on = !!(g.pageBreakBefore || g.keepTogether || g.repeatHeader || g.footerLabel || g.layout === 'column');
  return (
    <Pop trigger={<button className={cx(on ? 'text-accent' : 'text-ink-soft')} aria-label={`Layout options for ${g.caption}`} title="Layout options"><Settings2 size={12} /></button>}>
      <div className="w-64 space-y-2 p-3 text-sm">
        <div className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{g.caption}: layout</div>
        <Toggle label="Show as a column" checked={g.layout === 'column'} onChange={(v) => onPatch({ layout: v ? 'column' : undefined })} />
        {g.layout === 'column' && <Toggle label="Hide repeated values" checked={g.hideRepeated ?? true} onChange={(v) => onPatch({ hideRepeated: v })} />}
        <Toggle label="Start each on a new page" checked={!!g.pageBreakBefore} onChange={(v) => onPatch({ pageBreakBefore: v || undefined })} />
        <Toggle label="Keep together on one page" checked={!!g.keepTogether} onChange={(v) => onPatch({ keepTogether: v || undefined })} />
        {g.layout !== 'column' && <Toggle label="Repeat header on new pages" checked={!!g.repeatHeader} onChange={(v) => onPatch({ repeatHeader: v || undefined })} />}
        <LinkButton spec={spec} link={g.link} defaultField={g.column} onChange={(link) => onPatch({ link })} />
        <Field label="Total row label" hint="{value} is the group value">
          <input className={inputCls} placeholder="{value} total" value={g.footerLabel ?? ''} onChange={(e) => onPatch({ footerLabel: e.target.value || undefined })} />
        </Field>
        <p className="text-xs text-ink-faint">Page breaks also start a new sheet in Excel. Keep together and repeated headers show in Print layout and exports.</p>
      </div>
    </Pop>
  );
}

function FormatPanel({ col, onPatch, others, spec, lines }: { lines?: ReportLine[]; col: ReportColumn | null; onPatch: (p: Partial<ReportColumn>) => void; others?: ReportColumn[]; spec?: ReportSpec }) {
  if (!col) return <p className="p-4 text-sm text-ink-soft">Select a column header on the report to format it.</p>;
  const st = col.style ?? {};
  const style = (p: Partial<NonNullable<ReportColumn['style']>>) => onPatch({ style: { ...st, ...p } });
  return (
    <div className="overflow-auto p-3">
      <Field label="Header text"><input className={inputCls} value={col.caption} onChange={(e) => onPatch({ caption: e.target.value })} /></Field>
      <span className="mb-1 block text-xs font-medium uppercase tracking-wide text-ink-soft">Text</span>
      <div className="mb-3 flex flex-wrap gap-1">
        <IconButton label="Bold" active={!!st.bold} onClick={() => style({ bold: !st.bold })}><Bold size={15} /></IconButton>
        <IconButton label="Italic" active={!!st.italic} onClick={() => style({ italic: !st.italic })}><Italic size={15} /></IconButton>
        <Divider vertical />
        <IconButton label="Align left" active={st.align === 'left'} onClick={() => style({ align: 'left' })}><AlignLeft size={15} /></IconButton>
        <IconButton label="Center" active={st.align === 'center'} onClick={() => style({ align: 'center' })}><AlignCenter size={15} /></IconButton>
        <IconButton label="Align right" active={st.align === 'right'} onClick={() => style({ align: 'right' })}><AlignRight size={15} /></IconButton>
      </div>
      <div className="grid grid-cols-2 gap-2">
        <Field label="Text color"><input type="color" className="h-8 w-full rounded border border-line" value={st.color ?? '#1a1d3a'} onChange={(e) => style({ color: e.target.value })} /></Field>
        <Field label="Fill"><input type="color" className="h-8 w-full rounded border border-line" value={st.background ?? '#ffffff'} onChange={(e) => style({ background: e.target.value })} /></Field>
      </div>
      <Field label="Font size"><Select value={String(st.fontSize ?? 0)} onChange={(v) => style({ fontSize: Number(v) || undefined })} options={[{ value: '0', label: 'Template default' }, ...[11, 12, 13, 14, 16, 18].map((n) => ({ value: String(n), label: `${n}px` }))]} /></Field>
      <ColumnFormat col={col} onChange={(format) => onPatch({ format })} />
      {spec && <div className="mb-2"><LinkButton spec={spec} link={col.link} defaultField={col.column} onChange={(link) => onPatch({ link })} /></div>}
      <div className="mb-2"><Toggle label="Hide repeated values" checked={!!col.hideRepeated} onChange={(v) => onPatch({ hideRepeated: v || undefined })} /></div>
      {isNumeric(col.dataType) && (
        <Field label="Sparkline in total rows" hint="A small chart of the group's rows, e.g. monthly values per product">
          <Select value={col.sparkline?.type ?? ''} onChange={(v) => onPatch({ sparkline: v ? { ...col.sparkline, type: v as 'bar' | 'line' } : undefined })} options={[{ value: '', label: 'None (show the total)' }, { value: 'bar', label: 'Bars' }, { value: 'line', label: 'Line' }]} />
        </Field>
      )}
      {col.sparkline && others && (
        <Field label="One point per" hint="Rows next to each other with the same value add up (sort by it)">
          <Select value={col.sparkline.by ?? ''} onChange={(by) => onPatch({ sparkline: { ...col.sparkline!, by: by || undefined } })} options={[{ value: '', label: 'Row' }, ...others.filter((o) => o.column !== col.column).map((o) => ({ value: o.column, label: o.caption }))]} />
        </Field>
      )}
      {isNumeric(col.dataType) && spec && <ColumnRules key={col.id} col={col} spec={spec} lines={lines ?? []} onChange={(rules) => onPatch({ rules })} />}
      <Button size="sm" variant="ghost" onClick={() => onPatch({ style: undefined, format: undefined, rules: undefined })}>Reset formatting</Button>
    </div>
  );
}

function GeneralPanel({ spec, onChange, limited = false }: { spec: ReportSpec; onChange: (p: Partial<ReportSpec>) => void; limited?: boolean }) {
  const o = spec.options;
  const opt = (p: Partial<ReportSpec['options']>) => onChange({ options: { ...o, ...p } });
  const [insertInto, setInsertInto] = useState<'title' | 'subtitle'>('title');
  return (
    <div className="overflow-auto p-3">
      <Field label="Template"><Select value={o.template} onChange={(template) => opt({ template })} options={[{ value: 'clean', label: 'Clean' }, { value: 'banded', label: 'Banded' }, { value: 'compact', label: 'Compact' }, { value: 'corporate', label: 'Corporate' }]} /></Field>
      <Field label="Subtitle"><input className={inputCls} value={o.subtitle ?? ''} onChange={(e) => opt({ subtitle: e.target.value })} /></Field>
      {/* CWBA-176: run values in the title or subtitle, e.g. "Sales – {prompt:…}" */}
      {(tokenPrompts(spec).length > 0 || tokenFields(spec).length > 0) && (
        <Field label="Insert a value" hint="Prompt values and the first row’s fields, filled in each run (also in PDF, Excel and the .prpt)">
          <div className="grid grid-cols-2 gap-2">
            <Select aria-label="Insert into" value={insertInto} onChange={(v) => setInsertInto(v as 'title' | 'subtitle')} options={[{ value: 'title', label: 'Into the title' }, { value: 'subtitle', label: 'Into the subtitle' }]} />
            <Select aria-label="Value to insert" value="" onChange={(tok) => {
              if (!tok) return;
              if (insertInto === 'title') onChange({ title: `${spec.title}${spec.title.endsWith(' ') ? '' : ' '}${tok}` });
              else opt({ subtitle: `${o.subtitle ?? ''}${o.subtitle && !o.subtitle.endsWith(' ') ? ' ' : ''}${tok}` });
            }} options={[
              { value: '', label: 'Choose…' },
              ...tokenPrompts(spec).map((p) => ({ value: `{prompt:${p.id}}`, label: `Prompt: ${p.label}` })),
              ...tokenFields(spec).map((f) => ({ value: `{field:${f.id}}`, label: `Field: ${f.label}` })),
            ]} />
          </div>
        </Field>
      )}
      <div className="grid grid-cols-2 gap-2">
        <Field label="Rows per page"><Select value={String(o.pageSize)} onChange={(v) => opt({ pageSize: Number(v) })} options={[25, 50, 100, 250, 0].map((n) => ({ value: String(n), label: n ? String(n) : 'All' }))} /></Field>
        <Field label="Row limit"><Select value={String(o.rowLimit)} onChange={(v) => opt({ rowLimit: Number(v) })} options={[100, 500, 1000, 5000, 10000, 50000].map((n) => ({ value: String(n), label: n.toLocaleString() }))} /></Field>
      </div>
      <Toggle checked={o.distinct} onChange={(distinct) => opt({ distinct })} label="Remove duplicate rows" />
      <Toggle checked={o.showGrandTotal} onChange={(showGrandTotal) => opt({ showGrandTotal })} label="Grand total row" />
      <Toggle checked={o.showRowNumbers} onChange={(showRowNumbers) => opt({ showRowNumbers })} label="Row numbers" />
      <PageSetup page={o.page} onChange={(page) => opt({ page })} />
      <BandsSetup bands={o.bands} onChange={(bands) => opt({ bands })} />
      <div className="mt-2"><Toggle label="Show only total rows" checked={!!o.hideDetails} onChange={(v) => opt({ hideDetails: v || undefined })} /></div>
      {limited ? <p className="mt-3 text-xs text-ink-soft">{LIMITED}</p> : <>
        <LayoutEditor spec={spec} onChange={onChange} />
        <SubreportsEditor spec={spec} onChange={(subreports) => onChange({ subreports })} />
        <ChartsEditor spec={spec} onChange={(charts) => onChange({ charts })} />
      </>}
    </div>
  );
}
