/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery, useQueryClient } from '@tanstack/react-query';
import { BookmarkPlus, Eye, FilePlus2, FileText, FolderOpen, Languages, Link2, Lock, MoreHorizontal, Paintbrush, Paperclip, Redo2, Save, Settings2, Sparkles, Trash2, Undo2, WandSparkles, X } from 'lucide-react';
import { Activity, Suspense, lazy, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, ErrorBox, Menu, Modal, PointMenu, Spinner, cx, toast } from '@studio/common/components/ui';
import { useCanCreateContent } from '@studio/common/lib/permissions';
import { commonTexts } from '@studio/common/i18n/common';
import { ApiError } from '@studio/common/lib/api';
import { BAND_LABEL, designerApi, designerUrl, downloadUrl, fieldsApi, metadataApi, openFromUrl, readOnlyParts, type DataSource, type DesignerDocument, type DesignerElement, type DocValue, type ElementTypeInfo } from './designerApi';
import { CONTAINERS, History, OpError, inCrosstab, lockedBy, type Op } from './ops';
import { BandCanvas, type CanvasApi } from './BandCanvas';
import { StructurePanel, label } from './StructurePanel';
import { PropertySheet } from './PropertySheet';
import { ChartEditor } from './ChartEditor';
import { CHART } from './charts';
import { CROSSTAB, crosstabBand, fixedInCrosstab } from './crosstab';
import { CrosstabCanvas } from './CrosstabCanvas';
import { CrosstabEditor } from './CrosstabEditor';
import { useAddChart } from './useAddChart';
import { ReportPreview } from './ReportPreview';
import { ArrangeMenu } from './ArrangeMenu';
import { EditMenu, useClipboard } from './EditMenu';
import { copyable } from './clipboard';
import { useCanvasSettings } from './canvasSettings';
import { ViewSettings } from './ViewSettings';
import { ReportPropertiesDialog } from './ReportPropertiesDialog';
import { ResourcesDialog } from './ResourcesDialog';
import { TextsDialog } from './TextsDialog';
import { StylesDialog } from './StylesDialog';
import { allRules, classNames, type Ruled } from './styles';
import { bundlesOf } from './texts';
import { imageFiles } from './resources';
import { SaveTemplateDialog } from './SaveTemplateDialog';
import { WizardDialog } from './WizardDialog';
import { ImageDialog, Palette, typeLabel } from './Palette';
import { insertOp, insertTarget, needsImage, paletteElement, paletteOf } from './paletteModel';
import { fieldDropOps } from './fieldsModel';
import { QuickFunctionDialog } from './QuickFunctionDialog';
import { ExportMenu } from './ExportMenu';
import { LinkDialog } from './LinkDialog';
import { linkOf } from './links';
import { DataDialog, EditedBanner, HandEditBanner, LimitedBanner, LostDialog, ModeSwitch, QuickReadOnlyBanner, RebuildDialog } from './ModeSwitch';
import { quickTexts } from '../i18n/quick';
import { dataChanged, hasQuick, reasonText, startMode, type EditorMode } from './quickMode';
import type { QuickAnswer, QuickEdit } from './quickChanges';
import { changesData, dataKey, described, editedHere, handEdit, layoutKey, quickNow } from './dataChange';
import { quickApi } from './quickApi';
import { setOpenQuick } from './quickState';
import { useQuickChanges } from './useQuickChanges';
import { NewReportDialog } from './NewReportDialog';
import { modelFromAddress } from '../report/newOnModel';
import { START_MODEL, START_NS, isStarterTable } from './dataSources';
import { numericField } from './quickFunctions';
import { SavedIds } from './savedIds';
import { pathTo, subReportLabel, viewOf } from './subreports';
import { designerTexts as t } from '../i18n/designer';
import { elementsTexts } from '../i18n/elements';
import { assistantTexts } from '../i18n/assistant';
import { AssistantQuickDialog, AssistantSettingsDialog, useAssistantStatus } from './ReportAssistant';
import { SaveStateContext } from './saveState';

/** The server's answer when a draft's first Save names a file that is there (DesignerResource save-as, CWBA-856). */
const ALREADY_THERE = /already there/i;
import { currentLanguage } from '@studio/common/lib/i18n';

const QuickEditor = lazy(() => import('./QuickEditor'));

/** A blank canvas made on a model (New › Report): its data source, added as the new report's first edit. */
const startData = new Map<string, { source: DataSource; model: string }>();

/**
 * The web Report Designer's shell (RD-0.4, CWBA-226): open .prpt reports in tabs, create a new one, and see each
 * report's structure and bands. Editing arrives with the canvas (RD-1) and the property sheet (RD-2); the shell
 * already reads every report through the designer's document API (RD-0.1), so what it shows is what will be edited.
 */
export function DesignerApp() {
  const initial = useMemo(() => openFromUrl(window.location.search), []);
  const [paths, setPaths] = useState<string[]>(initial.paths);
  const [active, setActive] = useState<string | null>(initial.active);
  const [openDlg, setOpenDlg] = useState(false);
  const [newDlg, setNewDlg] = useState(false);
  // New › Report in the Helix menu opens the designer with ?new (CWBA-383): the chooser when Quick reports can be
  // .prpt files, else the welcome page as before
  const [askNew] = useState(() => new URLSearchParams(window.location.search).has('new'));
  const [wantedModel] = useState(() => (askNew ? modelFromAddress(window.location.search, '') : null));
  const quickOn = useQuery({ queryKey: ['quickEnabled'], queryFn: () => quickApi.enabled().then((r) => r.enabled, () => false), enabled: askNew, staleTime: Infinity });
  const [askedNew, setAskedNew] = useState(false);
  if (askNew && !askedNew && quickOn.data !== undefined) {
    setAskedNew(true);
    if (quickOn.data) setNewDlg(true);
  }

  // the address follows the open tabs (no history entries), so reload and bookmarks reopen them
  useEffect(() => {
    window.history.replaceState(window.history.state, '', designerUrl(paths, active ?? undefined));
  }, [paths, active]);

  const open = (p: string) => {
    setPaths((ps) => (ps.includes(p) ? ps : [...ps, p]));
    setActive(p);
  };
  // each open report stays mounted behind the others, with its changes; here only which ones have any
  const [changed, setUnsaved] = useState<string[]>([]);
  const unsaved = useMemo(() => changed.filter((p) => paths.includes(p)), [changed, paths]);
  const onDirty = useCallback((p: string, dirty: boolean) => setUnsaved((l) => (l.includes(p) === dirty ? l : dirty ? [...l, p] : l.filter((x) => x !== p))), []);
  /** A report with unsaved changes whose tab was closed: ask first. */
  const [closing, setClosing] = useState<string | null>(null);
  // leaving with unsaved changes asks first, whichever report is in front
  useEffect(() => {
    if (!unsaved.length) return;
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ''; };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [unsaved]);
  // CWBA-832: a draft's first Save: its tab now opens the saved file, in the same place among the tabs
  const savedAs = useCallback((from: string, to: string) => {
    setUnsaved((l) => l.filter((x) => x !== from));
    setPaths((ps) => {
      const at = ps.indexOf(from);
      const rest = ps.filter((x) => x !== to);
      return at < 0 ? rest : rest.map((x) => (x === from ? to : x));
    });
    setActive((a) => (a === from ? to : a));
  }, []);
  const close = (p: string) => {
    setClosing(null);
    onDirty(p, false);
    const rest = paths.filter((x) => x !== p);
    setPaths(rest);
    if (active === p) setActive(rest[Math.max(0, paths.indexOf(p) - 1)] ?? null);
  };

  return (
    <div className="flex h-full flex-col">
      <header className="flex h-12 shrink-0 items-center gap-2 border-b border-line bg-surface px-3">
        <span className="flex h-7 w-7 items-center justify-center rounded-md bg-accent text-accent-ink" aria-hidden="true"><FileText size={15} /></span>
        <span className="mr-2 text-sm font-semibold">{t('app.title')}</span>
        <div role="tablist" aria-label={t('app.openReports')} className="flex min-w-0 flex-1 items-end gap-1 self-stretch overflow-x-auto">
          {paths.map((p) => (
            <div key={p} className={cx('group flex h-full items-center gap-1 border-b-2 px-2 text-sm', p === active ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
              <button role="tab" aria-selected={p === active} title={unsaved.includes(p) ? t('app.unsavedTitle', { path: p }) : p} className="flex max-w-48 items-center gap-1" onClick={() => setActive(p)}>
                <span className="truncate">{fileName(p)}</span>{unsaved.includes(p) && <span role="img" aria-label={t('app.unsavedChanges')} className="h-1.5 w-1.5 shrink-0 rounded-full bg-accent" />}
              </button>
              <button aria-label={t('app.closeTab', { name: fileName(p) })} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => (unsaved.includes(p) ? setClosing(p) : close(p))}><X size={13} /></button>
            </div>
          ))}
        </div>
        <Button size="sm" variant="ghost" onClick={() => setNewDlg(true)}><FilePlus2 size={15} /> {t('app.new')}</Button>
        <Button size="sm" variant="ghost" onClick={() => setOpenDlg(true)}><FolderOpen size={15} /> {t('app.open')}</Button>
      </header>
      {paths.map((p) => <Activity key={p} mode={p === active ? 'visible' : 'hidden'}><DocumentView path={p} onDirty={onDirty} onSavedAs={savedAs} /></Activity>)}
      {!active && <Welcome onNew={() => setNewDlg(true)} onOpen={() => setOpenDlg(true)} />}
      <Modal open={!!closing} onOpenChange={(o) => { if (!o) setClosing(null); }} title={t('closeDialog.title')} width={420}
        description={closing ? t('closeDialog.description', { name: fileName(closing) }) : undefined}
        footer={<><Button variant="ghost" onClick={() => setClosing(null)}>{t('closeDialog.keepOpen')}</Button><Button onClick={() => closing && close(closing)}>{t('closeDialog.close')}</Button></>}>
        <p className="text-sm text-ink-soft">{t('closeDialog.text')}</p>
      </Modal>
      <FileDialog open={openDlg} onOpenChange={setOpenDlg} mode="open" extensions={['prpt']} title={t('app.openDialog')} onChoose={(p) => { setOpenDlg(false); open(p); }} />
      <NewReportDialog open={newDlg} wanted={wantedModel} onClose={() => setNewDlg(false)} onCreated={(p, data) => { if (data) startData.set(p, data); open(p); }} />
    </div>
  );
}

const fileName = (p: string) => (isDraftPath(p) ? t('app.unsavedReport') : p.split('/').pop()!.replace(/\.prpt$/i, ''));
/** CWBA-832: an unsaved draft's place, /home/<user>/.drafts/<uuid>.prpt; its tab is named for what it is. */
const isDraftPath = (p: string) => /^\/home\/[^/]+\/\.drafts\/[0-9a-f-]{36}\.prpt$/.test(p);
/** A report's title as a file name: without the characters a repository name can't have. */
const safeFileName = (title: string) => title.replace(/[\\/:*?"<>|\t\n\r]+/g, ' ').trim().slice(0, 120);

function Welcome({ onNew, onOpen }: { onNew: () => void; onOpen: () => void }) {
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-3 text-center">
      <h1 className="text-xl font-semibold">{t('welcome.title')}</h1>
      <p className="max-w-md text-sm text-ink-soft">{t('welcome.text')}</p>
      <div className="flex gap-2">
        <Button onClick={onNew}><FilePlus2 size={15} /> {t('welcome.newReport')}</Button>
        <Button variant="ghost" onClick={onOpen}><FolderOpen size={15} /> {t('welcome.open')}</Button>
      </div>
    </div>
  );
}

function DocumentView({ path, onDirty, onSavedAs }: { path: string; onDirty: (path: string, dirty: boolean) => void; onSavedAs?: (from: string, to: string) => void }) {
  const doc = useQuery({ queryKey: ['designerDocument', path], queryFn: () => designerApi.document(path), staleTime: Infinity, gcTime: 0 });
  // read once: while the tab is behind another, the query may drop its data, and reading again must not replace the editor
  const [opened, setOpened] = useState<DesignerDocument | null>(null);
  if (!opened && doc.data) setOpened(doc.data);
  // RD-12.2: the wizard saved a new report: it opens again from the file
  const reopen = async () => {
    const r = await doc.refetch();
    if (r.data) setOpened(r.data);
  };
  if (opened) return <Editor key={`${opened.fileVersion}:${opened.lastModified}`} initial={opened} onDirty={onDirty} onReplaced={() => void reopen()} onSavedAs={onSavedAs} />;
  if (doc.error) return <div className="p-6"><ErrorBox error={doc.error} /></div>;
  return <div className="flex flex-1 items-center justify-center"><Spinner label={t('app.opening')} /></div>;
}

/** One open report: its edit history (RD-0.5), save, and the views over the document. */
function Editor({ initial, onDirty, onReplaced, onSavedAs }: {
  initial: DesignerDocument; onDirty: (path: string, dirty: boolean) => void; onReplaced?: () => void;
  /** CWBA-832: an unsaved draft was saved where the author chose: the tab now shows that file. */
  onSavedAs?: (from: string, to: string) => void;
}) {
  const history = useRef(new History(described(initial, initial.quick)));
  const [d, setD] = useState(history.current.doc);
  /** RD-6.1: the sub-report open in its own tab, if any; `v` is what the canvas and panels show. */
  const [focus, setFocus] = useState<string | null>(null);
  const v = useMemo(() => viewOf(d, focus), [d, focus]);
  // RD-1.4: several elements can be selected; the last one selected is the one the details panel shows
  const [selection, setSelection] = useState<string[]>(['r']);
  const selected = selection[selection.length - 1] ?? 'r';
  const setSelected = useCallback((id: string) => setSelection([id]), []);
  const [zoom, setZoom] = useState(1);
  const [saving, setSaving] = useState(false);
  /** CWBA-832: the first Save of a draft asks for a name and a folder. */
  const [naming, setNaming] = useState(false);
  // CWBA-856: the place chosen for a draft's first Save, when a file of that name is there; replaced only after asking
  const [replacing, setReplacing] = useState<string | null>(null);
  const [savePlace, setSavePlace] = useState<string | undefined>();
  /** RD-2.6: the Report properties dialog. */
  const [reportProps, setReportProps] = useState(false);
  /** RD-10.2: the report's files. */
  const [filesOpen, setFilesOpen] = useState(false);
  /** RD-10.3: the report's texts per language. */
  const [textsOpen, setTextsOpen] = useState(false);
  /** RD-10.1: the stylesheet editor, and the styles rules give elements (from the canvas's layout). */
  const [stylesOpen, setStylesOpen] = useState(false);
  const [ruled, setRuled] = useState<Ruled | undefined>(undefined);
  /** RD-12.1: Save as template. */
  const [asTemplate, setAsTemplate] = useState(false);
  // CWBA-1007: the report assistant, in Quick; its settings for administrators, in More
  const assistant = useAssistantStatus();
  const [assisting, setAssisting] = useState(false);
  const [assistantSettings, setAssistantSettings] = useState(false);
  /** RD-12.2: the report wizard. */
  const [wizard, setWizard] = useState(false);
  /** RD-7.1: the preview of the unsaved document, under the canvas or instead of it. */
  const [preview, setPreview] = useState<'off' | 'split' | 'full'>('off');
  /** RD-8.1: the chart open in the chart dialog. */
  const [charting, setCharting] = useState<string | null>(null);
  /** RD-12.3: the canvas's elements drawn over another, for the Checks tab. */
  const [overlaps, setOverlaps] = useState<Set<string>>(() => new Set());
  /** RD-9.1: the crosstab open in its dialog: one in the report, or a new one for a band. */
  const [crosstab, setCrosstab] = useState<{ id?: string; band?: string } | null>(null);
  /** RD-3.1: the data sources as last saved (a preview and a field list read the stored file). */
  const [storedSources, setStoredSources] = useState(initial.report.dataSources);
  /** CWBA-383: Quick or Designer, and what the server said about this state of the report. */
  const [unkept, setUnkept] = useState<string>();
  const quick = useMemo(() => quickNow(d, unkept), [d, unkept]);
  const [chosen, setMode] = useState<EditorMode>(() => startMode(initial.quick));
  const mode = hasQuick(quick) ? chosen : 'designer';
  const h = history.current;
  const [settings, setSettings] = useCanvasSettings();
  const canvas = useRef<CanvasApi | null>(null);
  const editNow = useCallback((op: Op, mergeKey?: string): boolean => {
    try {
      setD(history.current.do(op, mergeKey));
      return true;
    } catch (e) {
      toast(e instanceof OpError ? e.message : String(e), 'error');
      return false;
    }
  }, []);
  /** The elements' ids changed (a save, or the first Quick change): what is open and selected goes on with the new ones. */
  const follow = useCallback((ids: SavedIds) => {
    setSelection((old) => old.map(ids.id));
    setFocus((old) => (old ? ids.id(old) : old));
    setCharting((old) => (old ? ids.id(old) : old));
    setCrosstab((old) => (old ? { ...(old.id ? { id: ids.id(old.id) } : {}), ...(old.band ? { band: ids.id(old.band) } : {}) } : old));
    setQuickFor((old) => (old ? ids.id(old) : old));
  }, []);
  // CWBA-384: before the first change of a Quick report's data, the browser gets its settings, so that undo can bring them back
  const keeping = useRef<{ ids: Promise<SavedIds | null>; done: Promise<unknown> } | null>(null);
  const [askingData, setAskingData] = useState<((goOn: boolean) => void) | null>(null);
  const warned = useRef(false);
  const failed = useRef<string | undefined>(undefined);
  const keepQuick = useCallback(async (): Promise<SavedIds | null> => {
    const sent = history.current.doc;
    if (sent.quickState || failed.current !== undefined) return null;
    try {
      const signal = AbortSignal.timeout(20_000);
      const { settings } = await quickApi.settings(sent.path, signal);
      const { before } = await quickApi.apply({ document: sent, settings }, settings, signal);
      const ids = before && SavedIds.between(sent, before.document);
      if (!ids) throw new Error('no usable state');
      // only the state that was sent: the new report may differ from it
      history.current.keep({ ...described(before.document, sent.quick), quickState: { settings: before.settings, data: dataKey(before.document.report), quick: sent.quick } }, ids);
      setD(history.current.doc);
      follow(ids);
      return ids;
    } catch (e) {
      failed.current = dataKey(sent.report);
      setUnkept(failed.current);
      toast(quickTexts('dataFailed'));
      if (e instanceof ApiError && e.status === 409) toast(e.message, 'error');
      return null;
    }
  }, [follow]);
  /** 3a: the edit that first made Quick's layout one edited by hand, while that is so. */
  const [handMade, setHandMade] = useState<{ code: 'added' | 'deleted' | 'moved'; name: string } | null>(null);
  const noticed = useCallback((before: DesignerDocument, op: Op) => {
    const after = history.current.doc;
    if (after === before || !hasQuick(after.quick) || editedHere(before) || !editedHere(after)) return;
    setHandMade(handEdit(before, op) ?? { code: 'moved', name: '' });
  }, []);
  const edit = useCallback((op: Op, mergeKey?: string): boolean | Promise<boolean> => {
    const was = history.current.doc;
    const made = editAndNotice(op, mergeKey);
    if (made instanceof Promise) void made.then(() => noticed(was, op));
    else noticed(was, op);
    return made;
  }, [noticed]); // eslint-disable-line react-hooks/exhaustive-deps
  const editAndNotice = (op: Op, mergeKey?: string): boolean | Promise<boolean> => {
    const named = (ids: SavedIds | null) => editNow(ids ? ids.op(op) : op, mergeKey);
    const now = history.current.doc;
    if (keeping.current) return keeping.current.ids.then(named); // made while the settings are on their way
    if (!hasQuick(quickNow(now, failed.current)) || !changesData(now, op)) return editNow(op, mergeKey);
    if (warned.current && (now.quickState || failed.current !== undefined)) return editNow(op, mergeKey);
    let declined = false;
    const ids = (async () => {
      warned.current ||= await new Promise<boolean>((r) => setAskingData(() => (goOn: boolean) => { setAskingData(null); r(goOn); }));
      declined = !warned.current;
      return declined ? null : keepQuick();
    })();
    const done = ids.then((x) => { keeping.current = null; return !declined && named(x); });
    keeping.current = { ids, done };
    return done;
  };
  // a blank canvas on a model: the model's data source is its first edit, so the report needs a save like any other
  useEffect(() => {
    const start = startData.get(initial.path);
    if (!start) return;
    startData.delete(initial.path);
    // the source has no query yet (a Metadata query needs columns): the model is kept on the report for its first query.
    // CWBA-596: the empty Table "default" of a new report goes, so that first query becomes the report's query.
    const kept = (initial.report.dataSources ?? []).filter((x) => !isStarterTable(x));
    const query = initial.report.query && kept.some((x) => x.queries.includes(initial.report.query!)) ? initial.report.query : null;
    edit({ kind: 'batch', ops: [
      { kind: 'data', id: initial.report.id, dataSources: [...kept, start.source], query },
      { kind: 'attribute', id: initial.report.id, ns: START_NS, name: START_MODEL, value: start.model },
    ] });
  }, []); // eslint-disable-line react-hooks/exhaustive-deps
  // RD-1.3: the palette, from the engine's metadata (the same for every report, so cached for the session)
  const md = useQuery({ queryKey: ['designerMetadata'], queryFn: ({ signal }) => metadataApi.get(signal), staleTime: Infinity });
  // RD-1.7: copy, cut, paste (where the elements were in their band, as Report Designer pastes), duplicate (10 pt down and right), paste format
  const clip = useClipboard({ doc: d, selection, setSelection, edit, md: md.data, duplicateOffset: 10 });
  const types = useMemo(() => (md.data ? paletteOf(md.data) : []), [md.data]);
  const classes = useMemo(() => classNames(allRules(d)), [d]);
  /** An insert waiting for its image source. */
  const [pendingImage, setPendingImage] = useState<{ t: ElementTypeInfo; band: DesignerElement; at?: { x: number; y: number } } | null>(null);
  /** RD-5.3: the canvas's right-click menu and the quick function dialog. */
  const [canvasMenu, setCanvasMenu] = useState<{ el: DesignerElement; at: { x: number; y: number } } | null>(null);
  const [quickFor, setQuickFor] = useState<string | null>(null);
  const place = useCallback((t: ElementTypeInfo, band: DesignerElement, at?: { x: number; y: number }, value?: DocValue) => {
    const el = paletteElement(t, at, value);
    if (edit(insertOp(band, el))) setSelected(el.id);
  }, [edit]);
  // RD-8.2: a new chart reads the report's fields first, then its dialog opens
  const current = useCallback(() => history.current.doc, []);
  const added = useCallback((id: string) => { setSelected(id); setCharting(id); }, [setSelected]);
  const { add: addChart, adding } = useAddChart({ doc: v, md: md.data, current, edit, onAdded: added });
  const insert = useCallback((type: ElementTypeInfo, band: DesignerElement, at?: { x: number; y: number }) => {
    if (needsImage(type.name)) setPendingImage({ t: type, band, at });
    else if (type.name === CHART) void addChart(type, band, at);
    else if (type.name === CROSSTAB) {
      const into = crosstabBand(v.report, band.id);
      if (into && !lockedBy(v.report, into.id)) setCrosstab({ band: into.id });
      else toast(t('editor.crosstabPlace'), 'error');
    }
    else place(type, band, at);
  }, [addChart, place, v.report]);
  // CWBA-383: a change made in Quick is one step of the same history
  const [asking, setAsking] = useState<{ lost: QuickEdit[]; answer: (goOn: boolean) => void } | null>(null);
  const applied = (a: QuickAnswer): DesignerDocument => {
    const old = history.current.doc;
    const ids = a.before ? SavedIds.between(old, a.before.document) : null;
    const now = history.current.quick({ ...described(a.document, a.quick), quickState: { settings: a.settings, data: dataKey(a.document.report), quick: a.quick, ...(a.rebuilt ? { rebuilt: true } : {}) } },
      a.before && { doc: { ...described(a.before.document, old.quick), quickState: { settings: a.before.settings, data: dataKey(a.before.document.report), quick: old.quick } }, ids });
    if (ids) follow(ids);
    else if (a.before) { setSelection(['r']); setFocus(null); }
    setD(now);
    if (a.both.length) toast(quickTexts('both', { count: a.both.length, list: a.both.map((x) => reasonText(x)).join('; ') }));
    return now;
  };
  const { changes, error: quickError, stateOf, mayChange: quickMayChange, keptHeadings } = useQuickChanges({
    doc: d, wanted: mode === 'quick', onApplied: applied,
    onRefused: (e) => toast(quickTexts('refused', { message: e.message }), 'error'),
    confirm: (lost) => new Promise<boolean>((r) => setAsking({ lost, answer: (goOn) => { setAsking(null); r(goOn); } })),
  });
  const updating = !!changes?.busy;
  const pendingQuick = useRef(changes);
  pendingQuick.current = changes;
  // the requests that only name the report need its settings too; what they read depends on them
  setOpenQuick(initial.path, d.quickState);
  const step = useCallback((run: () => DesignerDocument) => {
    try {
      setD(run());
    } catch (e) {
      // RD-9.1: a save made that part of a crosstab anew
      setD(history.current.doc);
      toast(e instanceof OpError ? t('editor.stepLeftOut') : String(e), 'error');
    }
  }, []);
  const undo = useCallback(() => {
    // a Quick change that isn't in the report yet is what an undo takes back first
    if (keeping.current) return; // the change of the data isn't made yet
    const q = pendingQuick.current;
    if (q?.busy && !q.saving) q.reset(q.state);
    else step(() => history.current.undo());
  }, [step]);
  const redo = useCallback(() => { if (!keeping.current) step(() => history.current.redo()); }, [step]);
  const savingNow = useRef(false);
  const stateNow = useRef(stateOf);
  stateNow.current = stateOf;
  const queries = useQueryClient();
  const settingsSeen = useRef(d.quickState);
  useEffect(() => {
    if (settingsSeen.current === d.quickState) return;
    settingsSeen.current = d.quickState;
    for (const k of ['designerFields', 'designerPreview', 'parameterPreview']) void queries.invalidateQueries({ queryKey: [k, initial.path] });
  }, [d.quickState, initial.path, queries]);
  // Without Create Content the designer is for exploring, as in the other Studio tools: Save is off, with the reason
  // (CWBA-783, studio-common #89); the server refuses the save as well
  const exploreOnly = useCanCreateContent() === false;
  const save = useCallback(async (target?: string, replace = false) => {
    if (savingNow.current) return;
    // CWBA-832: a draft has no place yet: its first Save asks where it goes
    if (initial.draft && target === undefined) {
      setNaming(true);
      return;
    }
    savingNow.current = true;
    setSaving(true);
    const q = pendingQuick.current;
    try {
      // only when something is pending: a save without Quick runs as it always did
      if (keeping.current) await keeping.current.done;
      // the newest Quick change is part of what is saved; if it was refused, the author decides what to do now
      if (q && !(await q.flush())) return;
      q?.hold();
      const sent = history.current.doc;
      if (target !== undefined) {
        // the report is written where the author chose, then the draft goes; the tab opens the saved file
        const saved = await designerApi.saveAs(sent, target, replace);
        history.current.saved(saved.fileVersion, saved.lastModified);
        onDirty(initial.path, false);
        toast(t('editor.saved'));
        onSavedAs?.(initial.path, saved.path);
        return;
      }
      const r = await designerApi.save(sent);
      // CWBA-429: what was read from the file before this save is out of date, and a server that keeps no versions gives
      // the file the same version as before. The canvas goes back to the stored layout now, so it must not find the old one.
      if (r.saved) queries.removeQueries({ queryKey: ['designerLayout', history.current.doc.path], type: 'inactive' });
      history.current.saved(r.fileVersion, r.lastModified);
      setD(history.current.doc);
      // the saved document's queries are now the stored ones (renamed queries keep their new names)
      if (r.saved) {
        const fresh = await designerApi.document(history.current.doc.path);
        setStoredSources(fresh.report.dataSources);
        // the server says how the saved report opens; where its elements are now counts from here
        // and its elements have the ids of the saved file (edits made meanwhile included); with Quick settings the ids stay
        const ids = !sent.quickState && fresh.fileVersion === r.fileVersion ? SavedIds.between(sent, fresh) : null;
        if (ids) history.current.renumber(ids);
        history.current.mode(fresh.quick, layoutKey(history.current.doc.report));
        setD(history.current.doc); // once: an in-between state would have the canvas read the stored layout again
        if (ids) follow(ids);
        // after the document, whose new ids the next save needs
        for (const k of ['designerFields', 'designerPreview', 'parameterPreview']) void queries.invalidateQueries({ queryKey: [k, history.current.doc.path] });
      }
      toast(r.saved ? t('editor.saved') : t('editor.nothingToSave'));
    } catch (e) {
      // CWBA-856: a file of that name is there: ask before replacing it (the server refuses without replace)
      if (target !== undefined && !replace && e instanceof ApiError && e.status === 409 && ALREADY_THERE.test(e.message)) {
        setSavePlace(target);
        setNaming(false);
        setReplacing(target);
        return;
      }
      // the Save dialog shows a refused first Save and keeps the name
      if (target !== undefined) throw e;
      toast((e as Error).message, 'error');
    } finally {
      savingNow.current = false;
      setSaving(false);
      const now = stateNow.current(history.current.doc);
      if (now) q?.release(now);
      // also when the save ended behind another tab, where effects don't run
      onDirty(initial.path, history.current.dirty);
    }
  }, [initial.path, initial.draft, onDirty, onSavedAs, follow, queries]);
  // Ctrl/Cmd+Z, Ctrl/Cmd+Shift+Z (or Ctrl+Y), Ctrl/Cmd+S; typing in a field keeps the field's own undo
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null;
      if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return;
      if (!(e.ctrlKey || e.metaKey)) return;
      const k = e.key.toLowerCase();
      if (k === 'z' && !e.shiftKey) { e.preventDefault(); undo(); }
      else if ((k === 'z' && e.shiftKey) || k === 'y') { e.preventDefault(); redo(); }
      else if (k === 's') { e.preventDefault(); if (exploreOnly) toast(commonTexts('header.saveNeedsCreate')); else void save(); }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [undo, redo, save, exploreOnly]);
  // the tab shows whether there are unsaved changes, and closing it or leaving the page asks first
  const dirty = h.dirty || updating;
  /** 3c: the server's comparison first, then the author's answer; the answer is one undo step. */
  const [rebuilding, setRebuilding] = useState<{ lost: QuickEdit[] | 'asking'; answer: (goOn: boolean) => void } | null>(null);
  const rebuild = async () => {
    if (!changes || rebuilding) return;
    if (!(await changes.flush())) return;
    let wanted = true;
    setRebuilding({ lost: 'asking', answer: () => { wanted = false; setRebuilding(null); } });
    try {
      const a = await quickApi.rebuild(changes.state);
      if (!wanted) return;
      const goOn = await new Promise<boolean>((r) => setRebuilding({ lost: a.lost, answer: (yes) => { setRebuilding(null); r(yes); } }));
      if (goOn) applied({ ...a, rebuilt: true });
    } catch (e) {
      setRebuilding(null);
      if (wanted) toast(quickTexts('refused', { message: (e as Error).message }), 'error');
    }
  };
  useEffect(() => onDirty(initial.path, dirty), [d, dirty, initial.path, onDirty]);
  /** Before Quick is left, its last change goes into the report. */
  const change = async (m: EditorMode) => {
    if (keeping.current) await keeping.current.done;
    if (changes?.busy) await changes.flush();
    setPreview('off');
    setMode(m);
  };
  /** A chart or crosstab opens in its dialog, a sub-report in its own tab. */
  const open = (id: string) => {
    setSelection([id]);
    const type = find(v.report, id)?.type;
    if (type === CHART) setCharting(id);
    else if (type !== CROSSTAB) setFocus(id);
    else if (!lockedBy(v.report, id)) setCrosstab({ id });
  };
  /** RD-9.1: a crosstab's headers and cells in its own tab. */
  const look = (id: string) => { setFocus(id); setSelection([id]); };
  const trail = pathTo(d, focus);
  const inner = !!v.report.crosstab;
  /** The report around an open crosstab, whose queries and fields the crosstab uses. */
  const around = inner ? viewOf(d, trail[trail.length - 2]?.id ?? null) : v;
  const sel = find(v.report, selected) ?? v.report;
  const parent = parentOf(v.report, sel.id);
  const locked = readOnlyParts(v.report);
  const lockedSources = (v.report.dataSources ?? []).filter((s) => s.restricted);
  return (
    <SaveStateContext.Provider value={{ dirty: dirty || !!initial.draft, saving, save: exploreOnly ? undefined : () => void save() }}>
    <div className="flex min-h-0 flex-1 flex-col">
      {v.problems?.length ? <ProblemsBanner problems={v.problems} /> : null}
      {(locked.length > 0 || lockedSources.length > 0) && <ReadOnlyBanner path={v.path} parts={locked} restrictedSources={lockedSources.map((s) => s.label)} onSelect={setSelected} />}
      {focus && v.focus && (
        <nav aria-label={t('editor.subReport')} className="flex items-center gap-1 border-b border-line bg-accent-soft/40 px-3 py-1 text-[13px]">
          <button className="text-accent hover:underline" onClick={() => { setFocus(null); setSelection(['r']); }}>{label(d.report)}</button>
          {trail.map((s, i, all) => (
            <span key={s.id} className="flex items-center gap-1">
              <span aria-hidden="true" className="text-ink-faint">›</span>
              {i === all.length - 1 ? <strong>{subReportLabel(s)}</strong>
                : <button className="text-accent hover:underline" onClick={() => { setFocus(s.id); setSelection([s.id]); }}>{subReportLabel(s)}</button>}
            </span>
          ))}
          <span className="ml-2 text-xs text-ink-soft">{t('editor.savesWhole')}</span>
          <button aria-label={inner ? t('editor.closeCrosstab') : t('editor.closeSubReport')} className="ml-auto rounded p-1 text-ink-faint hover:bg-sunken" onClick={() => { setFocus(null); setSelection(['r']); }}><X size={14} /></button>
        </nav>
      )}
      <div className="flex min-w-0 items-center gap-1 whitespace-nowrap border-b border-line bg-surface px-3 py-1">
        {hasQuick(quick) && <ModeSwitch mode={mode} onChange={(m) => void change(m)} />}
        {exploreOnly ? (
          <>
            <Button size="sm" variant="ghost" aria-disabled="true" title={commonTexts('header.saveNeedsCreate')} aria-label={`${t('editor.save')}: ${commonTexts('header.saveNeedsCreate')}`}
              className="cursor-not-allowed opacity-35 hover:bg-transparent"><Save size={15} /> {t('editor.save')}</Button>
            <span className="whitespace-nowrap rounded-full bg-sunken px-2 py-0.5 text-xs font-medium text-ink-soft" title={commonTexts('header.saveNeedsCreate')}>{commonTexts('header.exploreOnly')}</span>
          </>
        ) : <Button size="sm" variant="ghost" disabled={(!dirty && !initial.draft) || saving} onClick={() => void save()}><Save size={15} /> {saving ? t('editor.saving') : t('editor.save')}</Button>}
        <Button size="sm" variant="ghost" disabled={!h.canUndo && !updating} onClick={undo} aria-label={t('editor.undo')}><Undo2 size={15} /></Button>
        <Button size="sm" variant="ghost" disabled={!h.canRedo} onClick={redo} aria-label={t('editor.redo')}><Redo2 size={15} /></Button>
        <span className="ml-2 text-xs text-ink-soft">{dirty ? t('app.unsavedChanges') : t('editor.saved')}</span>
        {updating && <span role="status" className="ml-2 flex items-center gap-1 text-xs text-ink-soft"><Spinner /> {quickTexts('updating')}</span>}
        {mode === 'quick' && <>
          <Button size="sm" variant="ghost" className="ml-4" aria-pressed={preview !== 'off'} onClick={() => setPreview((p) => (p === 'off' ? 'full' : 'off'))}><Eye size={15} /> {t('editor.preview')}</Button>
          {!updating && <ExportMenu doc={d} />}
          {assistant.data?.available && changes && quickMayChange && quick?.mode !== 'designer' && preview === 'off' && (
            <Button size="sm" variant="ghost" onClick={() => setAssisting(true)}><Sparkles size={15} /> {assistantTexts('quickButton')}</Button>
          )}
          {/* one change to Quick's settings: one undo step */}
          {changes && <AssistantQuickDialog open={assisting} spec={changes.wanted} onClose={() => setAssisting(false)} onApply={(next) => changes.change(next)} />}
        </>}
        {/* CWBA-897: the first Save's dialogs serve both modes; inside the Designer-only tools Quick's Save showed nothing */}
        {initial.draft && (
        <FileDialog open={naming} onOpenChange={setNaming} mode="save" extensions={['prpt']} title={elementsTexts('newReport.saveTitle')}
          initialPath={savePlace} defaultName={savePlace?.split('/').pop() ?? `${safeFileName(d.report.name ?? '') || elementsTexts('newReport.title')}.prpt`}
          onChoose={(p) => save(p)} />
      )}
      <Modal open={!!replacing} onOpenChange={(o) => { if (!o) setReplacing(null); }} title={elementsTexts('newReport.replaceTitle')} width={440}
        footer={<>
          <Button variant="ghost" onClick={() => { setReplacing(null); setNaming(true); }}>{elementsTexts('newReport.otherName')}</Button>
          <Button variant="primary" onClick={() => {
            const p = replacing!;
            setReplacing(null);
            save(p, true).catch((e: Error) => toast(e.message, 'error'));
          }}>{elementsTexts('newReport.replace')}</Button>
        </>}>
        <p className="text-sm">{elementsTexts('newReport.exists', { name: replacing?.split('/').pop() ?? '' })}</p>
      </Modal>
        {mode === 'designer' && <>
        {adding && <span role="status" className="ml-2 text-xs text-ink-soft">{t('editor.addingChart')}</span>}
        <label className="ml-4 flex items-center gap-1 text-xs text-ink-soft">{t('editor.zoom')}
          <select aria-label={t('editor.zoom')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink" value={zoom} onChange={(e) => setZoom(Number(e.target.value))}>
            {[0.5, 0.75, 1, 1.25, 1.5, 2].map((z) => <option key={z} value={z}>{Math.round(z * 100)}%</option>)}
          </select>
        </label>
        <EditMenu actions={clip} has={copyable(v.report, selection).length > 0} />
        <ViewSettings settings={settings} onChange={setSettings} />
        <Button size="sm" variant="ghost" onClick={() => setReportProps(true)} disabled={!!v.report.readOnly}><Settings2 size={15} /> {t('editor.reportProperties')}</Button>
        <ReportPropertiesDialog open={reportProps} doc={d} edit={edit} onClose={() => setReportProps(false)} />
        <ResourcesDialog open={filesOpen} doc={d} edit={edit} onClose={() => setFilesOpen(false)} />
        <TextsDialog open={textsOpen} doc={d} edit={edit} readOnly={!!v.report.readOnly} onClose={() => setTextsOpen(false)} />
        <StylesDialog open={stylesOpen} doc={d} md={md.data} edit={edit} readOnly={!!v.report.readOnly} onClose={() => setStylesOpen(false)} />
      <SaveTemplateDialog open={asTemplate} path={d.path} dirty={dirty} onClose={() => setAsTemplate(false)} />
        {/* Used less often: in More, so the bar fits one line at 1440 px (CWBA-785 R2). */}
        <Menu trigger={<Button size="sm" variant="ghost" aria-label={t('editor.more')}><MoreHorizontal size={15} /> {t('editor.more')}</Button>} items={[
          { label: t('editor.files'), icon: <Paperclip size={14} />, disabled: !!v.report.readOnly, onSelect: () => setFilesOpen(true) },
          { label: t('editor.texts'), icon: <Languages size={14} />, onSelect: () => setTextsOpen(true) },
          { label: t('editor.styles'), icon: <Paintbrush size={14} />, onSelect: () => setStylesOpen(true) },
          { label: t('editor.wizard'), icon: <WandSparkles size={14} />, disabled: !!v.report.readOnly, onSelect: () => setWizard(true) },
          { separator: true },
          { label: t('editor.saveTemplate'), icon: <BookmarkPlus size={14} />, onSelect: () => setAsTemplate(true) },
          ...(assistant.data?.admin ? [{ label: assistantTexts('settings'), icon: <Sparkles size={14} />, onSelect: () => setAssistantSettings(true) }] : []),
        ]} />
        <AssistantSettingsDialog open={assistantSettings} onClose={() => setAssistantSettings(false)} />
        <WizardDialog open={wizard} doc={d} dirty={dirty} onClose={() => setWizard(false)} onDone={() => {
          setWizard(false);
          for (const k of ['designerFields', 'designerPreview', 'parameterPreview', 'designerLayout']) void queries.invalidateQueries({ queryKey: [k, d.path] });
          onReplaced?.();
        }} />
        <Button size="sm" variant="ghost" aria-pressed={preview !== 'off'} onClick={() => setPreview((p) => (p === 'off' ? 'split' : 'off'))}><Eye size={15} /> {t('editor.preview')}</Button>
        <ExportMenu doc={d} />
        <ArrangeMenu api={canvas} report={v.report} md={md.data} edit={edit}
          selected={selection.map((id) => find(v.report, id)).filter((e): e is DesignerElement => !!e && !inner && !e.crosstab && !lockedBy(v.report, e.id) && CONTAINERS.has(parentOf(v.report, e.id)?.type ?? ''))} />
        <span className="ml-auto hidden min-w-0 items-center gap-1 truncate text-xs text-ink-soft 2xl:flex" title={t('editor.canvasHint')}><Lock size={12} aria-hidden="true" /> <span className="truncate">{t('editor.canvasHint')}</span></span>
        </>}
      </div>
      {mode === 'designer' && !(handMade && editedHere(d)) && quick?.hasSettings && quick.reasons.length > 0 && <EditedBanner key={String(dataChanged(quick))} quick={quick} />}
      {mode === 'designer' && handMade && editedHere(d) && <HandEditBanner edit={handMade} onUndo={undo} onKeep={() => setHandMade(null)} />}
      {mode === 'quick' && quick?.mode === 'designer' && <LimitedBanner onDesigner={() => void change('designer')} onRebuild={() => void rebuild()} />}
      {mode === 'quick' && (preview !== 'off' ? <ReportPreview doc={d} full onFull={() => setPreview('off')} onClose={() => setPreview('off')} />
        : quickError ? <div className="p-6"><ErrorBox error={quickError} /></div>
          // CWBA-903: read-only, the report as saved, as the viewer runs it
          : !quickMayChange ? <><QuickReadOnlyBanner /><ReportPreview doc={d} full /></>
          : !changes ? <div className="flex flex-1 items-center justify-center"><Spinner label={quickTexts('loading')} /></div>
            : <Suspense fallback={<div className="flex flex-1 items-center justify-center"><Spinner label={quickTexts('loading')} /></div>}><QuickEditor changes={changes} limited={quick?.mode === 'designer'} keptHeadings={keptHeadings} fresh={isDraftPath(d.path)} /></Suspense>)}
      <LostDialog lost={asking?.lost ?? null} onAnswer={(goOn) => asking?.answer(goOn)} />
      <RebuildDialog lost={rebuilding?.lost ?? null} onAnswer={(goOn) => rebuilding?.answer(goOn)} />
      <DataDialog open={!!askingData} onAnswer={(goOn) => askingData?.(goOn)} />
      <div className={cx('flex min-h-0 flex-1', mode === 'quick' && 'hidden')}>
        <aside aria-label={t('editor.structure')} className={cx('w-72 shrink-0 overflow-auto border-r border-line bg-surface py-2', preview === 'full' && 'hidden')}>
          {!inner && <div className="px-3 pb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('editor.insert')}</div>}
          {inner ? null : md.error ? <div className="px-3 pb-2 text-xs text-danger">{t('editor.paletteError', { message: (md.error as Error).message })}</div>
            : <Palette types={types} onInsert={(type) => {
              const band = insertTarget(v.report, selected);
              if (band) insert(type, band);
              else toast(t('editor.selectBand', { type: currentLanguage() === 'en' ? typeLabel(type).toLowerCase() : typeLabel(type) }), 'error');
            }} />}
          <div className="mt-3 border-t border-line pt-2">
            <StructurePanel doc={v} md={md.data} overlaps={overlaps} onOpen={open} onLook={look} stored={storedSources} selection={selection} onSelect={(ids) => setSelection(ids.length ? ids : [v.report.id])} edit={edit} actions={clip} />
          </div>
        </aside>
        <div className="flex min-w-0 flex-1 flex-col">
        <main className={cx('min-h-0 flex-1 overflow-auto bg-canvas p-6', preview === 'full' && 'hidden')}>
          {inner ? <CrosstabCanvas report={v.report} zoom={zoom} selection={selection} onSelect={setSelection} onEdit={() => setCrosstab({ id: v.report.id })} /> : <BandCanvas doc={v} edited={h.dirty || !!d.quickState} onRuled={setRuled} onOpen={open} onOverlaps={setOverlaps} zoom={zoom} settings={settings} api={canvas} selection={selection} onSelect={(ids) => setSelection(ids.length ? ids : [v.report.id])} edit={edit}
            onMenu={(el, at) => setCanvasMenu({ el, at })}
            onDrop={(what, band, at) => {
              if ('palette' in what) {
                const t = types.find((x) => x.name === what.palette);
                if (t) insert(t, band, at);
              } else {
                // RD-1.9: a field from the Data tab: the matching field element (and a header label on the details band)
                const r = fieldDropOps(what.field, v, band, at, types);
                if (r && edit({ kind: 'batch', ops: r.ops })) setSelected(r.id);
              }
            }} />}
        </main>
        {mode === 'designer' && preview !== 'off' && <ReportPreview doc={d} full={preview === 'full'} onFull={(f) => setPreview(f ? 'full' : 'split')} onClose={() => setPreview('off')} />}
        </div>
        <aside aria-label={t('editor.details')} className={cx('w-80 shrink-0 overflow-auto border-l border-line bg-surface p-4 text-sm', preview === 'full' && 'hidden')}>
          {selection.length > 1 && <div className="mb-3 rounded-md bg-sunken px-2 py-1.5 text-xs text-ink-soft">{t('editor.manySelected', { count: selection.length })}</div>}
          <Details doc={v} el={sel} parent={parent} lock={lockedBy(v.report, sel.id)} edit={edit} onDeleted={() => setSelected(parent?.id ?? v.report.id)} />
          {sel.type === CHART && !lockedBy(v.report, sel.id) && <Button size="sm" className="mt-3" onClick={() => setCharting(sel.id)}>{t('editor.editChart')}</Button>}
          {sel.type === CROSSTAB && !lockedBy(v.report, sel.id) && (
            <div className="mt-3 flex flex-wrap gap-2">
              <Button size="sm" onClick={() => setCrosstab({ id: sel.id })}>{t('editor.editCrosstab')}</Button>
              {!inner && <Button size="sm" variant="ghost" onClick={() => look(sel.id)}>{t('editor.headersCells')}</Button>}
            </div>
          )}
          <div className="mt-4 border-t border-line pt-3">
            <PropertySheet md={md.data} report={v.report} edit={edit} bundles={bundlesOf(d)} ruled={ruled} classes={classes} path={v.path} fileVersion={d.fileVersion} fixed={selection.some((id) => inCrosstab(v.report, id)) ? fixedInCrosstab : undefined}
              selected={selection.map((id) => find(v.report, id)).filter((e): e is DesignerElement => !!e)}
              locked={selection.map((id) => lockedBy(v.report, id)).find(Boolean) ? t('editor.lockedSelection')
                : selection.some((id) => find(v.report, id)?.crosstab) ? t('editor.crosstabSelection') : undefined} />
          </div>
        </aside>
      </div>
      {charting && find(v.report, charting) && <ChartEditor key={charting} doc={v} el={find(v.report, charting)!} md={md.data} edit={edit} onClose={() => setCharting(null)} />}
      {crosstab && (crosstab.id ? find(v.report, crosstab.id)?.crosstab : find(v.report, crosstab.band!)) && (
        <CrosstabEditor key={crosstab.id ?? 'new'} doc={around} el={crosstab.id ? find(v.report, crosstab.id) : null} band={crosstab.band ? find(v.report, crosstab.band) : null} md={md.data} edit={edit}
          onClose={(added) => { setCrosstab(null); if (added) setSelected(added); }} />
      )}
      {/* RD-5.3: a canvas element's menu; a number field offers quick functions */}
      <PointMenu at={canvasMenu?.at ?? null} onClose={() => setCanvasMenu(null)}
        items={canvasMenu ? [
          { label: t('editor.addTotal'), disabled: !numericField(canvasMenu.el) || !!lockedBy(v.report, canvasMenu.el.id), hint: numericField(canvasMenu.el) ? undefined : t('editor.numberFields'),
            onSelect: () => setQuickFor(canvasMenu.el.id) },
          ...(canvasMenu.el.type === CHART ? [{ label: t('editor.editChart'), disabled: !!lockedBy(v.report, canvasMenu.el.id), onSelect: () => setCharting(canvasMenu.el.id) }] : []),
        ] : []} />
      <QuickFunctionDialog doc={v} elementId={quickFor} onClose={() => setQuickFor(null)} edit={edit} onAdded={(name) => toast(t('editor.added', { name }))} />
      <ImageDialog open={!!pendingImage} files={imageFiles(d)} onCancel={() => setPendingImage(null)}
        onChoose={(value) => { if (pendingImage) place(pendingImage.t, pendingImage.band, pendingImage.at, value); setPendingImage(null); }} />
    </div>
    </SaveStateContext.Provider>
  );
}

/** What keeps the stored report from running; it goes away once the repaired report is saved. */
function ProblemsBanner({ problems }: { problems: string[] }) {
  return (
    <div role="status" className="border-b border-[#f0dfaa] bg-[#fdf3d8] px-4 py-2 text-[13px] text-[#7a5300]">
      <b>{t('problems.title')}</b>
      <ul className="list-disc pl-5">{problems.map((p) => <li key={p}>{p}.</li>)}</ul>
    </div>
  );
}

/** RD-0.6: what in this report can't be edited on the web yet; it stays as it is, and Report Designer can edit it. */
function ReadOnlyBanner({ path, parts, restrictedSources, onSelect }: { path: string; parts: DesignerElement[]; restrictedSources: string[]; onSelect: (id: string) => void }) {
  const [hidden, setHidden] = useState(false);
  if (hidden) return null;
  const names = [...new Set(parts.map((p) => label(p)))];
  return (
    <div role="status" className="flex items-start gap-3 border-b border-[#f0dfaa] bg-[#fdf3d8] px-4 py-2 text-[13px] text-[#7a5300]">
      <Lock size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
      <div className="min-w-0 flex-1">
        <b>{t('readOnly.title', { count: parts.length + restrictedSources.length })}</b>
        {': '}
        {names.slice(0, 4).map((n, i) => (
          <span key={n}>{i > 0 && ', '}<button className="underline decoration-dotted" onClick={() => onSelect(parts.find((p) => label(p) === n)!.id)}>{n}</button></span>
        ))}
        {names.length > 4 && t('readOnly.more', { count: names.length - 4 })}
        {restrictedSources.length > 0 && `${names.length ? '; ' : ''}${t('readOnly.restricted', { names: restrictedSources.join(', ') })}`}
        {t('readOnly.end')}
      </div>
      <a className="shrink-0 rounded-md border border-[#c9a54a] bg-white px-3 py-1 text-xs font-semibold text-[#7a5300] hover:bg-[#fffaf0]" href={downloadUrl(path)}
        title={t('readOnly.download')}>{t('readOnly.edit')}</a>
      <button aria-label={t('readOnly.dismiss')} className="shrink-0 text-[#7a5300]" onClick={() => setHidden(true)}><X size={16} /></button>
    </div>
  );
}

function parentOf(root: DesignerElement, id: string): DesignerElement | null {
  for (const c of root.children ?? []) {
    if (c.id === id) return root;
    const p = parentOf(c, id);
    if (p) return p;
  }
  for (const s of root.subreports ?? []) {
    if (s.id === id && s.crosstab) return root;
    const p = parentOf(s, id);
    if (p) return p;
  }
  return null;
}

function find(e: DesignerElement, id: string): DesignerElement | null {
  if (e.id === id) return e;
  for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
    const f = find(c, id);
    if (f) return f;
  }
  return null;
}

/** RD-7.3: an element's link in a few words. */
function linkSummary(el: DesignerElement): string {
  const l = linkOf(el);
  return l.kind === 'report' ? t('details.opens', { file: l.path.split('/').pop() }) : l.kind === 'url' ? l.url : l.kind === 'formula' ? t('details.computedLink') : t('details.noLink');
}

function Details({ doc, el, parent, lock, edit, onDeleted }: { doc: DesignerDocument; el: DesignerElement; parent: DesignerElement | null; lock: DesignerElement | null; edit: (op: Op) => void; onDeleted: () => void }) {
  const [name, setName] = useState(el.name ?? '');
  useEffect(() => setName(el.name ?? ''), [el.id, el.name]);
  const [linking, setLinking] = useState(false);
  const active = doc.report.query ?? null;
  const fieldList = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus),
    enabled: linking, staleTime: Infinity, retry: false });
  const fieldNames = (fieldList.data?.fields ?? []).map((f) => f.name);
  // a read-only part may still be deleted whole; what is inside one can't change
  const deletable = !!parent && CONTAINERS.has(parent.type) && !inCrosstab(doc.report, el.id) && (!lock || lock.id === el.id);
  const exprs = Object.keys(el.styleExpressions).length + Object.values(el.attributeExpressions).reduce((n, a) => n + Object.keys(a).length, 0);
  return (
    <div className="flex flex-col gap-4">
      <div>
        <div className="text-xs font-semibold uppercase tracking-wide text-ink-soft">{el.type}</div>
        <div className="font-semibold">{label(el)}</div>
        {exprs > 0 && <div className="text-xs text-ink-soft">{t('details.expressions', { count: exprs })}</div>}
      </div>
      {lock && (
        <div className="flex gap-2 rounded-lg bg-[#fdf3d8] p-2.5 text-xs text-[#7a5300]">
          <Lock size={14} className="mt-0.5 shrink-0" aria-hidden="true" />
          <span>{lock.id === el.id ? t('details.lockSelf', { reason: lock.readOnly }) : t('details.lockInside', { type: lock.type, reason: lock.readOnly })}</span>
        </div>
      )}
      <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('details.name')}
        <input className="h-8 rounded-md border border-line px-2 text-sm text-ink disabled:bg-sunken" disabled={!!lock} value={name} onChange={(e) => setName(e.target.value)}
          onBlur={() => { if (name !== (el.name ?? '')) edit({ kind: 'rename', id: el.id, name: name || undefined }); }}
          onKeyDown={(e) => { if (e.key === 'Enter') (e.target as HTMLInputElement).blur(); }} />
      </label>
      {deletable && !BAND_LABEL[el.type] && el.type !== 'band' && !el.crosstab && (
        // RD-7.3: where clicking it goes
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" disabled={!!lock} onClick={() => setLinking(true)}><Link2 size={14} /> {t('details.link')}</Button>
          <span className="truncate text-xs text-ink-soft">{linkSummary(el)}</span>
          <LinkDialog el={el} fields={fieldNames} open={linking} edit={edit} onClose={() => setLinking(false)} />
        </div>
      )}
      {deletable && (
        <Button size="sm" variant="ghost" onClick={() => { edit({ kind: 'delete', id: el.id }); onDeleted(); }}><Trash2 size={14} /> {el.crosstab ? t('details.deleteCrosstab') : t('details.deleteElement')}</Button>
      )}
      {el.id === 'r' && (
        <div>
          <div className="mb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{t('details.data')}</div>
          {(el.dataSources ?? []).map((s, i) => (
            <div key={i} className="mb-1 text-xs"><span className="font-medium">{s.label}</span><span className="text-ink-soft"> · {s.queries.join(', ') || t('details.noQueries')}</span></div>
          ))}
          <div className="text-xs text-ink-soft">{t('details.summary', { parameters: doc.parameters.length, files: doc.bundle.length })}</div>
        </div>
      )}
    </div>
  );
}

