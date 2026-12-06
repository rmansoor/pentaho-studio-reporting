# Spike: Studio Reports as a web replacement for Pentaho Report Designer

**Status:** accepted; in Jira as spike CWBA-208 (Done), epics CWBA-209 to CWBA-222 and stories CWBA-223 to CWBA-277, labels `studio-reports` and `prd-replacement`. Phases 0 to 2 are in release Helix 1.0 (MVP); phases 3 to 4 in Helix 1.1 (Next). (2026-12-05) **Asked for by:** the user, via the "Active sessions review" session: *"the reporting
feature is incomplete. I wanted the reporting to be as rich as the thick client application report-designer. Learn from
this UI and build the reporting studio that will be a web replacement of this tool."*

**Studied:**
- Report Designer 11.0.0.1-259, installed in `/Applications/Pentaho/design-tools/report-designer`, with its 36
  `samples/` and 4 `templates/`.
- The source in `~/Developer/pentaho-reporting`, at 697d592cd: the designer and the classic engine and its
  extensions. The numbers below come from the engine's own metadata (`meta-elements*.xml`,
  `meta-expressions*.xml`, `meta-datafactory*.xml`), LibFormula and the designer's action classes.
- Studio Reports on `main` (pentaho-studio-reporting 5d405e2): CWBA-87 to CWBA-104, CWBA-174 to CWBA-177 and
  CWBA-151, plus CWBA-201 (PR #30, in review).

**Screenshots:** none. The Report Designer desktop app wasn't driven for this spike. Instead, each area cites the
shipped sample that shows it, so anyone can open it in Report Designer. A per-area screenshot set can be added when
someone runs the app; story RD-0.7 makes the samples a test corpus anyway.

---

## 1. Summary

Studio Report today is a strong **Interactive Reports replacement**: a column/group/filter table builder on a metadata
model, compiled on the server into a Report Designer `MasterReport`. It is not a **Report Designer replacement**:
- it has no canvas, no free placement of elements and no bands to design;
- there is no general style or attribute editor, no report functions and no data sources beyond Metadata, approved SQL
  and Mondrian;
- it can't open a `.prpt`. "Save a copy for Report Designer" is one-way.

Of the 66 Report Designer features in the gap matrix (section 3), Studio Report has 16 done, 30 partial and 20
missing. Most of the missing ones are what makes Report Designer a designer:
- free layout on bands;
- any property and any expression;
- several data sources;
- opening a `.prpt`.

**Recommendation:** add a **document editor**, Studio Report Designer, that edits the report itself (the
`MasterReport` inside a `.prpt`) in the browser:
- **Server:** a lossless JSON projection of the report, driven by the engine's own metadata.
- **Browser:** a banded canvas drawn from server-computed geometry.
- **Generic editors:** property sheets built from that metadata, so the 56 element types and 99 style keys need no
  hand-written form each.

Keep today's `.xtable` builder as **Quick report**; it compiles to a `MasterReport` as now. Opening an `.xtable` in
the Designer converts it once (the existing `PrptExporter`). Round-trip is a hard requirement:
- any `.prpt` Report Designer 11 writes opens;
- what the web can't edit yet is shown read-only and saved untouched;
- a conformance suite of the 36 samples guards it.

**MVP (phases 0 to 2, 145 points in 40 stories, after the RD-1.1 prototype in section 8):**
- open, edit and save any `.prpt`;
- the banded canvas with the core elements;
- the generic property and style editor with expressions;
- the formula editor;
- SQL/JNDI, Metadata and Mondrian data sources with preview;
- parameters;
- groups and functions;
- sub-reports;
- paged preview and exports.

**Later phases:** charts' full editor, crosstab designer, stylesheets, resources and localisation, TOC/index,
templates and wizard, validator, and the remaining data sources.

---

## 2. What Report Designer has (feature inventory)

Counts are from the engine's metadata. "Sample" names a file under
`/Applications/Pentaho/design-tools/report-designer/samples/` that uses the feature.

### 2.1 Canvas and layout

| # | Feature | Notes | Sample |
|---|---|---|---|
| C1 | Banded layout | Report header and footer, page header and footer, group header and footer per group, details header, details and details footer, no-data band, watermark. Each band can be hidden, has a height, and has layout `canvas`, `block`, `inline`, `row`, `table`. | Inventory, Invoice Statements |
| C2 | Absolute positioning | `x`, `y`, `min-width`, `min-height` in points or as a negative percentage of the parent. | every sample |
| C3 | Snapping | Snap to grid (size configurable), snap to elements, guide lines from the rulers. | — |
| C4 | Alignment and distribution | Align left/center/right/top/middle/bottom; distribute 8 ways; make same size; arrange layers (top, up, down, bottom); move by one pixel or one grid step. | — |
| C5 | Rulers, grid, zoom | Fit page, fit width, zoom levels; show overlapping elements; element frames; alignment hints. | — |
| C6 | Structure tree | Report and Data tabs; drag to reorder or reparent; select elements in sync with the canvas. | — |
| C7 | Multi-select, copy and paste | Rubber band select, select in band, cut/copy/paste/duplicate, paste format, morph element type (label ↔ field). Copy and paste work across open reports. | — |
| C8 | Multiple open reports | Tabs; a sub-report opens in its own tab. | Sales Summary |
| C9 | Pagination controls | Page break before/after, avoid page break inside, orphans and widows. | Orphans Widows AvoidPagebreak |

### 2.2 Elements

The registry has 56 element types, 26 of them visible in the palette:
- **Fields and labels:** label, text-field, number-field, date-field, message.
- **Resources:** resource-label, resource-field, resource-message.
- **Images:** content (embedded image, or one from a URL), content-field (an image from data).
- **Shapes:** rectangle, ellipse, horizontal-line, vertical-line, band.
- **Sub-reports:** sub-report, both inline and banded.
- **Charts:** legacy-chart (the JFreeChart-based chart) and community-chart.
- **Sparklines:** bar-, line- and pie-sparkline.
- **Others:** simple-barcodes (21 symbologies), survey-scale, toc, index.
- **Crosstab:** a crosstab element with row, column and other groups, cells and headers.

Samples:
- Inventory uses 14 element types, including a barcode, toc, index and resource labels.
- XML controls JDBC has an inline sub-report.
- Every Charts sample has a chart.

### 2.3 Properties: attributes, style, formats

| # | Feature | Notes |
|---|---|---|
| P1 | Attribute editor | Every element has namespaced attributes such as `core:field`, `core:value`, `html:append-body` and `pdf:script`; the metadata gives their names, groups, types and editors. |
| P2 | Style editor | 99 style keys: font, size, bold, italic, underline, strikethrough, colors, borders per side, padding, alignment, wrap, overflow, line height, letter spacing, visibility, `invisible-consumes-space` and more. |
| P3 | Attribute and style expressions | A formula or expression on any attribute or style. This is how conditional formatting works in Report Designer. Income Statement has 22 style expressions; Inventory has 38. |
| P4 | Style inheritance and named styles | Elements inherit from their band and the report. The report has an internal stylesheet with style rules and element style classes. External `.prpti` style definitions also exist (sample External Style Definitions). |
| P5 | Format editor | Number and date patterns (`#,##0.00`, `yyyy-MM-dd`), message format (`$(field)` with formats), null value text, `if-null`. |
| P6 | Rich text | `text-format` html/rtf; Advanced HTML shows content inserted into HTML output. |

### 2.4 Data

There are 33 data factory types; 12 have editors in Report Designer:

| # | Data source | Engine class | Sample |
|---|---|---|---|
| D1 | JDBC (driver or JNDI) | SQLReportDataFactory | most samples |
| D2 | Pentaho Metadata (MQL editor) | PmdDataFactory | Order Status |
| D3 | OLAP / Mondrian: banded, denormalized, legacy | BandedMDX / DenormalizedMDX / LegacyBandedMDX DataFactory | Top N Analysis, Buyer Product Analysis |
| D4 | olap4j | Olap4J*DataFactory | — |
| D5 | Pentaho Data Integration (Kettle) | KettleDataFactory | — |
| D6 | Scriptable (JavaScript, Groovy and others via BSF) | ScriptableDataFactory | ScriptDataSource |
| D7 | Table (static data entered in the designer) | TableDataFactory | Pie |
| D8 | XML (XPath) | XPathDataFactory | XML controls JDBC |
| D9 | CDA | CdaDataFactory | — |
| D10 | External (from the server or the caller) | ExternalDataFactory | — |
| D11 | Sequence generators | SequenceDataFactory | — |
| D12 | Several queries per data source, several data sources per report, the active query, query timeouts and row limits | CompoundDataFactory | Sales Summary |
| D13 | Query parameters (`${param}`) and preview of a query's data in each editor | — | Advanced JDBC Data Source |

### 2.5 Parameters

| # | Feature | Notes | Sample |
|---|---|---|---|
| Q1 | Plain and list parameters | Value type, default value, mandatory, hidden, label, data format, timezone. | all |
| Q2 | 7 display types | drop-down, single and multi list, radio, checkbox, toggle buttons, text box, multi-line, date picker. | Product Sales (list, toggle), Scatter Chart Date Param (date picker) |
| Q3 | List values | Values and labels from a query, with "strict values" and "re-evaluate on change". | Inventory |
| Q4 | Cascading | A list's query uses other parameters. | Product Sales |
| Q5 | Default value formula and post-processing formula | — | Pentaho Internal Parameters |
| Q6 | System parameters | `env::username`, `env::roles` and more; output-target and auto-submit parameters. | Pentaho Internal Parameters |

### 2.6 Functions, expressions, formulas

- There are 122 expression types, 57 of them visible:
  - **Totals:** item, page and group sums, counts, averages, min, max, count distinct, percentage, and running and
    total versions of each.
  - **Page numbers:** page of pages.
  - **Row banding.**
  - **Lookups:** map string, resource bundle lookup.
  - **Message format.**
  - **Scripts:** BSF/BSH (BeanShell) scripts.
  - **Formula expressions and functions.**
  - **Triggers:** page footers, nested groups.
  - **Other:** hiding page bands for table exports, image rendering, index/TOC generators and others.
- **The formula editor:** LibFormula (OpenFormula) has 124 functions in 9 categories (math 28, text 29, information 21,
  date/time 19, logical 8, user-defined 11, database 6, rounding). The editor has a function browser and parameter
  help.

Samples: Invoice Statements uses 5 functions; Top N Analysis uses 3.

### 2.7 Groups, crosstabs, sub-reports

| # | Feature | Sample |
|---|---|---|
| G1 | Relational groups: nested, with group fields; sort is done by the query | Invoice Statements |
| G2 | Group header and footer options: repeat header, page break, keep together, sticky | Sales Summary |
| G3 | Crosstab: row, column and "other" groups, measures (cells) with aggregation, totals per level, headers | — (built with Insert crosstab) |
| G4 | Sub-reports, inline and banded, with import and export parameters; each has its own data source, groups and functions | Sales Summary (2), Inventory (2), XML controls JDBC (2) |

### 2.8 Charts

- **Types:** 22 legacy chart expressions: area, bar, bar-line, bubble, extended XY line, line, multi-pie, multi-plot,
  pie, radar, ring, scatter, stacked categorical, thermometer, waterfall, XY area, XY area-line, XY bar, XY line, and
  others.
- **Data:** 7 dataset collectors: category set, pivot category set, pie set, time series, XY, XY series, XYZ series.
- **Editor:** a two-sided chart editor (data on one side, chart properties on the other), with dozens of properties
  per chart (titles, legends, axes, label formats, series colors, 3D, stacking, and others).
- **Post-processing:** a script can adjust the chart after it is drawn (LineChartwPostProcessor-Marker).
- **Samples:** all 17 Charts samples.

### 2.9 Output and preview

| # | Feature | Sample |
|---|---|---|
| O1 | Paged preview (Swing) and flow preview; preview in a browser; preview as each export | all |
| O2 | Exports: PDF, Excel (XLS and XLSX), CSV, RTF, HTML (stream, paged, zipped), plain text, XML (table and paged) | — |
| O3 | Page setup: paper sizes including custom, orientation, margins, and printable area from a page definition | — |
| O4 | Report properties: output type lock, title, author, description, encoding, timezone, sandbox and visibility, `html: append header` | Advanced HTML |
| O5 | Drill-down links: a drill-down editor for links to another report (.prpt or .xaction) or to a URL, with parameters; a hyperlink formula; tooltip and window target | Sales Summary |
| O6 | Bursting | Not in Report Designer itself; it is done by the server (schedules) or by xactions. |

### 2.10 Publishing and repository

| # | Feature |
|---|---|
| R1 | Publish to the Pentaho repository (folder, file name, title, output type, lock, visible) |
| R2 | The `.prpt` bundle: `content.xml`, `layout.xml`, `styles.xml`, `datadefinition.xml`, `datasources/*.xml`, `dataschema.xml`, `settings.xml`, `meta.xml` and the manifest. Embedded resources (images, sub-reports, stylesheets) are stored in the bundle. |
| R3 | Resources and localisation: resource bundles with resource-label, resource-field and resource-message (sample Inventory); resources embedded in the bundle or referenced from the repository |
| R4 | Templates (4 shipped: cobalt, jade, maple, nickel) and the Report Wizard (choose data, layout, formatting) |

### 2.11 Tooling

| # | Feature |
|---|---|
| T1 | Undo and redo across every edit |
| T2 | Report validator, plus an inspections window: missing fields, overlapping elements, invalid formulas, deprecated elements, font problems |
| T3 | Expression browser and function browser; field selector (drag fields onto bands) |
| T4 | Preview of data and parameters inside each data source editor; clearing the data and Mondrian caches |
| T5 | Migration of old reports; anonymize report (for support) |

---

## 3. Gap matrix: Report Designer against Studio Report on main

**Legend:**
- **Done:** a Report Designer user wouldn't miss it.
- **Partial:** possible, but narrower.
- **Missing:** not possible today.

**What the `.xtable` model would need:** the change if we kept extending the `.xtable` spec and ReportCompiler (option
A in section 4). With the recommended option B, every row becomes "edit the `MasterReport` directly"; this column
shows how far A would have to stretch.

| Area | Feature | Studio today | Why | What the `.xtable` model would need |
|---|---|---|---|---|
| Canvas | C1 bands | Partial | Title, page header and footer as 3-slot token strips (CWBA-94); groups as header or column (CWBA-97); no report footer, details header or footer, no-data band, watermark or free band content | A band model with a list of elements per band |
| Canvas | C2 absolute placement | Missing | Columns flow left to right; only their width is set | Element `x`/`y`/`w`/`h` per band: in effect a new format |
| Canvas | C3–C5 snapping, alignment, rulers, zoom | Missing | No canvas | All new UI |
| Canvas | C6 structure tree | Missing | Columns, groups and filters strips only | New |
| Canvas | C7 multi-select, copy and paste | Missing | — | New |
| Canvas | C8 several reports open | Missing | One document per page | Tabs in the editor shell |
| Canvas | C9 page break, keep together, orphans | Partial | Group page break, keep together and repeat header (CWBA-97); no orphans or widows; nothing per element | Style keys per element |
| Elements | Label, text, number, date fields | Partial | One field per column in the details row; captions as headers | Free elements |
| Elements | Message field | Partial | Title tokens `{prompt:}` and `{field:}` (CWBA-176) only in the title, subtitle and bands | A message element |
| Elements | Resource label, field, message | Missing | No resource bundles | Resources (R3) |
| Elements | Image: embedded, URL, field | Partial | Logo in the title band only (CWBA-94) | Image element plus bundle resources |
| Elements | Rectangle, ellipse, lines, band | Missing | — | Free elements |
| Elements | Sub-report | Partial | Banded per row or group, from a saved `.xtable` on the same model (CWBA-102); no inline sub-report, no other data source, no export parameters | Sub-report element with its own data definition |
| Elements | Chart | Partial | 6 types (bar, stacked bar, line, area, pie, bar-line) in report or group header/footer (CWBA-98) | 22 types and the full property set |
| Elements | Sparklines | Done | Bar and line in total rows (CWBA-99); no pie sparkline | — |
| Elements | Barcode, survey scale | Missing | — | New elements |
| Elements | TOC, index | Missing | — | New elements plus generator functions |
| Elements | Crosstab | Partial | Rows, columns, measures and totals per column level (CWBA-100); no other groups, no cell formats per measure, no headers | Crosstab model |
| Properties | P1 attributes | Missing | Only what the `.xtable` exposes | A generic attribute map |
| Properties | P2 styles | Partial | Font, color, background, bold, italic, alignment per column (CellStyle); 4 templates | 99 style keys |
| Properties | P3 attribute and style expressions | Partial | Conditional rules (value, rank, scale, icons) compiled to style formulas (CWBA-95); no formula on an arbitrary property | Expression on any property |
| Properties | P4 named styles and stylesheets | Partial | Templates only | Stylesheet model |
| Properties | P5 format editor | Partial | Number formats (category, decimals, currency) and 3 date styles; no free patterns or null text | Pattern fields |
| Properties | P6 rich text, HTML | Missing | Inline HTML only for tokens (InlineHtml) | Attribute |
| Data | D1 JDBC/JNDI | Partial | Admin-approved SQL connections, a single SELECT (QueryGuard, CWBA-104); one query | Several named queries |
| Data | D2 Metadata (MQL) | Done | The core of Studio Report: a model picker, filters, HAVING (CWBA-175) and MQL view | — |
| Data | D3 Mondrian MDX | Partial | Approved catalogs, MDX with `Parameter()` (CWBA-104); banded only | — |
| Data | D4 olap4j, D9 CDA, D10 external, D11 sequence | Missing | — | New sources |
| Data | D5 PDI (Kettle) | Missing | Data-access datasets can stage a transformation (CWBA-78/197), but a report can't use one directly | Kettle source under the data-access transformation policy |
| Data | D6 scripting | Missing | Deliberately: arbitrary code on the server | Admin-only, if at all |
| Data | D7 static table | Missing | — | Small new source |
| Data | D8 XML (XPath) | Missing | — | New source (XXE-safe) |
| Data | D12 several queries and sources | Missing | One query per report; sub-reports reuse the model | A data definition with N sources |
| Data | D13 query parameters, data preview | Done | Prompts become MQL or `${}` parameters; the editor shows live data | — |
| Parameters | Q1–Q2 types and display | Done | 9 controls; multi values (CWBA-103) | — |
| Parameters | Q3 values from a query | Partial | From the same column's distinct values; no separate value/label query, no "strict" option | Value query and label column |
| Parameters | Q4 cascading | Done | `dependsOn` (CWBA-103) | — |
| Parameters | Q5 formula defaults, validation | Done | Formula default, required, min, max, pattern (CWBA-103) | — |
| Parameters | Q5 post-processing formula | Missing | — | Field |
| Parameters | Q6 system parameters | Partial | `{user}` band token; no `env::` in formulas | — |
| Parameters | Parameters from the address and links | Done | CWBA-201 | — |
| Functions | Totals (sum, count, avg, min, max, distinct) per group and report | Done | Summary per column (CWBA-87/97) | — |
| Functions | Running total, % of total or group, rank, difference | Done | Calculated columns (CWBA-96) | — |
| Functions | Formula column | Done | LibFormula formula with field references and errors at a position (CWBA-96) | — |
| Functions | Full function library and browser | Partial | Formulas accept any LibFormula function; no function browser or help | Formula editor UI |
| Functions | The other 50 expression types (row banding, page of pages, map string, message format, triggers, scripts and others) | Partial | Row banding via templates; page of pages via band tokens; the rest missing | Generic functions list |
| Groups | G1 relational groups, nested, sort | Done | Group strip, sort, page options (CWBA-97) | — |
| Groups | G2 header and footer options | Partial | Footer label, repeat, page break, keep together; no free header or footer content | Bands (C1) |
| Groups | G3 crosstab | Partial | See Elements | — |
| Groups | G4 sub-reports with parameters | Partial | Fields go in; nothing comes back out | — |
| Charts | 22 types and the full property sheet | Partial | 6 types, about 8 properties | — |
| Output | O1 paged preview | Done | Print layout = engine `html?page=N` (CWBA-89) | — |
| Output | O2 exports | Done | PDF, XLSX, RTF, HTML, CSV and .prpt (CWBA-88/91); no XLS, plain text or XML | Trivial to add |
| Output | O3 page setup | Partial | A4, Letter and Legal, orientation, margins (CWBA-93); no custom size | Custom size |
| Output | O4 report properties | Partial | Title, description; no output lock, encoding or HTML attributes | Attributes |
| Output | O5 drill-down | Done | To Studio content, .prpt or a URL with parameters (CWBA-101); no hyperlink formula or tooltip | Formula link, tooltip |
| Output | O6 bursting | Partial | Schedules with prompt values and alerts (CWBA-90/122) | Out of scope for the designer |
| Repository | R1 publish | Done | Save in the repository, in the Helix and classic consoles | — |
| Repository | R2 open a `.prpt` | Missing | Save as `.prpt` only (one-way, PrptExporter) | Impossible without option B |
| Repository | R3 resources and localisation | Missing | — | — |
| Repository | R4 templates and wizard | Partial | 4 templates and the model picker; no wizard | — |
| Tooling | T1 undo and redo | Done | Document history in the editor | — |
| Tooling | T2 validator and inspections | Partial | Formula and token errors only | — |
| Tooling | T3 expression browser, field selector | Partial | Field list with search; no expression browser | — |
| Tooling | T4 data preview, cache clear | Partial | Live data; no cache control | — |
| Tooling | T5 migration | Done in part | PIR import (CWBA-174); no `.prpt` import (needs R2) | — |

Every row above, counted ("done in part" counts as partial):

| Status | Rows | Share |
|---|---|---|
| Done | 16 | 24% |
| Partial | 30 | 45% |
| Missing | 20 | 30% |

All the missing areas, as one list:
- the canvas, free elements, the generic attribute and style editor, and expressions on any property;
- several data sources and queries;
- `.prpt` round-trip;
- resources and localisation;
- the chart editor beyond 6 types;
- crosstab details;
- TOC, index, barcodes, survey scale;
- the stylesheet model;
- the validator.

---

## 4. Architecture

### 4.1 The decision: extend the spec, or edit the report itself

| | **A. Keep `.xtable` → compile** | **B. Edit the `MasterReport` (`.prpt`) in the browser** |
|---|---|---|
| Opens any `.prpt` | No. Report Designer reports can't be mapped into a column-builder spec without loss. | **Yes**, by construction. |
| Round-trip with Report Designer | One-way only (today's Save as `.prpt`). | Both ways: Report Designer and the web edit the same file. |
| Feature coverage | Each Report Designer feature needs a spec field, a compiler branch and a UI. The spec grows into a second report format, and the 56 element types and 99 style keys each need a hand-written mapping. | Generic: the engine's metadata describes every element, attribute, style key, expression and data factory, so one property sheet covers them all. New engine features appear for free. |
| What the engine does | Compiles a spec to a `MasterReport` per run. | Parses and writes the bundle as Report Designer does (`ResourceManager` + bundle parser, `BundleWriter`). |
| Simplicity for business users | Best: the current column builder. | Report Designer level: a banded canvas. |
| Risk | Low per story, high in total: it never reaches parity. | The JSON projection and server geometry must be right (phase 0). |

**Recommendation: B for the Designer, and keep A as Quick report.**
- **Studio Report Designer** (`.prpt`, new) is the Report Designer replacement:
  - The server is the authority on the document. A metadata-driven serializer turns the `MasterReport` into a
    lossless JSON document and back: elements, attributes, styles, expressions, groups, data factories, parameters,
    sub-reports, and bundle entries by reference.
  - The browser edits that JSON with an operation log (undo/redo).
  - Save applies the JSON to the `MasterReport` and writes the bundle with `BundleWriter`. Bundle entries the editor
    didn't touch (images, stylesheets, sub-report files, anything unknown) are kept as they are.
- **Quick report** (`.xtable`, today's Studio Report) stays the fast path for business users and dashboards: the
  `xtable.tableData` bean, alerts, prompts from links and PIR import.
  - "Open in Report Designer" converts once, with the existing `PrptExporter`, and opens the result in the Designer.
    There is no conversion back; the UI says so.
- Both run on the same engine, exports, scheduling (`ReportOutput` and the background action already handle `.prpt`
  through the platform) and drill links.

### 4.2 The document model (phase 0)

- **`GET /designer/document?path=…`** returns the document's JSON:
  - `elements`: a tree, each node `{type, name, attributes:{ns:{name:value}}, styles:{key:value},
    attributeExpressions, styleExpressions, children}`. Values are converted with the engine's own value converters
    (`ConverterRegistry`), so dates, colors, enums and fonts round-trip as strings.
  - `dataDefinition`: data factories with their queries, parameters, functions and expressions.
  - `subreports`: inline in the tree.
  - `bundle`: a list of resource entries.
  - `version`: the repository file's version.
- **`GET /designer/metadata`** returns every element, attribute, style key, expression and data factory type, with
  label, group, value type, editor hint, deprecated and hidden flags, all localised from the engine's bundles.
  - The browser's property sheets, palette, expression list and data source list are built from this; none of them is
    hand-coded per type.
- **`PUT /designer/document`** applies the JSON and writes the bundle. It refuses if the version changed since it was
  opened (optimistic concurrency).
- **Preserved, not edited:** anything the web editor can't edit yet (an element type without an editor, a data factory
  without an editor) still round-trips through the generic JSON. It is shown read-only with "Edit in Report Designer".
- **Conformance:** a test opens and saves the 36 samples, the 4 templates and the Studio-exported `.prpt` files, then
  compares the reports (element tree, attributes, styles, expressions, data definition). The XML bytes aren't
  compared; the gate is "no model difference".

### 4.3 The banded canvas

- **Geometry comes from the server:** `POST /designer/layout` with the document (or just the changed band) returns
  each element's box per band, computed by the engine's layouter in design mode. Report Designer's own design view
  uses the same renderer.
  - Canvas-layout bands are exact on the client.
  - `block`, `inline`, `row` and `table` layouts need the server.
- **The browser draws** HTML boxes (positioned divs at zoom), not a bitmap: text is selectable, it is accessible, and
  hit-testing is easy. It shows field names in design mode, not data, as Report Designer does.
- **Edits are applied in the browser first** (move, resize, snapping, alignment), then re-validated by a debounced
  layout call. Bands get resize handles and collapse/expand.
- **Rulers, grid, guides and snapping** run client-side, in points, with the same defaults as Report Designer: a
  5-point grid and snapping on.

### 4.4 Editors on the web

- **Property sheet:** one generic component driven by the metadata.
  - Tabs: Style, Attributes, Expressions.
  - Each property shows its value, its inherited value (greyed) and an "ƒ" button for a style or attribute
    expression.
- **Formula editor:** reuses the LibFormula parser on the server (`/formula/parse`, `/formula/eval`, as in
  CWBA-96/103).
  - Function browser of the 124 functions by category, with their help text.
  - Field and parameter picker.
  - Errors at a position.
  - Live preview against the preview data.
- **Data source editors:** one per data factory type. The MVP has SQL/JNDI, Metadata, Mondrian and static table.
  - Each has a query list, a parameter list and a data preview.
  - **Security:** the same rules as today. SQL runs only on admin-approved connections, through the query guard
    (CWBA-104). Scripting and PDI are refused unless an administrator allows them, as with data-access transformations
    (#31).
- **Expression editor:** report functions as a list, with a metadata-driven property sheet per function.

### 4.5 Round-trip promise

1. **Opens:** any `.prpt` that Report Designer 9.4 to 11 writes and the server engine can parse.
2. **Saves without loss:** everything in the report model, plus bundle entries kept as they are. Not promised:
   - formatting of the XML inside the bundle;
   - Report Designer's design-time-only settings (`designer::` attributes are kept, but not edited).
3. **Edits:** grows by phase. What isn't editable is shown read-only and kept.

---

## 5. Phasing

| Phase | Goal | Contents (epics) | Size |
|---|---|---|---|
| **0. Foundation** | Open and save any `.prpt` without loss; metadata | RD-0 | 34 pts |
| **1. MVP canvas** | Design a banded report on the web | RD-1 canvas, RD-2 properties and formulas | 54 pts |
| **2. MVP data and logic** | Data, parameters, groups, functions, sub-reports, preview: a Report Designer user can do daily work | RD-3 data, RD-4 parameters, RD-5 groups and functions, RD-6 sub-reports, RD-7 preview and output | 57 pts |
| **3. Parity** | Charts, crosstab, stylesheets, resources, TOC/index, barcodes | RD-8 to RD-11 | 47 pts |
| **4. Productivity** | Wizard, templates, validator, the rest of the data sources | RD-12 to RD-13 | 31 pts |

**MVP = phases 0 to 2 (145 points, 40 stories).**
- It replaces Report Designer for SQL, Metadata and Mondrian banded reports with groups, functions, parameters,
  sub-reports and the standard elements.
- Charts open, render and are kept, and the 6 Quick report types can be edited; the full chart editor comes in
  phase 3.

---

## 6. Stories

Sizes are in points: 1 (hours), 2, 3, 5 (a few days), 8 (a week), 13 (more than a week; split before starting).
"Deps" are story ids.

### Epic RD-0: document foundation (phase 0) · CWBA-209

**RD-0.1 Report document JSON: read** (8) · CWBA-223
- **Does:** a server-side, metadata-driven serializer from `MasterReport` (parsed from a repository `.prpt`) to JSON:
  - the element tree with attributes, styles, attribute and style expressions;
  - groups, the data definition (factories, queries, parameters, expressions);
  - inline and banded sub-reports;
  - bundle entries by reference.
- **Acceptance:**
  - All 36 samples and 4 templates serialize.
  - Every attribute and style is present with its engine-converted string value.
  - Unknown element and factory types serialize generically.
  - Endpoint `GET /designer/document?path=`, with the repository read permission.
- **Deps:** none.

**RD-0.2 Report document JSON: write** (8) · CWBA-224
- **Does:** JSON → `MasterReport` → bundle via `BundleWriter`, keeping bundle entries the JSON doesn't own. Saves a new
  file or a new version, refusing on a version conflict.
- **Acceptance:**
  - Open and save, with no edits, of the corpus gives no model difference (RD-0.7).
  - Edits to an attribute, a style and an expression persist and reopen in Report Designer 11.
  - A conflict returns 409.
- **Deps:** RD-0.1.

**RD-0.3 Designer metadata service** (5) · CWBA-225
- **Does:** `GET /designer/metadata` lists element, attribute, style key, expression and data factory types (and
  their properties), with localised labels, groups, value types, editor hints, and deprecated and hidden flags.
- **Acceptance:**
  - 56 element types, 122 expressions (57 visible), 33 factories and 99 style keys are listed.
  - Labels match Report Designer's English.
  - Cached; under 200 ms warm.
- **Deps:** none.

**RD-0.4 Designer shell and file type** (5) · CWBA-226
- **Does:**
  - A `prpt.edit` perspective (Studio Report Designer) in Helix and the classic console.
  - New → Report (Designer).
  - Open a `.prpt` from Files.
  - Tabs for several open reports.
  - Doesn't change how the Pentaho report viewer opens `.prpt` for viewing.
- **Acceptance:**
  - A `.prpt` opens in the designer from both consoles.
  - The existing viewer still runs it.
  - Several reports open in tabs.
- **Deps:** RD-0.1.

**RD-0.5 Edit operations and undo/redo** (3) · CWBA-227
- **Does:** every edit is an operation on the JSON (set property, insert, delete, move, reparent), with undo/redo,
  dirty state and save.
- **Acceptance:**
  - 100 operations undo and redo to an identical document.
  - Ctrl+Z and Ctrl+Shift+Z work.
  - Leaving with unsaved changes asks first.
- **Deps:** RD-0.1.

**RD-0.6 Read-only fallback for unsupported parts** (2) · CWBA-228
- **Does:** elements and data sources without a web editor show as read-only boxes and list entries, with "Edit in
  Report Designer", and are saved untouched.
- **Acceptance:** a report with a TOC, a barcode and a scriptable source opens, saves and still works in Report
  Designer.
- **Deps:** RD-0.2.

**RD-0.7 Round-trip conformance suite** (3) · CWBA-229
- **Does:** a backend test opens and saves the corpus and compares the models.
- **Corpus:** the 36 samples, 4 templates, the Studio-exported `.prpt` files and the PIR corpus. It runs in CI with
  the server-ce jars.
- **Acceptance:** CI fails on any model difference; the report lists elements, attributes and styles that differ.
- **Deps:** RD-0.2.

### Epic RD-1: banded canvas (phase 1) · CWBA-210

**RD-1.1 Design layout service** (3, was 8 before the prototype) · CWBA-230
- **Does:** `POST /designer/layout` returns each band's element boxes for the document (or for one band), computed by
  the engine in design mode.
- **Acceptance:**
  - Canvas, block, row and inline bands match Report Designer's design view within 1 point on 10 samples.
  - Under 300 ms for a band.
- **Deps:** RD-0.1.

**RD-1.2 Band canvas rendering** (8) · CWBA-231
- **Does:**
  - Draws every band with its title, height and resize handle.
  - Collapse and expand; hidden bands greyed.
  - Elements are drawn as HTML boxes with their style (font, colors, borders), field names in design mode, and zoom.
- **Acceptance:**
  - Invoice Statements, Inventory and Income Statement render recognisably like Report Designer at 100% and 200%.
  - Resizing a band updates its height.
- **Deps:** RD-1.1.

**RD-1.3 Palette and insert** (3) · CWBA-232
- **Does:** a palette built from the metadata. Insert by click or drag into a band: label, text, number, date and
  message fields, image (embedded or URL), image field, rectangle, ellipse, lines, band.
- **Acceptance:** each type inserts with Report Designer's defaults and saves.
- **Deps:** RD-1.2, RD-0.5.

**RD-1.4 Select, move, resize** (5) · CWBA-233
- **Does:** click, shift-click and rubber-band selection; drag to move (also into another band); resize handles;
  arrow keys nudge by 1 point, shift+arrow by the grid step.
- **Acceptance:** moving or resizing 1 and 20 elements; moving between bands reparents; undo works.
- **Deps:** RD-1.2.

**RD-1.5 Grid, snapping, guides, rulers** (3) · CWBA-234
- **Does:**
  - Rulers in points, mm or inches.
  - A grid with snap to grid.
  - Snap to elements with alignment hints.
  - Guide lines dragged from the rulers.
  - Show overlapping elements.
- **Acceptance:** the same defaults as Report Designer (5 pt); each can be toggled and is remembered per user.
- **Deps:** RD-1.4.

**RD-1.6 Align, distribute, size, layer** (2) · CWBA-235
- **Does:** the 6 align, 8 distribute, same-size and 4 layer-order actions, plus morph (label ↔ field).
- **Acceptance:** each matches Report Designer's result on a test selection.
- **Deps:** RD-1.4.

**RD-1.7 Copy, cut, paste, duplicate, paste format** (2) · CWBA-236
- **Does:** a JSON clipboard that also works across reports in other tabs.
- **Acceptance:** pasting into another report keeps styles and expressions; pasted fields missing from the target are
  flagged.
- **Deps:** RD-1.4.

**RD-1.8 Structure tree** (3) · CWBA-237
- **Does:**
  - A Report tab and a Data tab.
  - Selection in sync with the canvas.
  - Drag to reorder or reparent.
  - Hide bands; context menus.
- **Acceptance:** every element in Inventory is reachable; reordering changes the z-order and saves.
- **Deps:** RD-1.2.

**RD-1.9 Field selector** (2) · CWBA-238
- **Does:** the query's fields, functions and parameters in a list. Dragging one onto a band makes a matching field;
  onto the details band, a field plus a header label.
- **Acceptance:** a number column becomes a number field; a date becomes a date field.
- **Deps:** RD-1.3, RD-3.1.

### Epic RD-2: properties, styles and formulas (phase 1) · CWBA-211

**RD-2.1 Generic property sheet** (8) · CWBA-239
- **Does:**
  - Tabs for Style and Attributes from the metadata, with typed editors (color, font, enum, length or percentage,
    boolean, text).
  - Inherited values shown.
  - Multi-select edits apply to every selected element.
- **Acceptance:** every visible style key and attribute of the 26 palette elements is editable and round-trips.
- **Deps:** RD-0.3, RD-1.4.

**RD-2.2 Formula editor** (5) · CWBA-240
- **Does:**
  - A function browser (124 LibFormula functions by category, with descriptions).
  - Field, parameter and function pickers.
  - Server parse with errors at a position.
  - Evaluation against the preview data.
- **Acceptance:** for Income Statement's 22 style formulas, each opens, validates and evaluates.
- **Deps:** RD-0.3.

**RD-2.3 Expressions on any property** (3) · CWBA-241
- **Does:** an "ƒ" button on every style and attribute opens the formula editor and stores an attribute or style
  expression. Properties with an expression are marked.
- **Acceptance:** conditional color and visibility work in the preview and in Report Designer.
- **Deps:** RD-2.1, RD-2.2.

**RD-2.4 Format editor** (2) · CWBA-242
- **Does:** number, date and message patterns with a live preview, and null text.
- **Acceptance:** the patterns in the Operational samples show the same text as Report Designer's preview.
- **Deps:** RD-2.1.

**RD-2.5 Conditional formatting shortcut** (2) · CWBA-243
- **Does:** Quick report's rules (value, rank, scale, icons) as a dialog that writes style expressions.
- **Acceptance:** the same results as CWBA-95 on a designer report.
- **Deps:** RD-2.3.

**RD-2.6 Report properties and page setup** (3) · CWBA-244
- **Does:**
  - Report title, author and description.
  - Output type lock, encoding, timezone.
  - HTML attributes.
  - Page setup with custom sizes and margins.
- **Acceptance:** each setting round-trips and changes the output as in Report Designer.
- **Deps:** RD-2.1.

### Epic RD-3: data (phase 2) · CWBA-212

**RD-3.1 Data sources panel and preview** (5) · CWBA-245
- **Does:**
  - A list of data sources and queries; add, rename, delete.
  - Set the active query.
  - A data preview grid with the first N rows, using the parameters' defaults.
- **Acceptance:** Sales Summary shows its queries; switching the active query changes the fields.
- **Deps:** RD-0.1.

**RD-3.2 SQL / JNDI editor** (5) · CWBA-246
- **Does:** a query editor with `${param}` support, a test run and preview, row limit and timeout.
- **Security:** only connections an administrator has approved (CWBA-104 allow-list); the query guard applies to
  authors who aren't administrators.
- **Acceptance:**
  - Advanced JDBC Data Source's query edits and runs.
  - A connection that isn't approved is refused with a message.
- **Deps:** RD-3.1.

**RD-3.3 Metadata (MQL) editor** (5) · CWBA-247
- **Does:** reuses the Quick report model picker, fields, filters and sort as an MQL query builder, plus raw MQL.
- **Acceptance:** Order Status's query opens and edits, and its result matches Report Designer's.
- **Deps:** RD-3.1.

**RD-3.4 Mondrian (MDX) editor** (3) · CWBA-248
- **Does:** catalog choice (approved catalogs), MDX text with `Parameter()`, banded or denormalized mode.
- **Acceptance:** Top N Analysis edits and runs.
- **Deps:** RD-3.1.

**RD-3.5 Static table source** (2) · CWBA-249
- **Does:** a grid editor for a table data factory: columns with types, rows.
- **Acceptance:** Pie's table edits and saves.
- **Deps:** RD-3.1.

**RD-3.6 Data source security review** (2) · CWBA-250
- **Does:** a threat review of the designer endpoints:
  - who may add or change data sources (authors only);
  - JNDI and driver connections versus the allow-list;
  - XXE in XML parsing;
  - script data sources refused by default.
- **Acceptance:** a written review and tests for each refusal.
- **Deps:** RD-3.2.

### Epic RD-4: parameters (phase 2) · CWBA-213

**RD-4.1 Parameter editor** (5) · CWBA-251
- **Does:**
  - Plain and list parameters.
  - All 7 display types plus multi-line and multi-value.
  - Value type and format, mandatory, hidden, default value or formula.
  - Values and labels from any query, "strict values" and re-evaluation.
  - Post-processing formula.
- **Acceptance:** every parameter in the 36 samples edits and round-trips.
- **Deps:** RD-3.1, RD-2.2.

**RD-4.2 Parameter preview and cascading** (3) · CWBA-252
- **Does:** a preview of the parameter panel as the viewer will see it, with cascading lists using other parameters'
  values.
- **Acceptance:** Product Sales' cascade works in preview.
- **Deps:** RD-4.1, RD-7.1.

**RD-4.3 System parameters** (1) · CWBA-253
- **Does:** `env::username`, `env::roles` and the other system values in the field picker and formulas.
- **Acceptance:** Pentaho Internal Parameters works.
- **Deps:** RD-2.2.

### Epic RD-5: groups and functions (phase 2) · CWBA-214

**RD-5.1 Group editor** (3) · CWBA-254
- **Does:**
  - Add, nest and reorder relational groups and their fields.
  - Header and footer options: repeat, page break, keep together, sticky.
  - Details header and footer, no-data band, watermark.
- **Acceptance:** Invoice Statements' groups edit; a new group adds its bands.
- **Deps:** RD-1.2.

**RD-5.2 Functions and expressions list** (5) · CWBA-255
- **Does:** add any of the 57 visible expression types, each with a metadata-driven property sheet (field, group,
  reset level and others). They appear in the field selector.
- **Acceptance:** Invoice Statements' 5 functions edit; a new group sum works in preview.
- **Deps:** RD-0.3, RD-2.1.

**RD-5.3 Quick functions** (2) · CWBA-256
- **Does:** right-click a numeric field to add a sum, count, average, min, max, % or running total for the group or
  the report, creating the function and its footer field.
- **Acceptance:** each creates the same function as Report Designer's wizard.
- **Deps:** RD-5.2.

### Epic RD-6: sub-reports (phase 2) · CWBA-215

**RD-6.1 Sub-report editing** (5) · CWBA-257
- **Does:** insert an inline or banded sub-report, and open it in its own tab with its own data, groups and functions.
- **Acceptance:** Sales Summary's two sub-reports open, edit and save inside the parent bundle.
- **Deps:** RD-0.4, RD-3.1.

**RD-6.2 Sub-report parameters** (2) · CWBA-258
- **Does:** import parameters (master field → sub-report parameter) and export parameters.
- **Acceptance:** an inline sub-report filtered by the master row works in preview.
- **Deps:** RD-6.1.

### Epic RD-7: preview and output (phase 2) · CWBA-216

**RD-7.1 Preview of the unsaved document** (3) · CWBA-259
- **Does:** `POST /designer/preview` renders the in-memory JSON paginated (`html?page=N`, as in CWBA-89), with
  parameters, in a split or full view.
- **Acceptance:**
  - Preview shows unsaved edits.
  - Paging, zoom and parameter entry work.
  - It matches Report Designer's PDF on 5 samples.
- **Deps:** RD-0.2.

**RD-7.2 Exports from the designer** (1) · CWBA-260
- **Does:** PDF, XLSX, XLS, CSV, RTF, HTML, plain text and XML.
- **Acceptance:** each downloads from the unsaved document.
- **Deps:** RD-7.1.

**RD-7.3 Drill-down and hyperlink editor** (3) · CWBA-261
- **Does:** a drill-down editor (Studio content, `.prpt`, URL, with parameters), a hyperlink formula, tooltip and
  window target.
- **Acceptance:** Sales Summary's links edit and work in preview.
- **Deps:** RD-2.3.

**RD-7.4 Open a Quick report in the Designer** (2) · CWBA-262
- **Does:** "Open in Report Designer" on an `.xtable` converts it with PrptExporter to a new `.prpt` and opens it.
- **Acceptance:** the converted report matches the `.xtable` output; the UI says the conversion is one-way.
- **Deps:** RD-0.4.

### Epic RD-8: charts (phase 3) · CWBA-217

**RD-8.1 Chart editor** (8) · CWBA-263
- **Does:** the two-sided chart dialog:
  - data: a collector function with its fields;
  - chart: a metadata-driven property sheet of the chart expression;
  - a live preview.
- **Acceptance:** the 17 chart samples open, edit and render as in Report Designer.
- **Deps:** RD-2.1, RD-7.1.

**RD-8.2 All chart types** (5) · CWBA-264
- **Does:** the 22 chart expressions with their type-specific properties (axes, 3D, stacking, series colors).
- **Acceptance:** each type is created from scratch and previews.
- **Deps:** RD-8.1.

**RD-8.3 Sparklines, barcodes, survey scale** (3) · CWBA-265
- **Does:** palette entries and property sheets for bar, line and pie sparklines, simple-barcodes (all symbologies)
  and survey-scale.
- **Acceptance:** Inventory's barcode edits; a pie sparkline works.
- **Deps:** RD-2.1.

### Epic RD-9: crosstab (phase 3) · CWBA-218

**RD-9.1 Crosstab designer** (8) · CWBA-266
- **Does:** insert a crosstab; row, column and other groups; measures with aggregation and format; totals per level;
  headers.
- **Acceptance:** a crosstab built on the web matches one built in Report Designer on the same query.
- **Deps:** RD-5.1, RD-2.1.

### Epic RD-10: styles, resources and localisation (phase 3) · CWBA-219

**RD-10.1 Stylesheet editor** (8) · CWBA-267
- **Does:** the internal stylesheet's rules and selectors, element style classes, external `.prpti` style
  definitions, and inherited values in the property sheet.
- **Acceptance:** External Style Definitions edits; a rule change restyles the matching elements.
- **Deps:** RD-2.1.

**RD-10.2 Bundle resources** (5) · CWBA-268
- **Does:** a resource list for the bundle (images, files): upload, replace, delete; images from the repository.
- **Acceptance:** an embedded image is replaced and kept on save.
- **Deps:** RD-0.2.

**RD-10.3 Localisation** (5) · CWBA-269
- **Does:** resource bundles (`.properties` per locale) in the bundle; resource-label, resource-field and
  resource-message elements; key picker; preview per locale.
- **Acceptance:** Inventory's resource labels edit; preview in German shows the German keys.
- **Deps:** RD-10.2.

### Epic RD-11: TOC and index (phase 3) · CWBA-220

**RD-11.1 Table of contents and index** (5) · CWBA-270
- **Does:** the toc and index elements, with their generator functions, levels and formats.
- **Acceptance:** Inventory's TOC and index edit and render.
- **Deps:** RD-5.2.

### Epic RD-12: templates, wizard, validator (phase 4) · CWBA-221

**RD-12.1 Templates** (3) · CWBA-271
- **Does:** New report from a template (the 4 shipped, plus `.prpt` files in a repository templates folder); save as
  template.
- **Acceptance:** the 4 templates create reports like Report Designer does.
- **Deps:** RD-0.4.

**RD-12.2 Report wizard** (8) · CWBA-272
- **Does:** the Report Designer wizard's steps: template, data source and query, layout (groups, fields), format.
- **Acceptance:** the wizard makes the same report as Report Designer's from the same answers.
- **Deps:** RD-3.1, RD-5.1, RD-12.1.

**RD-12.3 Validator and inspections** (5) · CWBA-273
- **Does:** an inspections panel for missing fields, invalid formulas, overlapping elements, deprecated elements and
  missing resources. Clicking an item selects the element.
- **Acceptance:** each inspection fires on a crafted report and is cleared when the report is fixed.
- **Deps:** RD-2.2, RD-1.8.

### Epic RD-13: more data sources (phase 4) · CWBA-222

**RD-13.1 PDI (Kettle) data source** (5) · CWBA-274
- **Does:** a transformation from the repository and its step, with parameters, under the data-access transformation
  policy (administrators choose the folder and refuse code steps, as in #31).
- **Acceptance:** a policy-compliant transformation runs; a non-compliant one is refused.
- **Deps:** RD-3.1.

**RD-13.2 XML (XPath) data source** (2) · CWBA-275
- **Does:** an XML file from the repository with XPath queries, parsed XXE-safe.
- **Acceptance:** XML controls JDBC's XPath query works; an external entity is refused.
- **Deps:** RD-3.1.

**RD-13.3 olap4j, CDA, external and sequence sources** (5) · CWBA-276
- **Does:** editors for the remaining standard sources.
- **Acceptance:** each creates a working query.
- **Deps:** RD-3.1.

**RD-13.4 Scriptable data source, admin-only** (3) · CWBA-277
- **Does:** script data sources, available only when an administrator allows scripting. Off by default.
- **Acceptance:** with scripting off, an existing report shows the source read-only and still runs (no change from
  today's viewer); with it on, ScriptDataSource edits.
- **Deps:** RD-3.6.

### Totals

| Phase | Stories | Points |
|---|---|---|
| 0 | RD-0.1 to 0.7 | 34 |
| 1 | RD-1.1 to 1.9, RD-2.1 to 2.6 | 54 |
| 2 | RD-3.1 to 3.6, RD-4.1 to 4.3, RD-5.1 to 5.3, RD-6.1 to 6.2, RD-7.1 to 7.4 | 57 |
| 3 | RD-8.1 to 11.1 | 47 |
| 4 | RD-12.1 to 13.4 | 31 |
| **All** | 55 stories | **223** |

The MVP (phases 0 to 2) is 145 points in 40 stories.

---

## 7. Risks and open questions

1. **Server-side design layout fidelity (RD-1.1).** Resolved by the prototype: see section 8.
2. **Lossless JSON for every attribute value type.** Some attributes hold objects: chart expressions, drill-down
   definitions, crosstab cell definitions. The fallback is to keep the original XML fragment for any value without a
   string converter. RD-0.7 tells us how often that happens.
3. **Concurrent editing in Report Designer and the web.** Optimistic version checks only; there is no locking. That is
   enough for now.
4. **Licensing and boundaries.** Everything used is the CE engine, already on the server (classic-core, the
   extensions, legacy charts).
5. **Scope of Quick report.** It stays. It is the dashboard, alert and PIR replacement path, and the simple entry
   point for business users.

---

## 8. RD-1.1 prototype result (CWBA-230, 2026-12-05)

**Verdict: go** for editing the `.prpt` in the browser, with geometry from the server.

**How Report Designer's design view gets its geometry.**
- It lays the report out with the engine itself: `DesignerReportProcessor`, a `StreamReportProcessor`, with a
  DESIGNTIME output processor.
- In DESIGNTIME mode, `ProcessState` swaps in `DesignTimeDataFactory`, so no query runs.
- It reads each element's `box.getX/Y/Width/Height` from the resulting `LogicalPageBox`
  (`TransferGlobalLayoutProcessStep` → `CachedLayoutData`) and draws from that.
- The 7 classes involved depend only on the engine. Copied with the package renamed, they compile unchanged against
  the :8090 server's 11.1 engine.

**The prototype** (`prototypes/design-layout/`, on branch `spike/CWBA-230-layout-prototype`):
- **Reference:** Report Designer 11.0.0.1-259's own classes and jars from the installed app, run headless.
- **Server candidate:** the same 7 classes (`server/src`) on the server's engine jars.
- **Shared dump** (`common/Dump.java.in`): every element's box in points, plus timing (3 warm-up runs, median of 5, and
  a fresh load plus layout).
- **Comparison:** `compare.py`, per element.
- **Run:** `run.sh ref|server <out> <list>`, over all 36 samples.

**Results**

| | Report Designer 11 (macOS) | Server port (macOS) | Server port (Linux container, 8 fonts) |
|---|---|---|---|
| Samples laid out | 36 / 36 | 35 / 36 | 35 / 36 |
| Element boxes compared | — | 708 | 708 |
| Within 1 pt of Report Designer | — | **708 (max Δ 0.000 pt)** | 702 (6 off by 5–12 pt, see below) |
| Warm layout, whole report | max 59.5 ms, mean 12.2 | max 63.5 ms, mean 13.1 | max 79.5 ms, mean 14.4 |
| Per root band | max 9.9 ms | max 10.6 ms | max 13.2 ms |
| Fresh load + first layout | max 124 ms | max 312 ms | max 471 ms |

**Against the bar:**
- **Within 1 point:** met on the 35 samples that ran: canvas, block, row and inline bands, 708 boxes.
- **Under 300 ms per band:** met by a factor of over 20. The slowest whole report (Invoice Statements, 75 boxes) lays
  out in under 80 ms. The fresh-load figure is a once-per-open cost.

**What didn't match, or wasn't laid out:**
- **Fonts on Linux.** The 6 differences are all in inline-layout bands, where a label is followed by a field sized to
  its text (Orphans Widows AvoidPagebreak, Buyer Product Analysis). The container had only 8 fonts, so the reports'
  fonts were substituted and the text widths changed. Every canvas-positioned element matched on Linux too. This is
  the same effect CI showed in CalcColumnsTest.
  - Consequence: the canvas matches what this server prints, which is the right target. To match an author's Report
    Designer exactly, the server needs the reports' fonts installed.
  - Plan: add a "fonts the report uses that the server lacks" inspection (RD-12.3), and say in RD-1.1 that design and
    output share the server's fonts.
- **Order Status** (a Metadata/PMD data source) doesn't parse in the standalone harness. The PMD module requires the
  Kettle data factory module, which doesn't start in a bare engine. On the platform it starts: Studio Report runs PMD
  on :8090. Inside the plugin this is a non-issue; it is part of RD-1.1's live check.
- **Unboxed elements are the same in all three runs.** They are empty or zero-sized bands: no-data band, details
  header and footer, empty group and page headers and footers, empty details, one zero-size line. Report Designer
  draws these from their own minimum height and style, and so will the canvas (RD-1.2). No element with content went
  without a box.
- **Not measured:**
  - **Sub-report tabs** (each sub-report laid out as its own root). Inline sub-report placeholders are boxed. This
    affects RD-6.1.
  - **Crosstabs:** none of the samples has one. This affects RD-9.1.
  - **A live check on :8090:** not needed for the verdict, and it would need a deploy, so not done.

**Changes to the plan:**
- **RD-1.1: 8 → 3 points.** The layout is the engine plus 7 ported classes. What remains is the endpoint, the JSON
  output (band-relative boxes plus empty bands' style heights), re-layout of one changed band, and the live check
  (including PMD).
- **RD-1.2:** unchanged (8). It now also draws empty bands from their style height.
- **RD-12.3:** unchanged (5). It adds a missing-fonts inspection.
- **Totals:** phase 1 59 → 54, total 228 → 223, MVP 150 → 145.

**Risks left:**
1. Font parity between authors' machines and the server, for inline and flowing layouts.
2. Sub-report and crosstab layout, measured when RD-6.1 and RD-9.1 start.
3. Parsing cost on very large reports: the cold open is up to 0.5 s; cache the parsed report per editing session.

*Note: the request named CWBA-232 for this prototype, but RD-1.1 is CWBA-230 (CWBA-232 is RD-1.3). The first
prototype commits say CWBA-232.*
