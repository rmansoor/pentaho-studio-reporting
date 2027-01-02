/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
import { usefulDescription } from '@studio/common/lib/dataPicker';
import { safeName } from '@studio/common/lib/export';
import { ScheduleDialog } from '@studio/common/components/ScheduleDialog';
import { uid } from '@studio/common/lib/history';
import { studioUrl } from '@studio/common/lib/route';
import { useFileDocument } from '@studio/common/lib/useFile';
import type { MetaColumn, MetaModel, ModelRef, ReportColumn, ReportFilter, ReportGroup, ReportSource, ReportSpec, SummaryType } from '@studio/common/lib/types';
import { ReportFilterDialog } from './ReportFilterDialog';
import { BandsSetup } from './BandsSetup';
import { useCompanyBrandName } from './companyBrand';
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
import { columnOf, modelLabel, sourceModel } from './columns';
import { reportTexts as t } from '../i18n/report';
import { withYearFormats, yearColumns, yearKey } from './yearColumns';

export { sourceModel };

export function ReportApp({ path, mode }: { path: string | null; mode: 'edit' | 'view' }) {
  const file = useFileDocument<ReportSpec>('report', path);
  const spec = file.doc.value;
  const model = useQuery({ queryKey: ['metaModel', spec?.domain, spec?.model], queryFn: () => metaApi.model(spec!.domain, spec!.model), enabled: !!spec && !spec.source, staleTime: 600_000 });
  useEffect(() => setSourcePath(path), [path]);
  const address = useAddressPrompts(spec, !!spec && (!!spec.source || !!model.data));
  if (file.loading) return <Center><Spinner label={t('open.opening')} /></Center>;
  if (file.loadError) return <ErrorBox error={file.loadError} />;
  if (!spec) return <ModelPicker onPick={(m) => file.doc.replace(newReport(m.domain, m.model, m.name))} onSource={(source) => file.doc.replace({ ...newReport('', '', t('picker.queryTitle')), source })} openOnLoad={!path} />;
  // CWBA-104: a report on a query takes its fields from the query's columns
  if (spec.source) return address ? <Workspace file={file} spec={spec} model={sourceModel(spec.source)} initialMode={mode} address={address} /> : <Center><Spinner label={t('open.checkingAddress')} /></Center>;
  if (model.error) return <ErrorBox error={model.error} />;
  if (!model.data) return <Center><Spinner label={t('open.loadingModel')} /></Center>;
  if (!address) return <Center><Spinner label={t('open.checkingAddress')} /></Center>;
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
      <h1 className="text-2xl font-semibold text-ink">{t('picker.title')}</h1>
      <p className="mt-1 text-ink-soft">{t('picker.intro')}</p>
      {unavailable && <p role="alert" className="mt-2 text-sm text-[#7a5300]">{t('picker.unavailable', { model: wanted?.model, domain: wanted?.domain })}</p>}
      {sources.data && (sources.data.author || sources.data.admin) && (
        <div className="mt-3 flex gap-2">
          {sources.data.author && <Button size="sm" onClick={() => setQueryOpen(true)}>{t('picker.onQuery')}</Button>}
          {sources.data.admin && <Button size="sm" variant="ghost" onClick={() => setAdminOpen(true)}>{t('picker.sources')}</Button>}
        </div>
      )}
      <SourceDialog open={queryOpen} onClose={() => setQueryOpen(false)} source={null} onSave={onSource} />
      <SourcesAdminDialog open={adminOpen} onClose={() => setAdminOpen(false)} />
      <div className="mt-6 min-h-0 flex-1 overflow-auto">
        {models.isLoading && <Spinner label={t('picker.loading')} />}
        {models.error && <ErrorBox error={models.error} />}
        <div className="grid gap-2 sm:grid-cols-2">
          {models.data?.map((m) => (
            <ModelCard key={`${m.domain}/${m.model}`} model={m} onPick={() => onPick(m)} />
          ))}
        </div>
        {models.data?.length === 0 && <p className="text-ink-soft">{t('picker.none')}</p>}
      </div>
    </div>
  );
}

/**
 * A model to start from. An empty description stays empty: no domain file name or generated id in its place, and
 * the full description on hover when it is too long for one line (usability review D4, R4).
 */
export function ModelCard({ model: m, onPick }: { model: ModelRef; onPick: () => void }) {
  const description = usefulDescription(m.description, m.name, m.model, m.domain);
  return (
    <button onClick={onPick} title={description ? `${m.name}\n${description}` : m.name} className="flex items-start gap-3 rounded-xl border border-line bg-surface p-4 text-left shadow-sm transition hover:border-accent hover:shadow-md">
      <Database size={20} className="mt-0.5 shrink-0 text-ok" />
      <span className="min-w-0">
        <span className="block truncate font-medium text-ink">{m.name}</span>
        {description && <span className="block truncate text-xs text-ink-soft">{description}</span>}
      </span>
    </button>
  );
}

/** CWBA-386: on an .xtable once Quick reports are .prpt files. */
export const xtableNote = () => t('notes.xtable');

/** CWBA-383: what a layout edited by hand leaves to Designer. */
const limitedNote = () => t('notes.limited');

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
      <div ref={setNodeRef} {...attributes} {...listeners} role="button" onDoubleClick={onAdd} title={usefulDescription(col.description, col.name, col.id) ?? t('field.dragHint')} className="min-w-0 flex-1 cursor-grab truncate px-2 py-1 text-[13px]">
        <span className={cx('mr-1.5 inline-block w-4 text-center font-mono text-xs', isNumeric(col.dataType) ? 'text-accent' : col.dataType === 'DATE' ? 'text-[#b38600]' : 'text-ink-faint')}>
          {isNumeric(col.dataType) ? '#' : col.dataType === 'DATE' ? '◷' : 'A'}
        </span>
        {col.name}
      </div>
      <Menu items={menu} align="end" trigger={<button aria-label={t('field.actions', { name: col.name })} className="mr-1 rounded p-0.5 text-ink-faint opacity-0 hover:text-ink focus:opacity-100 group-hover:opacity-100"><MoreHorizontal size={14} /></button>} />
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
export function Workspace({ file, spec, model, initialMode, address, embedded = false, limited = false, fresh = !file.path }: { file: WorkspaceFile; fresh?: boolean; spec: ReportSpec; model: MetaModel; initialMode: 'edit' | 'view'; address: FromAddress; embedded?: boolean; limited?: boolean }) {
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
  // CWBA-827: Preview (view mode) shows the engine's pages, as the saved report's viewer does; the canvas is for editing
  const enginePages = (printLayout || !edit) && spec.columns.length > 0;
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
    navigator.clipboard?.writeText(url).then(() => toast(t('toolbar.linkCopied')), () => toast(t('toolbar.copyThis', { url })));
  };
  const result = useReportResult(spec, validPromptValues, fromUrl.extraFilters.length ? fromUrl.extraFilters : undefined, file.path);
  // CWBA-1276: a number column added here that holds years gets a format without a thousands separator, once, as soon
  // as its values are in (undo takes it off again). Columns a saved report had when it opened stay as they are.
  const seen = useRef<Set<string> | null>(null);
  seen.current ??= new Set(fresh ? [] : spec.columns.map(yearKey));
  // only rows of the current query tell (while one runs, the rows shown are the last query's)
  const settled = !result.loading && !result.error && !!result.data;
  const years = useMemo(
    () => (settled ? yearColumns(spec.columns, result.body?.columns, result.data?.rows, (field) => !!cols.get(field)?.mask) : null),
    [settled, spec.columns, result.body, result.data, cols],
  );
  useEffect(() => {
    if (!years) return;
    const queried = new Set(result.body?.columns.map((f) => f.column));
    const fresh = spec.columns.filter((c) => queried.has(c.column) && !seen.current!.has(yearKey(c)));
    fresh.forEach((c) => seen.current!.add(yearKey(c)));
    const added = fresh.filter((c) => years.has(c.id));
    if (added.length) set((s) => withYearFormats(s, new Set(added.map((c) => c.id))));
  }, [years, spec.columns, result.body, set]);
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
  const titleTokenError = badToken ? t('canvas.badToken', { token: badToken }) : null;
  const pages = useMemo(() => paginate(result.lines, spec.options.pageSize, spec.groups), [result.lines, spec.options.pageSize, spec.groups]);
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }));

  const toColumn = columnOf;
  /** In a layout edited by hand a new column or group has no place: Designer adds it. */
  const noPlace = () => toast(limitedNote(), 'error');
  const replaceField = (id: string, c: MetaColumn) => set((s) => ({ ...s, columns: s.columns.map((x) => (x.id === id ? { ...toColumn(c), id: x.id, style: x.style, rules: x.rules, sort: x.sort } : x)) }));
  const addColumn = (c: MetaColumn, at?: number) => (limited ? noPlace() : set((s) => { const list = [...s.columns]; list.splice(at ?? list.length, 0, toColumn(c)); return { ...s, columns: list }; }));
  const addGroup = (c: MetaColumn) => (limited ? noPlace() : set((s) => (s.groups.some((g) => g.column === c.id) ? s : { ...s, groups: [...s.groups, { id: uid('g'), column: c.id, category: c.category, caption: c.name, ...modelLabel, dataType: c.dataType, sort: 'ASC', showSummary: true }], columns: s.columns.filter((x) => x.column !== c.id) })));
  const patchCol = (id: string, p: Partial<ReportColumn>) => set((s) => ({ ...s, columns: s.columns.map((c) => (c.id === id ? { ...c, ...p } : c)) }));
  const moveCol = (id: string, d: -1 | 1) => (limited ? noPlace() : set((s) => { const i = s.columns.findIndex((c) => c.id === id); const j = i + d; if (j < 0 || j >= s.columns.length) return s; const list = [...s.columns]; [list[i], list[j]] = [list[j], list[i]]; return { ...s, columns: list }; }));
  const upsertFilter = (f: ReportFilter) => set((s) => ({ ...s, filters: s.filters.some((x) => x.id === f.id) ? s.filters.map((x) => (x.id === f.id ? f : x)) : [...s.filters, f] }));

  const fieldMenu = (c: MetaColumn): MenuItem[] => [
    ...(limited ? [] : [
      { label: t('menu.addColumn'), onSelect: () => addColumn(c) },
      { label: t('menu.groupBy'), onSelect: () => addGroup(c) },
    ]),
    // a query report filters through its query's parameters (CWBA-104)
    ...(spec.source ? [] : [
      { label: t('menu.filter'), onSelect: () => setFilterDlg({ col: c }) },
      { label: t('menu.addPrompt'), onSelect: () => setFilterDlg({ col: c, prompt: true }) },
    ]),
  ];
  const upsertColumn = (col: ReportColumn) => set((s) => ({ ...s, columns: s.columns.some((x) => x.id === col.id) ? s.columns.map((x) => (x.id === col.id ? col : x)) : [...s.columns, col] }));
  /** Another field in the column's place: its heading, look and rules stay. */
  const replaceWith = (c: ReportColumn): MenuItem => ({ label: t('menu.replaceWith'), children: model.categories.map((cat) => ({ label: cat.name, children: cat.columns.filter((x) => x.id !== c.column).map((x) => ({ label: x.name, onSelect: () => replaceField(c.id, x) })) })) });
  const columnMenu = (c: ReportColumn): MenuItem[] => {
    if (c.calc) {
      // Calculated columns: computed by the engine during the run, so they cannot be sorted, filtered or grouped.
      return [
        { label: t('menu.editCalc'), onSelect: () => setCalcDlg({ existing: c }) },
        { label: t('menu.summary'), children: (Object.keys(SUMMARY_LABEL) as SummaryType[]).filter((s) => isNumeric(c.dataType) || ['NONE', 'COUNT', 'COUNT_DISTINCT'].includes(s)).map((s) => ({ label: t(`summary.${s}`), checked: c.summary === s, onSelect: () => patchCol(c.id, { summary: s }) })) },
        { label: t('menu.format'), onSelect: () => { setSelected(c.id); setTab('format'); } },
        { separator: true },
        { label: t('menu.moveLeft'), onSelect: () => moveCol(c.id, -1) },
        { label: t('menu.moveRight'), onSelect: () => moveCol(c.id, 1) },
        { label: t('menu.remove'), danger: true, onSelect: () => set((s) => ({ ...s, columns: s.columns.filter((x) => x.id !== c.id) })) },
      ];
    }
    const meta = cols.get(c.column);
    const aggs = ['NONE', ...(meta?.aggregations.length ? meta.aggregations.filter((a) => a !== 'NONE') : isNumeric(c.dataType) ? ['SUM', 'AVERAGE', 'COUNT', 'MINIMUM', 'MAXIMUM'] : ['COUNT', 'COUNT_DISTINCT'])];
    return [
      { label: t('menu.sortAsc'), checked: c.sort === 'ASC', onSelect: () => patchCol(c.id, { sort: c.sort === 'ASC' ? null : 'ASC' }) },
      { label: t('menu.sortDesc'), checked: c.sort === 'DESC', onSelect: () => patchCol(c.id, { sort: c.sort === 'DESC' ? null : 'DESC' }) },
      { separator: true },
      // CWBA-511: a total that would add up averages, distinct counts, minimums or maximums is replaced, and not offered
      { label: t('menu.aggregation'), children: aggs.map((a) => ({ label: a in AGG_LABEL ? t(`agg.${a as SummaryType}`) : a, checked: c.aggregation === a, onSelect: () => patchCol(c.id, { aggregation: a, summary: summaryAllowed(a, c.summary) ? c.summary : defaultSummary({ ...meta, dataType: c.dataType, defaultAggregation: a } as MetaColumn) }) })) },
      { label: t('menu.summary'), children: (Object.keys(SUMMARY_LABEL) as SummaryType[]).filter((s) => (isNumeric(c.dataType) || ['NONE', 'COUNT', 'COUNT_DISTINCT'].includes(s)) && summaryAllowed(c.aggregation, s)).map((s) => ({ label: t(`summary.${s}`), checked: c.summary === s, onSelect: () => patchCol(c.id, { summary: s }) })) },
      { separator: true },
      { label: t('menu.filter'), disabled: !meta || !!spec.source, onSelect: () => meta && setFilterDlg({ col: meta }) },
      { label: t('menu.prompt'), disabled: !meta || !!spec.source, onSelect: () => meta && setFilterDlg({ col: meta, prompt: true }) },
      ...(limited ? [replaceWith(c)] : [{ label: t('menu.groupByThis'), disabled: !meta, onSelect: () => meta && addGroup(meta) }]),
      { label: t('menu.format'), onSelect: () => { setSelected(c.id); setTab('format'); } },
      { separator: true },
      ...(limited ? [] : [
        { label: t('menu.moveLeft'), onSelect: () => moveCol(c.id, -1) },
        { label: t('menu.moveRight'), onSelect: () => moveCol(c.id, 1) },
      ]),
      { label: t('menu.remove'), danger: true, onSelect: () => set((s) => ({ ...s, columns: s.columns.filter((x) => x.id !== c.id) })) },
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
    exportReport(format, run, promptValues, safeName(spec.title))
      .then((r) => { if (r.tooWide) toast(t('render.tooWide')); })
      .catch((e) => toast((e as Error).message, 'error'));
  };

  const sel = spec.columns.find((c) => c.id === selected) ?? null;
  const prompts = promptFilters.filter((f) => f.prompt);
  const lc = q.toLowerCase();

  return (
    <div className="flex h-full flex-col">
      {embedded ? (
        <div className="flex items-center gap-2 border-b border-line bg-surface px-3 py-1">
          <input aria-label={t('toolbar.reportTitle')} className={cx(inputCls, '!w-80')} value={spec.title} onChange={(e) => { const title = e.target.value; set((s) => ({ ...s, title })); }} />
          {spec.source
            ? <Button size="sm" variant="ghost" onClick={() => setQueryDlg2(true)}><Code2 size={15} /> {t('toolbar.query')}</Button>
            : <IconButton label={t('toolbar.viewQuery')} onClick={() => setQueryDlg(true)}><Code2 size={17} /></IconButton>}
        </div>
      ) : <AppHeader kind="report" newItems={[{ label: t('toolbar.importIr'), icon: <FileInput size={16} />, onSelect: () => setImportOpen(true) },
        ...(sources.data?.admin ? [{ label: t('toolbar.convertQuick'), icon: <FileInput size={16} />, onSelect: () => setMigrationOpen(true) }] : [])]} title={spec.title} onTitle={(title) => set((s) => ({ ...s, title }))} path={file.path} dirty={file.dirty} mode={mode} onMode={setMode} onOpen={() => setOpenDlg(true)} onSave={file.save} onSaveAs={() => (noNewXtable ? setPrptOpen(true) : file.setSaveAsOpen(true))}
        onSchedule={() => setScheduleOpen(true)}
        right={<>
          <Button size="sm" variant="ghost" disabled={!file.path} onClick={copyLink} title={file.path ? t('toolbar.copyLinkTitle') : t('toolbar.saveFirst')}><Link2 size={15} /> {t('toolbar.copyLink')}</Button>
          <Button size="sm" variant={printLayout ? 'primary' : 'ghost'} aria-pressed={printLayout} disabled={!spec.columns.length} onClick={() => setPrintLayout((v) => !v)} title={t('toolbar.printLayoutTitle')}><FileText size={15} /> {t('toolbar.printLayout')}</Button>
          <Menu align="end" items={[...RENDER_FORMATS.map(({ format, label }) => ({ label, disabled: !spec.columns.length, onSelect: () => exportAs(format) })), { label: t('toolbar.savePrpt'), disabled: !spec.columns.length, onSelect: () => setPrptOpen(true) }, { label: t('toolbar.openInDesigner'), disabled: !spec.columns.length, onSelect: () => setDesignerOpen(true) }]} trigger={<Button size="sm" variant="ghost"><Download size={15} /> {t('toolbar.export')}</Button>} />
        </>}
      >
        {edit && (
          <>
            <IconButton label={t('toolbar.undo')} disabled={!file.doc.canUndo} onClick={file.doc.undo}><Undo2 size={17} /></IconButton>
            <IconButton label={t('toolbar.redo')} disabled={!file.doc.canRedo} onClick={file.doc.redo}><Redo2 size={17} /></IconButton>
            <Divider vertical />
            {spec.queryHidden ? null : spec.source
              ? <Button size="sm" variant="ghost" onClick={() => setQueryDlg2(true)}><Code2 size={15} /> {t('toolbar.query')}</Button>
              : <IconButton label={t('toolbar.viewQuery')} onClick={() => setQueryDlg(true)}><Code2 size={17} /></IconButton>}
          </>
        )}
      </AppHeader>}

      <DndContext sensors={sensors} onDragStart={(e) => { const d = e.active.data.current as DragData; setDragLabel(d.kind === 'field' ? d.col.name : spec.columns.find((c) => c.id === d.id)?.caption ?? ''); }} onDragEnd={onDragEnd} onDragCancel={() => setDragLabel(null)}>
        <div className="flex min-h-0 flex-1">
          {edit && (
            <aside className="no-print flex w-64 shrink-0 flex-col border-r border-line bg-surface">
              <div className="flex gap-1 border-b border-line p-2" role="tablist">
                {(['data', 'format', 'general'] as const).map((k) => (
                  <button key={k} role="tab" aria-selected={tab === k} onClick={() => setTab(k)} className={cx('flex-1 rounded-md px-2 py-1 text-xs font-semibold', tab === k ? 'bg-accent-soft text-accent-strong' : 'text-ink-soft hover:bg-sunken')}>{t(`tabs.${k}`)}</button>
                ))}
              </div>
              {tab === 'data' && (
                <div className="flex min-h-0 flex-1 flex-col">
                  <div className="p-2">
                    <div className="mb-1 truncate text-sm font-medium" title={spec.domain}>{model.name}</div>
                    <div className="relative">
                      <Search size={14} className="absolute left-2 top-2 text-ink-faint" />
                      <input className={cx(inputCls, 'pl-7')} placeholder={t('field.find')} value={q} onChange={(e) => setQ(e.target.value)} aria-label={t('field.find')} />
                    </div>
                  </div>
                  <div className="px-2 pb-2">
                    <Button size="sm" variant="ghost" className="w-full justify-start" onClick={() => setCalcDlg({ existing: null })}><Calculator size={14} /> {t('field.addCalc')}</Button>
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
              <nav aria-label={t('canvas.back')} className="no-print border-b border-line bg-surface px-4 py-1 text-xs">
                <a className="text-accent hover:underline" href={back.href}>{t('canvas.backTo', { title: back.title })}</a>
              </nav>
            )}
            {noNewXtable && (
              <div role="status" className="no-print border-b border-line bg-[#fdf3d8] px-4 py-1.5 text-xs text-[#7a5300]">{xtableNote()}</div>
            )}
            {addressNote && (
              <div role="status" className="no-print flex items-start gap-2 border-b border-line bg-sunken px-4 py-1.5 text-xs text-ink-soft">
                <span className="min-w-0 flex-1">{addressNote}</span>
                <button aria-label={t('canvas.dismiss')} className="text-ink-faint hover:text-ink" onClick={() => setAddressNote(null)}><X size={12} /></button>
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
                    <button aria-label={t('canvas.removeFilter')} className="text-ink-faint hover:text-danger" onClick={() => set((s) => ({ ...s, filters: s.filters.filter((x) => x.id !== f.id) }))}><X size={12} /></button>
                  </span>
                ))}
                {edit && prompts.map((f) => (
                  <span key={`e${f.id}`} className="inline-flex items-center gap-1 text-xs text-ink-soft">
                    <button className="hover:text-accent" onClick={() => { const m = cols.get(f.column); if (m) setFilterDlg({ col: m, existing: f }); }}>{t('canvas.editPrompt', { label: f.prompt?.label })}</button>
                    <button aria-label={t('canvas.removePrompt')} className="hover:text-danger" onClick={() => set((s) => ({ ...s, filters: s.filters.filter((x) => x.id !== f.id) }))}><X size={12} /></button>
                  </span>
                ))}
              </div>
            )}

            {/* The design view stays mounted under the print layout, so its selection and scroll survive the toggle. */}
            <div className="relative flex min-h-0 flex-1 flex-col">
            {enginePages && <PrintPreview run={run} params={promptValues} />}
            <div className="min-h-0 flex-1 overflow-auto p-4" inert={enginePages || undefined}>
              <div className="mx-auto max-w-[1100px] rounded-[14px] border border-line bg-surface p-6 shadow-sm">
                <div className="mb-1 flex items-baseline justify-between gap-4">
                  <h1 className="text-2xl font-semibold text-ink">{withValues(spec.title)}</h1>
                  <span className="shrink-0 text-xs text-ink-faint">{new Date().toLocaleString()}</span>
                </div>
                {spec.options.subtitle && <p className="mb-3 text-ink-soft">{withValues(spec.options.subtitle)}</p>}
                {edit && titleTokenError && <p role="alert" className="no-print mb-2 text-xs text-danger">{titleTokenError}</p>}
                {edit && !titleTokenError && (hasTokens(spec.title) || hasTokens(spec.options.subtitle)) && (
                  <p className="no-print mb-2 text-xs text-ink-faint">{t('canvas.titleValues', { prompt: '{prompt:…}', field: '{field:…}' })}</p>
                )}

                {edit && (
                  <div className="no-print mb-3 grid gap-2 sm:grid-cols-2">
                    <Drop id="groups" label={t('canvas.groupBy')} className="rounded-lg border border-dashed border-line p-2">
                      <div className="mb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('canvas.groups')}</div>
                      <div className="flex flex-wrap gap-1">
                        {spec.groups.map((g, i) => (
                          <span key={g.id} className="chip chip-level h-7 text-xs">
                            {i + 1}. {g.caption}
                            <button className="text-ink-soft" aria-label={t(g.sort === 'ASC' ? 'canvas.sortedAsc' : 'canvas.sortedDesc', { name: g.caption })} title={t('canvas.toggleSort')} onClick={() => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, sort: x.sort === 'ASC' ? 'DESC' : 'ASC' } : x)) }))}>{g.sort === 'ASC' ? '↑' : '↓'}</button>
                            <button className={cx('text-xs', g.showSummary ? 'text-accent' : 'text-ink-faint')} aria-label={t('canvas.totalsFor', { name: g.caption })} aria-pressed={!!g.showSummary} title={t('canvas.groupTotals')} onClick={() => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, showSummary: !x.showSummary } : x)) }))}>Σ</button>
                            <GroupOptions spec={spec} group={g} onPatch={(p) => set((s) => ({ ...s, groups: s.groups.map((x) => (x.id === g.id ? { ...x, ...p } : x)) }))} />
                            <button aria-label={t('canvas.removeGroup', { name: g.caption })} onClick={() => set((s) => {
                              // charts of this group go with it; charts of inner groups move up a level (CWBA-98)
                              const charts = s.charts?.filter((c) => c.group !== i).map((c) => (c.group > i ? { ...c, group: c.group - 1 } : c));
                              const subreports = s.subreports?.filter((x) => x.band === 'detail' || x.group !== i).map((x) => (x.band !== 'detail' && (x.group ?? 0) > i ? { ...x, group: (x.group ?? 0) - 1 } : x));
                              return { ...s, groups: s.groups.filter((x) => x.id !== g.id), charts: charts?.length ? charts : undefined, subreports: subreports?.length ? subreports : undefined };
                            })}><X size={12} /></button>
                          </span>
                        ))}
                        {!spec.groups.length && <span className="text-xs text-ink-faint">{t('canvas.dropToGroup')}</span>}
                      </div>
                    </Drop>
                    <Drop id="filters" label={t('canvas.filters')} className="rounded-lg border border-dashed border-line p-2">
                      <div className="mb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('canvas.filters')}</div>
                      <span className="text-xs text-ink-faint">{spec.filters.length ? t('canvas.activeFilters', { count: spec.filters.length }) : t('canvas.dropToFilter')}</span>
                    </Drop>
                  </div>
                )}

                <Drop id="columns" label={t('canvas.columns')} className="rounded-lg">
                  {!spec.columns.length ? (
                    <div className="rounded-lg border border-dashed border-line">
                      <Empty title={t('canvas.emptyTitle')}>{t('canvas.emptyText')}</Empty>
                    </div>
                  ) : result.error ? (
                    <ErrorBox error={result.error} />
                  ) : !result.data ? (
                    <div className="p-8"><Spinner label={t('canvas.running')} /></div>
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
                                <button type="button" className="font-medium underline" onClick={() => c && setCalcDlg({ existing: c })}>{c?.caption ?? id}</button>{t('canvas.calcError', { message: e.message, position: e.column ? t('canvas.position', { column: String(e.column) }) : '' })}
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
                      {result.data.rows.length === 0 && <p className="p-6 text-center text-sm text-ink-soft">{t('canvas.noRows')}</p>}
                    </>
                  )}
                </Drop>
              </div>
            </div>

            <footer className="no-print flex items-center justify-between border-t border-line bg-surface px-4 py-1.5 text-xs text-ink-soft" inert={enginePages || undefined}>
              <span>
                {result.data ? `${result.data.truncated ? t('canvas.rowsLimited', { count: result.data.rows.length, limit: spec.options.rowLimit }) : t('canvas.rows', { count: result.data.rows.length })} · ${result.data.elapsedMs ?? 0} ms` : ''}
                {result.loading && <span className="ml-2 inline-block align-middle"><Spinner /></span>}
              </span>
              <span className="flex items-center gap-1">
                <IconButton label={t('canvas.previousPage')} disabled={page === 0} onClick={() => setPage((p) => p - 1)}><ChevronLeft size={15} /></IconButton>
                {t('canvas.page', { page: Math.min(page + 1, pages.length), pages: pages.length })}
                <IconButton label={t('canvas.nextPage')} disabled={page >= pages.length - 1} onClick={() => setPage((p) => p + 1)}><ChevronRight size={15} /></IconButton>
              </span>
            </footer>
            </div>
          </main>
        </div>
        <DragOverlay dropAnimation={null}>{dragLabel && <div className="chip chip-measure shadow-lg">{dragLabel}</div>}</DragOverlay>
      </DndContext>

      <PointMenu at={menu?.at ?? null} items={menu?.items ?? []} onClose={() => setMenu(null)} />
      <ReportFilterDialog open={!!filterDlg} onClose={() => setFilterDlg(null)} domain={spec.domain} model={spec.model} column={filterDlg?.col ?? null} existing={filterDlg?.existing} asPrompt={filterDlg?.prompt} others={spec.filters} onSave={upsertFilter} />
      <Modal open={queryDlg} onOpenChange={setQueryDlg} title={t('query.title')} description={t('query.description')} width={720} footer={<Button variant="primary" onClick={() => setQueryDlg(false)}>{t('query.close')}</Button>}>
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
      <FileDialog open={openDlg} onOpenChange={setOpenDlg} mode="open" extensions={['xview', 'xtable', 'xboard']} title={t('files.open')} initialPath={file.path ?? undefined} onChoose={(p) => window.location.assign(studioUrl(null, p, 'edit'))} />
      <ImportDialog open={importOpen} onClose={() => setImportOpen(false)} />
      <MigrationDialog open={migrationOpen} onClose={() => setMigrationOpen(false)} />
      <FileDialog open={file.saveAsOpen && !noNewXtable} onOpenChange={file.setSaveAsOpen} mode="save" extensions={['xtable']} title={t('files.saveAs')} initialPath={file.path ?? undefined} defaultName={file.path ? file.path.split('/').pop() : safeName(spec.title)} onChoose={(p) => { file.setSaveAsOpen(false); file.saveTo(p); }} />
      </>}
    </div>
  );
}

function ColumnTab({ c, selected, onSelect }: { c: ReportColumn; selected: boolean; onSelect: () => void }) {
  const drag = useDraggable({ id: `col:${c.id}`, data: { kind: 'column', id: c.id } satisfies DragData });
  const drop = useDroppable({ id: `before:${c.id}`, data: { target: `before:${c.id}` } });
  return (
    <div ref={drop.setNodeRef} className={cx('shrink-0', drop.isOver && 'border-l-2 border-accent')}>
      <button ref={drag.setNodeRef} {...drag.attributes} {...drag.listeners} onClick={onSelect} title={t('canvas.dragToReorder')} className={cx('cursor-grab rounded-md border px-2 py-0.5 text-xs', selected ? 'border-accent bg-accent-soft text-accent-strong' : 'border-line text-ink-soft hover:bg-sunken', drag.isDragging && 'opacity-40')}>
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
  const label = <span className="mb-1 block text-xs font-semibold uppercase tracking-wide text-ink-soft">{filter.prompt?.label}</span>;
  const err = error ? <span className="mt-1 block text-xs text-danger" role="alert">{error}</span> : null;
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
          <textarea className={cx(box, 'h-16 w-56')} aria-invalid={!!error} value={value.join('\n')} placeholder={t('prompt.onePerLine')}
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
            {control === 'radio' && <label className="flex items-center gap-1"><input type="radio" checked={value.length === 0} onChange={() => onChange([])} />{t('prompt.all')}</label>}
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
            <button type="button" className={cx('chip h-7 text-xs', value.length === 0 && 'chip-level')} aria-pressed={value.length === 0} onClick={() => onChange([])}>{t('prompt.all')}</button>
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
            items={[{ label: t('prompt.all'), checked: value.length === 0, onSelect: () => onChange([]) }, { separator: true }, ...options.map((o) => ({ label: o, checked: value.includes(o), onSelect: () => toggle(o) }))]}
            trigger={<button className={cx(box, 'w-52 truncate text-left')}>{value.length ? value.join(', ') : t('prompt.all')}</button>}
          />
          {err}
        </div>
      );
    case 'dropdown':
      return (
        <label className="block">
          {label}
          <select className={cx(box, 'w-52')} value={value[0] ?? ''} onChange={(e) => onChange(e.target.value ? [e.target.value] : [])}>
            <option value="">{t('prompt.all')}</option>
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
    <Pop trigger={<button className={cx(on ? 'text-accent' : 'text-ink-soft')} aria-label={t('group.options', { name: g.caption })} title={t('group.optionsTitle')}><Settings2 size={12} /></button>}>
      <div className="w-64 space-y-2 p-3 text-sm">
        <div className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('group.heading', { name: g.caption })}</div>
        <Toggle label={t('group.asColumn')} checked={g.layout === 'column'} onChange={(v) => onPatch({ layout: v ? 'column' : undefined })} />
        {g.layout === 'column' && <Toggle label={t('group.hideRepeated')} checked={g.hideRepeated ?? true} onChange={(v) => onPatch({ hideRepeated: v })} />}
        <Toggle label={t('group.newPage')} checked={!!g.pageBreakBefore} onChange={(v) => onPatch({ pageBreakBefore: v || undefined })} />
        <Toggle label={t('group.keepTogether')} checked={!!g.keepTogether} onChange={(v) => onPatch({ keepTogether: v || undefined })} />
        {g.layout !== 'column' && <Toggle label={t('group.repeatHeader')} checked={!!g.repeatHeader} onChange={(v) => onPatch({ repeatHeader: v || undefined })} />}
        <LinkButton spec={spec} link={g.link} defaultField={g.column} onChange={(link) => onPatch({ link })} />
        <Field label={t('group.totalLabel')} hint={t('group.totalLabelHint', { value: '{value}' })}>
          <input className={inputCls} placeholder={t('group.totalLabelPlaceholder', { value: '{value}' })} value={g.footerLabel ?? ''} onChange={(e) => onPatch({ footerLabel: e.target.value || undefined })} />
        </Field>
        <p className="text-xs text-ink-faint">{t('group.note')}</p>
      </div>
    </Pop>
  );
}

function FormatPanel({ col, onPatch, others, spec, lines }: { lines?: ReportLine[]; col: ReportColumn | null; onPatch: (p: Partial<ReportColumn>) => void; others?: ReportColumn[]; spec?: ReportSpec }) {
  if (!col) return <p className="p-4 text-sm text-ink-soft">{t('format.selectColumn')}</p>;
  const st = col.style ?? {};
  const style = (p: Partial<NonNullable<ReportColumn['style']>>) => onPatch({ style: { ...st, ...p } });
  return (
    <div className="overflow-auto p-3">
      <Field label={t('format.header')}><input className={inputCls} value={col.caption} onChange={(e) => onPatch({ caption: e.target.value, modelLabel: false } as Partial<ReportColumn>)} /></Field>
      <span className="mb-1 block text-xs font-medium text-ink-soft">{t('format.text')}</span>
      <div className="mb-3 flex flex-wrap gap-1">
        <IconButton label={t('format.bold')} active={!!st.bold} onClick={() => style({ bold: !st.bold })}><Bold size={15} /></IconButton>
        <IconButton label={t('format.italic')} active={!!st.italic} onClick={() => style({ italic: !st.italic })}><Italic size={15} /></IconButton>
        <Divider vertical />
        <IconButton label={t('format.alignLeft')} active={st.align === 'left'} onClick={() => style({ align: 'left' })}><AlignLeft size={15} /></IconButton>
        <IconButton label={t('format.center')} active={st.align === 'center'} onClick={() => style({ align: 'center' })}><AlignCenter size={15} /></IconButton>
        <IconButton label={t('format.alignRight')} active={st.align === 'right'} onClick={() => style({ align: 'right' })}><AlignRight size={15} /></IconButton>
      </div>
      <div className="grid grid-cols-2 gap-2">
        <Field label={t('format.textColor')}><input type="color" className="h-8 w-full rounded border border-line" value={st.color ?? '#1a1d3a'} onChange={(e) => style({ color: e.target.value })} /></Field>
        <Field label={t('format.fill')}><input type="color" className="h-8 w-full rounded border border-line" value={st.background ?? '#ffffff'} onChange={(e) => style({ background: e.target.value })} /></Field>
      </div>
      <Field label={t('format.fontSize')}><Select value={String(st.fontSize ?? 0)} onChange={(v) => style({ fontSize: Number(v) || undefined })} options={[{ value: '0', label: t('format.templateDefault') }, ...[11, 12, 13, 14, 16, 18].map((n) => ({ value: String(n), label: `${n}px` }))]} /></Field>
      <ColumnFormat col={col} onChange={(format) => onPatch({ format })} />
      {spec && <div className="mb-2"><LinkButton spec={spec} link={col.link} defaultField={col.column} onChange={(link) => onPatch({ link })} /></div>}
      <div className="mb-2"><Toggle label={t('format.hideRepeated')} checked={!!col.hideRepeated} onChange={(v) => onPatch({ hideRepeated: v || undefined })} /></div>
      {isNumeric(col.dataType) && (
        <Field label={t('format.sparkline')} hint={t('format.sparklineHint')}>
          <Select value={col.sparkline?.type ?? ''} onChange={(v) => onPatch({ sparkline: v ? { ...col.sparkline, type: v as 'bar' | 'line' } : undefined })} options={[{ value: '', label: t('format.sparklineNone') }, { value: 'bar', label: t('format.bars') }, { value: 'line', label: t('format.line') }]} />
        </Field>
      )}
      {col.sparkline && others && (
        <Field label={t('format.pointPer')} hint={t('format.pointPerHint')}>
          <Select value={col.sparkline.by ?? ''} onChange={(by) => onPatch({ sparkline: { ...col.sparkline!, by: by || undefined } })} options={[{ value: '', label: t('format.row') }, ...others.filter((o) => o.column !== col.column).map((o) => ({ value: o.column, label: o.caption }))]} />
        </Field>
      )}
      {isNumeric(col.dataType) && spec && <ColumnRules key={col.id} col={col} spec={spec} lines={lines ?? []} onChange={(rules) => onPatch({ rules })} />}
      <Button size="sm" variant="ghost" onClick={() => onPatch({ style: undefined, format: undefined, rules: undefined })}>{t('format.reset')}</Button>
    </div>
  );
}

function GeneralPanel({ spec, onChange, limited = false }: { spec: ReportSpec; onChange: (p: Partial<ReportSpec>) => void; limited?: boolean }) {
  const o = spec.options;
  const opt = (p: Partial<ReportSpec['options']>) => onChange({ options: { ...o, ...p } });
  const [insertInto, setInsertInto] = useState<'title' | 'subtitle'>('title');
  const company = useCompanyBrandName();
  return (
    <div className="overflow-auto p-3">
      <Field label={t('general.template')}><Select value={o.template} onChange={(template) => opt({ template })} options={(['clean', 'banded', 'compact', 'corporate'] as const).map((value) => ({ value, label: t(`general.templates.${value}`) }))} /></Field>
      <Field label={t('general.subtitle')}><input className={inputCls} value={o.subtitle ?? ''} onChange={(e) => opt({ subtitle: e.target.value })} /></Field>
      {/* CWBA-176: run values in the title or subtitle, e.g. "Sales – {prompt:…}" */}
      {(tokenPrompts(spec).length > 0 || tokenFields(spec).length > 0) && (
        <Field label={t('general.insertValue')} hint={t('general.insertHint')}>
          <div className="grid grid-cols-2 gap-2">
            <Select aria-label={t('general.insertInto')} value={insertInto} onChange={(v) => setInsertInto(v as 'title' | 'subtitle')} options={[{ value: 'title', label: t('general.intoTitle') }, { value: 'subtitle', label: t('general.intoSubtitle') }]} />
            <Select aria-label={t('general.valueToInsert')} value="" onChange={(tok) => {
              if (!tok) return;
              if (insertInto === 'title') onChange({ title: `${spec.title}${spec.title.endsWith(' ') ? '' : ' '}${tok}` });
              else opt({ subtitle: `${o.subtitle ?? ''}${o.subtitle && !o.subtitle.endsWith(' ') ? ' ' : ''}${tok}` });
            }} options={[
              { value: '', label: t('general.choose') },
              ...tokenPrompts(spec).map((p) => ({ value: `{prompt:${p.id}}`, label: t('general.promptValue', { label: p.label }) })),
              ...tokenFields(spec).map((f) => ({ value: `{field:${f.id}}`, label: t('general.fieldValue', { label: f.label }) })),
            ]} />
          </div>
        </Field>
      )}
      <div className="grid grid-cols-2 gap-2">
        <Field label={t('general.rowsPerPage')}><Select value={String(o.pageSize)} onChange={(v) => opt({ pageSize: Number(v) })} options={[25, 50, 100, 250, 0].map((n) => ({ value: String(n), label: n ? String(n) : t('general.all') }))} /></Field>
        <Field label={t('general.rowLimit')}><Select value={String(o.rowLimit)} onChange={(v) => opt({ rowLimit: Number(v) })} options={[100, 500, 1000, 5000, 10000, 50000].map((n) => ({ value: String(n), label: n.toLocaleString() }))} /></Field>
      </div>
      <Toggle checked={o.distinct} onChange={(distinct) => opt({ distinct })} label={t('general.distinct')} />
      <Toggle checked={o.showGrandTotal} onChange={(showGrandTotal) => opt({ showGrandTotal })} label={t('general.grandTotal')} />
      <Toggle checked={o.showRowNumbers} onChange={(showRowNumbers) => opt({ showRowNumbers })} label={t('general.rowNumbers')} />
      <PageSetup page={o.page} onChange={(page) => opt({ page })} />
      <BandsSetup bands={o.bands} company={company} onChange={(bands) => opt({ bands })} />
      <div className="mt-2"><Toggle label={t('general.onlyTotals')} checked={!!o.hideDetails} onChange={(v) => opt({ hideDetails: v || undefined })} /></div>
      {limited ? <p className="mt-3 text-xs text-ink-soft">{limitedNote()}</p> : <>
        <LayoutEditor spec={spec} onChange={onChange} />
        <SubreportsEditor spec={spec} onChange={(subreports) => onChange({ subreports })} />
        <ChartsEditor spec={spec} onChange={(charts) => onChange({ charts })} />
      </>}
    </div>
  );
}
