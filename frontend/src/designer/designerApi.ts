/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FormulaCatalog, FormulaCheck, FormulaResult } from '@studio/common/report/FormulaPanel';
import type { FormatPreview, FormatPreviewRequest } from '@studio/common/report/FormatEditor';
import { sendable } from './crosstab';
import { openQuick, quickPart } from './quickState';
import { ApiError, CONTEXT, getJson, postJson, send } from '@studio/common/lib/api';
import { pathId } from '@studio/common/lib/repo';
import { designerTexts as t } from '../i18n/designer';

/** The web Report Designer's API (RD-0, CWBA-209): /pentaho/plugin/studio-reporting/api/designer. */
export const DESIGNER_API = `${CONTEXT}/plugin/studio-reporting/api/designer`;

/** A value as the server sends it: a string, or a structured or opaque value the designer shows read-only. */
export type DocValue = string | { [k: string]: unknown };

export interface DesignerElement {
  id: string;
  type: string;
  name?: string;
  attributes: Record<string, Record<string, DocValue>>;
  styles: Record<string, DocValue>;
  attributeExpressions: Record<string, Record<string, unknown>>;
  styleExpressions: Record<string, unknown>;
  fields?: string[];
  /** RD-0.6: why the web designer can't edit this (and everything inside it) yet; kept as it is when saved. */
  readOnly?: string;
  children?: DesignerElement[];
  subreports?: DesignerElement[];
  query?: string;
  /** RD-3.2: the report's row limit and query timeout (seconds); -1 or 0 for none. */
  queryLimit?: number;
  queryTimeout?: number;
  /** A report's functions and expressions (shown in the Data tab, RD-1.8; edited with the function editor, RD-5.2). */
  expressions?: ReportFunction[];
  dataSources?: DataSource[];
  /** RD-9.1: a crosstab's definition; its children are what the server made from it. */
  crosstab?: CrosstabDefinition;
  /** RD-6.2: what a sub-report takes from its parent as it starts, and what the parent can read after it. */
  inputMappings?: ParameterMapping[];
  exportMappings?: ParameterMapping[];
}

/** RD-6.2: name is always the parent's field, alias the sub-report's; * on both sides stands for every field. */
export interface ParameterMapping {
  name: string;
  alias: string;
}

/** RD-9.1: a row or column field of a crosstab. kind: what it holds, for the elements a new one gets. */
export interface CrosstabColumn {
  field: string;
  title?: string;
  totals: boolean;
  totalsTitle?: string;
  kind?: 'text' | 'number' | 'date';
}

export interface CrosstabMeasure {
  field: string;
  title?: string;
  /** The engine's aggregation class (DesignerMetadata.aggregations); none shows the last value. */
  aggregation?: string;
  format?: string;
  kind?: 'text' | 'number' | 'date';
}

export interface CrosstabDefinition {
  rows: CrosstabColumn[];
  columns: CrosstabColumn[];
  /** Fields that make a crosstab for each of their values. */
  others: string[];
  measures: CrosstabMeasure[];
  /** Why the web designer can't change it. */
  readOnly?: string;
}

/** RD-5.2: a report function or expression. A stored one has its place as id (f0, f1...); a new one has none or new:. */
export interface ReportFunction {
  id?: string;
  class: string;
  name?: string;
  properties?: Record<string, unknown>;
}

/** RD-5.2: one of the engine's expression types, from the metadata service, with its properties. */
export interface ExpressionInfo {
  name: string;
  label: string;
  class: string;
  group?: string;
  description?: string;
  function: boolean;
  resultType: string | null;
  hidden: boolean;
  deprecated: boolean;
  expert: boolean;
  restricted?: boolean;
  restrictedReason?: string;
  /** RD-8.1: a chart type, or a collector of a chart's data. */
  chart?: 'chart' | 'data';
  /** RD-8.1: a chart type that draws a second set of data (bars and lines). */
  secondData?: boolean;
  properties: ExpressionPropertyInfo[];
}

export interface ExpressionPropertyInfo {
  name: string;
  label: string;
  description?: string;
  /** The Java type (java.lang.String, java.lang.Boolean, [Ljava.lang.String; ...). */
  type: string | null;
  /** Field, Group, Formula, Value, ElementName...: what the value is. */
  role: string | null;
  mandatory: boolean;
  computed: boolean;
  hidden: boolean;
  expert: boolean;
  deprecated: boolean;
  group?: string;
  /** A type with a fixed set of values. */
  values?: string[];
  /** Texts the engine's own editor offers; others are allowed. */
  suggestions?: string[];
  /** What a yes/no property is when it isn't set (CWBA-441). */
  default?: string;
  /** RD-8.1: a text that is a colour or a font (SansSerif-bold-12). */
  format?: 'color' | 'font';
}

export interface DesignerDocument {
  /**
   * RD-6.1: set only on a view of a sub-report opened in its own tab: its id, and the whole document it is part of.
   * The view's report is the sub-report; edits (by element id) still go to the whole document's history.
   */
  focus?: string;
  whole?: DesignerDocument;
  version: number;
  report: DesignerElement;
  parameters: ReportParameter[];
  bundle: { path: string; mimeType: string }[];
  /** RD-10.2: the report's own files (images, resource bundles); see resources.ts. */
  resources?: import('./resources').BundleFile[];
  opaqueValues: number;
  /** What in the stored report keeps it from running until it's changed (names of system values). */
  problems?: string[];
  /** RD-2.6: the report's properties and encodings (ReportSettings on the server). */
  properties?: import('./reportSettings').ReportProperties;
  /** RD-10.1: the report's style rules and the style file it uses (StyleSheets on the server); see styles.ts. */
  stylesheet?: import('./styles').StyleSheet;
  path: string;
  /** CWBA-832: a new report not saved yet (the author's draft); its first Save asks where it goes. */
  draft?: boolean;
  fileVersion: string | null;
  lastModified: number;
  /** CWBA-384: whether the saved report opens in Quick, and why not. Missing while that is off. */
  quick?: import('./quickMode').QuickMode;
  /** CWBA-383: the Quick settings this state of the report belongs to, from the first Quick change on. */
  quickState?: import('./quickState').QuickSettingsState;
  /** CWBA-383: where the elements were when the server last said how the report opens (dataChange.layoutKey). */
  layoutBase?: string;
  /** CWBA-384: the server's own note about what Quick made; goes back as it came. */
  made?: string;
}

/** RD-12.1: the shipped templates, then those in the repository's templates folder (when it exists). */
export interface TemplateList {
  templates: { id: string; name: string; shipped: boolean }[];
  folder: string;
  folderExists: boolean;
}

export const designerApi = {
  document: (path: string) => whenFree(() => getJson<DesignerDocument>(`${DESIGNER_API}/document?path=${encodeURIComponent(path)}`)),
  /** RD-12.1: a template's id (shipped:cobalt, or a .prpt in the templates folder) starts the report from it. */
  create: (path: string, template?: string) => postJson<{ path: string }>(`${DESIGNER_API}/document/new`, template ? { path, template } : { path }),
  /** CWBA-832: a new report as the author's unsaved draft; its first Save asks for a name and a folder. */
  draft: (title: string, template?: string) => postJson<{ path: string; draft: true }>(`${DESIGNER_API}/document/new`, template ? { title, template } : { title }),
  /** RD-12.1: the templates a new report can start from. */
  templates: () => getJson<TemplateList>(`${DESIGNER_API}/templates`),
  /** RD-12.1: the saved report as a template; 409 (ApiError) when one of that name is there and replace isn't set. */
  saveTemplate: (path: string, name: string, replace = false) => postJson<{ path: string }>(`${DESIGNER_API}/templates`, { path, name, replace }),
  /** RD-12.2: what the report wizard offers (the totals a field can have). */
  wizardOptions: () => getJson<import('./wizard').WizardOptions>(`${DESIGNER_API}/wizard`),
  /** RD-12.2: runs the report wizard on the saved report and saves what it makes. */
  wizard: (doc: Pick<DesignerDocument, 'path' | 'fileVersion' | 'lastModified'>, answers: import('./wizard').WizardAnswers) =>
    postJson<{ fileVersion: string | null; lastModified: number }>(`${DESIGNER_API}/document/wizard`,
      { path: doc.path, fileVersion: doc.fileVersion, lastModified: doc.lastModified, ...answers }),
  /** RD-0.2: save the document to its file; 409 (ApiError) when the file changed since it was opened. */
  save: (doc: DesignerDocument) => write('PUT', `${DESIGNER_API}/document`, { path: doc.path, fileVersion: doc.fileVersion, lastModified: doc.lastModified, document: sendable(doc), ...quickPart(doc.quickState) }),
  /**
   * CWBA-832: the first Save of a draft, to {target}. A refusal (403, or 409 for a file already there without replace)
   * comes back as an ApiError, so the Save dialog keeps the name and says why.
   */
  saveAs: (doc: DesignerDocument, target: string, replace: boolean) =>
    write('PUT', `${DESIGNER_API}/document/save-as`, { path: doc.path, target, replace, fileVersion: doc.fileVersion, lastModified: doc.lastModified, document: sendable(doc), ...quickPart(doc.quickState) }) as Promise<SaveAnswer & { path: string }>,
};

type SaveAnswer = { saved: boolean; fileVersion: string | null; lastModified: number };

async function write(method: 'PUT', url: string, body: unknown): Promise<SaveAnswer> {
  const res = await send(method, url, {
    body: JSON.stringify(body),
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
  });
  const text = await res.text();
  if (!res.ok) {
    let msg = text;
    try {
      msg = JSON.parse(text).error ?? text;
    } catch {
      /* plain text */
    }
    throw new ApiError(res.status, msg.startsWith('<') ? `${res.status} ${res.statusText}` : msg);
  }
  return JSON.parse(text) as SaveAnswer;
}

/** The report file itself, to edit in Report Designer 11.1 or later (the repository's download, as the user). */
export function downloadUrl(path: string): string {
  return `${CONTEXT}/api/repo/files/${pathId(path)}/download?withManifest=false`;
}

/** Read-only parts of a report (outermost only: what is inside one is read-only with it), with their reasons. */
export function readOnlyParts(root: DesignerElement): DesignerElement[] {
  const out: DesignerElement[] = [];
  const walk = (e: DesignerElement) => {
    if (e.readOnly) {
      out.push(e);
      return;
    }
    if (e.crosstab) return; // changed by its definition (RD-9.1)
    (e.children ?? []).forEach(walk);
    (e.subreports ?? []).forEach(walk);
  };
  walk(root);
  return out;
}

/** Where Report Designer's design view draws the report (RD-1.1): points, elements relative to their root band. */
export interface DesignLayout {
  bands: Record<string, { y?: number; height: number; fromStyle?: boolean }>;
  elements: Record<string, { band?: string; x: number; y: number; width: number; height: number }>;
  /** RD-10.1: the styles elements get from the stylesheet's rules, with the rule's selector. */
  ruled?: import('./styles').Ruled;
  ms: number;
}

/**
 * Asks again while the server is busy with this user's other requests (429, refused before it starts): it opens two
 * reports at a time for each user, and after a save the document, the canvas and the fields are all read again (CWBA-429).
 */
/** The longest Retry-After (seconds) a busy server may ask for and still be retried here; longer is a limit, not a moment (CWBA-1450). */
const RETRY_WITHIN = 3;

/** A refusal that says when to ask again (the Retry-After header, in seconds). */
class LaterError extends ApiError {
  retryAfter: number;
  constructor(status: number, message: string, retryAfter: number) {
    super(status, message);
    this.retryAfter = retryAfter;
  }
}

async function whenFree<T>(ask: () => Promise<T>, signal?: AbortSignal): Promise<T> {
  for (let wait = 200; ; wait *= 2) {
    try {
      return await ask();
    } catch (e) {
      if (!(e instanceof ApiError && e.status === 429) || wait > 3200 || signal?.aborted) throw e;
      // CWBA-1450: the assistant's hourly limit says when to ask again; retrying it only repeats the refusal
      if (e instanceof LaterError && e.retryAfter > RETRY_WITHIN) throw e;
      await new Promise((r) => setTimeout(r, wait));
      signal?.throwIfAborted();
    }
  }
}

export const sendJson = <T>(method: 'GET' | 'POST' | 'PUT', url: string, body?: unknown, signal?: AbortSignal): Promise<T> =>
  whenFree(() => sendOnce<T>(method, url, body, signal), signal);

async function sendOnce<T>(method: 'GET' | 'POST' | 'PUT', url: string, body?: unknown, signal?: AbortSignal): Promise<T> {
  // reads need no CSRF token; writes go through send(), which adds it
  const res = method === 'GET'
    ? await fetch(url, { credentials: 'same-origin', headers: { Accept: 'application/json' }, signal })
    : await send(method, url, { body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, signal });
  const text = await res.text();
  if (!res.ok) {
    let msg = text;
    try {
      msg = JSON.parse(text).error ?? text;
    } catch {
      /* plain text */
    }
    const shown = msg.startsWith('<') ? `${res.status} ${res.statusText}` : msg;
    const later = Number(res.headers.get('Retry-After'));
    throw later > 0 ? new LaterError(res.status, shown, later) : new ApiError(res.status, shown);
  }
  return JSON.parse(text) as T;
}

/** Layouts are asked for again as the author edits; the query's signal cancels one that is no longer wanted. */
/** A document as the server takes it: without a view's own fields (RD-6.1). */
export function strip(doc: DesignerDocument): DesignerDocument {
  if (!doc.focus && !doc.whole) return doc;
  const { focus: _f, whole: _w, ...rest } = doc;
  return rest;
}

export const layoutApi = {
  /** The stored report's layout. */
  stored: (path: string, signal?: AbortSignal, focus?: string) =>
    sendJson<DesignLayout>('GET', `${DESIGNER_API}/layout?path=${encodeURIComponent(path)}${focus ? `&focus=${encodeURIComponent(focus)}` : ''}`, undefined, signal),
  /** The layout of the current, unsaved document (RD-1.2); of one sub-report of it in that sub-report's tab (RD-6.1). */
  edited: (doc: DesignerDocument, signal?: AbortSignal) =>
    sendJson<DesignLayout>('POST', `${DESIGNER_API}/layout`, {
      path: doc.path, ...(doc.focus ? { document: strip(sendable(doc.whole!)), focus: doc.focus } : { document: strip(sendable(doc)) }), ...quickPart(doc.quickState),
    }, signal),
};

/** An element type as the engine describes it (RD-0.3); palette types carry Report Designer's insert defaults (RD-1.3). */
export interface ElementTypeInfo {
  name: string;
  label: string;
  description?: string;
  group?: string;
  hidden: boolean;
  /** RD-12.3: the engine keeps it for old reports; the inspections panel says so. */
  deprecated?: boolean;
  container: boolean;
  insertable?: boolean;
  paletteOrder?: number;
  /** The style keys the type has (paste format sets only those). */
  styles?: string[];
  /** The attributes the type declares (morph keeps only those the new type also has; the property sheet's rows). */
  attributes?: (Partial<import('./properties').AttributeInfo> & { namespace: string; name: string })[];
  defaults?: { attributes: Record<string, Record<string, DocValue>>; styles: Record<string, DocValue> };
}

export interface DesignerMetadata {
  locale: string;
  elements: ElementTypeInfo[];
  /** Every style key (RD-2.1: the property sheet's style rows), with its type, group and choices. */
  styles?: import('./properties').StyleInfo[];
  /** RD-5.2: the engine's expression types (functions and expressions) with their properties. */
  expressions?: ExpressionInfo[];
  /** RD-9.1: what a crosstab's measure can be added up with. */
  aggregations?: { class: string; label: string }[];
}

/** A field of the report (RD-1.9): a query column, a function or expression, or a parameter. */
export interface ReportField {
  name: string;
  /** The Java value type (java.lang.Integer, java.util.Date...). */
  type: string;
  /** environment: a system value (env::username, env::roles...; RD-4.3), labelled with what it holds. */
  source: 'table' | 'expression' | 'parameter' | 'environment' | string;
  label?: string;
}

/**
 * A report's data source as the document lists it (RD-3.1): id d0, d1… in the report's order; editable when the web
 * designer runs its type (its queries can be added, renamed and deleted); renamed maps a query's new name to its
 * stored one, so its text follows.
 */
export interface DataSource {
  id: string;
  class: string;
  label: string;
  queries: string[];
  editable: boolean;
  readOnly?: string | null;
  restricted?: boolean;
  renamed?: Record<string, string>;
  /** RD-3.2: an SQL data source's connection (never its password), query texts and scripts (read-only). */
  sql?: SqlSource;
  /** RD-3.3: a Metadata data source's domain, MQL, query builder forms and scripts (read-only). */
  mql?: MqlSource;
  /** RD-3.4: an MDX data source's catalog, mode, MDX and scripts (read-only). */
  mdx?: MdxSource;
  /** RD-3.5: a table data source's tables. */
  table?: { tables: Record<string, StaticTable> };
  /** RD-13.2: an XML data source's file and XPath queries. */
  xml?: XmlSource;
  /** RD-13.1: a PDI data source's transformations (administrators change them). */
  pdi?: PdiSource;
  /** RD-13.3: a sequence data source's generated rows. */
  sequence?: SequenceSource;
  /** RD-13.3: a CDA data source's file and queries (run by the server's own CDA plugin). */
  cda?: CdaSource;
  /** RD-13.3: an external data source (its table is handed over by the caller; no queries of its own). */
  external?: boolean;
  /** RD-13.4: a scriptable data source's language and scripts (administrators edit them while scripting is allowed). */
  script?: ScriptSource;
}

/** RD-13.4: the scripts of a scriptable data source: its language, start and end scripts, and one script per query. */
export interface ScriptSource {
  language: string | null;
  init: string | null;
  shutdown: string | null;
  queries: Record<string, string>;
}

/** RD-13.3: a generated sequence: numbers, true and false, or an array parameter's values; other kinds are read-only. */
export interface SequenceQuery {
  kind: 'number' | 'boolean' | 'array' | 'other';
  start?: string;
  step?: string;
  limit?: number;
  ascending?: boolean;
  trueFirst?: boolean;
  trueText?: string;
  falseText?: string;
  column?: string;
  label?: string | null;
}

export interface SequenceSource {
  queries: Record<string, SequenceQuery>;
}

/** RD-13.3: a CDA query: the CDA file's query id and the report fields given to its parameters. */
export interface CdaQuery {
  id: string;
  parameters: { field: string; name: string }[];
}

export interface CdaSource {
  path: string;
  /** Calls another server: kept as it is, read-only. */
  remote?: boolean;
  queries: Record<string, CdaQuery>;
}

/** RD-13.1: per query, a transformation file in the repository, its step, and the values it is given (formulas). */
export interface PdiQuery {
  kind: 'file' | 'other';
  file?: string;
  step?: string;
  arguments?: string[];
  parameters?: { name: string; formula: string }[];
}

export interface PdiSource {
  queries: Record<string, PdiQuery>;
}

/** RD-13.2: an XML file (one of the report's files, or an absolute repository path) and an XPath expression a query. */
export interface XmlSource {
  file: string;
  queries: Record<string, { xpath: string; legacy: boolean }>;
}

/**
 * RD-4.1: a report parameter as the document lists it. defaultValue is text (the engine's converters) or
 * {$array: [...]} for a multi-value parameter; attributes by namespace (the core ones are editable).
 */
export interface ReportParameter {
  name: string;
  class: string;
  valueType: string | null;
  mandatory: boolean;
  defaultValue?: string | { $array: (string | null)[]; of?: string } | null;
  query?: string;
  keyColumn?: string;
  textColumn?: string;
  multiSelect?: boolean;
  strict?: boolean;
  attributes?: Record<string, Record<string, string | null>>;
}

/** RD-4.2: one parameter of the parameter panel as a viewer sees it (ParameterPreview on the server). */
export interface PanelParameter {
  name: string;
  label: string;
  renderType: string | null;
  hidden: boolean;
  mandatory: boolean;
  multi: boolean;
  valueType: string;
  layout: string | null;
  visibleItems: string | null;
  list: boolean;
  /** A list's values from its query, run with the other parameters' values (cascading). */
  choices?: { value: string | null; label: string | null }[];
  /** The list has more values than the preview shows. */
  more?: boolean;
  /** The current value(s), as texts the server converts back to the parameter's type. */
  value: string[];
  /** Why the value isn't valid (not converted, not one of the choices, required). */
  error?: string;
  /** Why the list's query wasn't run (the data source rules, time, a failure). */
  note?: string;
}
export interface ParameterPanel {
  parameters: PanelParameter[];
  notes: string[];
  fileVersion?: string;
}

/** RD-4.2: the parameter panel for an edited parameter list and the viewer's values; queries are the saved file's (CWBA-1274: dataSources gives only the edited sources' query names). */
export const parametersApi = {
  preview: (req: { path: string; parameters: ReportParameter[]; values: Record<string, string | string[]>; dataSources?: { queries: string[] }[] }, signal?: AbortSignal) =>
    sendJson<ParameterPanel>('POST', `${DESIGNER_API}/fields/parameters`, { ...req, ...openQuick(req.path) }, signal),
};

/** RD-3.5: a static table: typed columns and rows of text values (null for none); the server converts them. */
export interface StaticTable {
  columns: { name: string; type: string }[];
  rows: (string | null)[][];
}

/** RD-3.4: a Mondrian or olap4j MDX source; the catalog is an approved Mondrian schema (its connection follows it). */
export interface MdxSource {
  family: 'mondrian' | 'olap4j';
  mode: 'banded' | 'denormalized' | 'legacy';
  catalog: string | null;
  cubeFile?: string | null;
  jndi?: string | null;
  connection: 'jndi' | 'jdbc' | 'other';
  texts: Record<string, string>;
  scripts: Record<string, string>;
  globalScript: string | null;
  /** RD-13.3: an olap4j source whose connection the server made from an approved catalog (its MDX can be edited). */
  serverMade?: boolean;
}

/** RD-3.3: Quick report's query, the builder's form of an MQL query (the server builds the MQL). */
export interface MqlQuery {
  domain: string;
  model: string;
  distinct?: boolean;
  columns: { column: string; category?: string; aggregation?: string }[];
  filters: { column: string; category?: string; op: string; values: string[]; combine?: 'AND' | 'OR'; aggregation?: string; param?: string }[];
  sorts: { column: string; category?: string; aggregation?: string; dir: 'ASC' | 'DESC' }[];
}
export interface MqlSource {
  domain: string;
  texts: Record<string, string>;
  /** Each query's builder form; null when the builder can't show it (edited as MQL). */
  builder: Record<string, MqlQuery | null>;
  scripts: Record<string, string>;
  globalScript: string | null;
}

/**
 * RD-3.2: an SQL source's connection. JNDI: a connection on the server (approved ones can be chosen). JDBC: embedded;
 * the password never comes from the server ("passwordSaved"); "password" is sent only to replace it, and URL secrets
 * show as ******** (the URL is kept unless it is changed).
 */
export interface SqlConnection {
  kind: 'jndi' | 'jdbc' | 'other';
  name?: string;
  driver?: string | null;
  url?: string;
  urlHidden?: boolean;
  user?: string | null;
  passwordSaved?: boolean;
  password?: string;
  class?: string | null;
}
export interface SqlSource {
  connection: SqlConnection;
  texts: Record<string, string>;
  /** Queries with a script (Groovy, JavaScript): shown, never changed on the web; the designer doesn't run them. */
  scripts: Record<string, string>;
  globalScript: string | null;
}

/** RD-3.1: the first rows of one of the stored report's queries, run with its parameter defaults. */
export interface QueryPreview {
  query: string;
  columns?: { name: string; type: string }[];
  rows?: (string | null)[][];
  more?: boolean;
  notes: string[];
  error?: string;
}

export interface ReportFields {
  fields: ReportField[];
  /** Data sources whose columns aren't listed, and why. */
  notes: string[];
  /** Why the query's columns couldn't be read (generic; the server log has the details). */
  error?: string;
  fileVersion?: string;
}

/** The stored report's fields, read as the signed-in user (RD-1.9). */
export const fieldsApi = {
  /** query: RD-3.1, another of the stored report's queries (the active query chosen before saving). */
  /** report: RD-6.1, a sub-report's id (its own fields, in its tab). */
  get: (path: string, signal?: AbortSignal, query?: string | null, report?: string) => {
    const quick = openQuick(path);
    if (quick.settings) return sendJson<ReportFields>('POST', `${DESIGNER_API}/fields`, { path, ...(query ? { query } : {}), ...(report ? { report } : {}), ...quick }, signal);
    return sendJson<ReportFields>('GET', `${DESIGNER_API}/fields?path=${encodeURIComponent(path)}${query ? `&query=${encodeURIComponent(query)}` : ''}${report ? `&report=${encodeURIComponent(report)}` : ''}`, undefined, signal);
  },
  /** RD-3.2: a query being written, run on its saved SQL source's connection. */
  test: (req: { path: string; source: string; query: string; text: string; builder?: MqlQuery; connection?: { kind: 'jndi'; name: string }; newSource?: DataSource }, signal?: AbortSignal) =>
    sendJson<QueryPreview & { mql?: string }>('POST', `${DESIGNER_API}/fields/test`, { ...req, ...openQuick(req.path) }, signal),
  preview: (path: string, query: string, signal?: AbortSignal, report?: string) => {
    const quick = openQuick(path);
    if (quick.settings) return sendJson<QueryPreview>('POST', `${DESIGNER_API}/fields`, { path, query, preview: true, ...(report ? { report } : {}), ...quick }, signal);
    return sendJson<QueryPreview>('GET', `${DESIGNER_API}/fields/preview?path=${encodeURIComponent(path)}&query=${encodeURIComponent(query)}${report ? `&report=${encodeURIComponent(report)}` : ''}`, undefined, signal);
  },
};

const FORMULA_API = `${DESIGNER_API}/formula`;
export const formulaApi = {
  /** RD-12.3: every formula of a report at once (at most 500), in order. */
  checkAll: (formulas: string[], signal?: AbortSignal) => sendJson<{ results: FormulaCheck[] }>('POST', `${FORMULA_API}/check-all`, { formulas }, signal),
  functions: (signal?: AbortSignal) => sendJson<FormulaCatalog>('GET', `${FORMULA_API}/functions`, undefined, signal),
  check: (formula: string, signal?: AbortSignal) => sendJson<FormulaCheck>('POST', `${FORMULA_API}/check`, { formula }, signal),
  /** Against the first row of the stored report's data. */
  evaluate: (formula: string, path: string, signal?: AbortSignal) => sendJson<FormulaResult>('POST', `${FORMULA_API}/evaluate`, { formula, path, ...openQuick(path) }, signal),
};

/** RD-2.4: a pattern applied to a sample the way the engine applies it when the report runs. */
export const formatApi = {
  preview: (req: FormatPreviewRequest, signal?: AbortSignal) =>
    sendJson<FormatPreview>('POST', `${DESIGNER_API}/format/preview`, req, signal),
};

/** RD-2.5: Quick report's conditional formatting rules, compiled for a designer element. */
export type ConditionalRule =
  | { kind: 'value'; op: 'GT' | 'GTE' | 'LT' | 'LTE' | 'EQ' | 'NEQ' | 'BETWEEN'; values: number[]; style: RuleStyle }
  | { kind: 'rank'; rank: { dir: 'top' | 'bottom'; n: number; percent: boolean }; style: RuleStyle }
  | { kind: 'scale'; scale: { low: string; high: string } }
  | { kind: 'icons'; icons: 'arrows' };
export interface RuleStyle { color?: string; background?: string; bold?: boolean; italic?: boolean }
export interface CompiledRules {
  styleExpressions: Record<string, { class: string; properties: { formula: string } }>;
  attributeExpressions: Record<string, Record<string, { class: string; properties: { formula: string } }>>;
  functions: { class: string; name: string; properties: Record<string, unknown> }[];
  note?: string;
}
export const conditionalApi = {
  compile: (req: { path: string; field: string; rules: ConditionalRule[]; group: string | null; groupFields: string[]; format: string }) =>
    sendJson<CompiledRules>('POST', `${DESIGNER_API}/format/conditional`, { ...req, ...openQuick(req.path) }),
};

export const metadataApi = {
  get: (signal?: AbortSignal) => sendJson<DesignerMetadata>('GET', `${DESIGNER_API}/metadata`, undefined, signal),
};

/** The designer's address with these reports open (the plugin's launcher, type=designer). */
export function designerUrl(paths: string[], active?: string): string {
  const qs = new URLSearchParams({ type: 'designer' });
  for (const p of paths) qs.append('path', p);
  if (active && paths.length > 1) qs.set('active', active);
  return `${CONTEXT}/api/repos/studio-reporting/reporting.new?${qs.toString()}`;
}

/** The reports a designer address opens, in order (only .prpt files), and the one in front. */
export function openFromUrl(search: string): { paths: string[]; active: string | null } {
  const qs = new URLSearchParams(search);
  const paths = [...new Set(qs.getAll('path').filter((p) => p.startsWith('/') && p.toLowerCase().endsWith('.prpt')))];
  const active = qs.get('active');
  return { paths, active: active && paths.includes(active) ? active : paths[0] ?? null };
}

/** Whether this address is the designer's. */
export const isDesignerUrl = (search: string) => new URLSearchParams(search).get('type') === 'designer';

/** Band types in the order Report Designer shows them, with their labels. */
const BAND_KEY = {
  'page-header': 'pageHeader',
  'report-header': 'reportHeader',
  'group-header': 'groupHeader',
  'details-header': 'detailsHeader',
  itemband: 'details',
  'details-footer': 'detailsFooter',
  'no-data-band': 'noData',
  'group-footer': 'groupFooter',
  'report-footer': 'reportFooter',
  'page-footer': 'pageFooter',
  watermark: 'watermark',
} as const;
/** Band types in the order Report Designer shows them, with their labels (in the user's language when read, CWBA-54). */
export const BAND_LABEL: Record<string, string> = Object.defineProperties({} as Record<string, string>,
  Object.fromEntries(Object.entries(BAND_KEY).map(([type, key]) => [type, { enumerable: true, get: () => t(`bands.${key}`) }])));

/** The root-level bands of a report in layout order (groups opened up), each with its group's fields. */
export function bands(report: DesignerElement): { el: DesignerElement; label: string; group?: string }[] {
  const out: { el: DesignerElement; label: string; group?: string }[] = [];
  const walk = (e: DesignerElement, group?: string) => {
    for (const c of e.children ?? []) {
      if (c.type === 'relational-group' || c.type === 'crosstab-group') walk(c, (c.fields ?? []).join(', ') || c.name || t('bands.group'));
      else if (c.type === 'group-data-body' || c.type === 'sub-group-body') walk(c, group);
      else if (BAND_LABEL[c.type]) out.push({ el: c, label: BAND_LABEL[c.type], group: c.type.startsWith('group-') ? group : undefined });
    }
  };
  walk(report);
  return out;
}

/** A number style (points) or null; negative values are percentages in the engine, shown as such elsewhere. */
export function points(v: DocValue | undefined): number | null {
  if (typeof v !== 'string') return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}
