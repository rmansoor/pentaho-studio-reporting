# RD-3 data sources: security review

**Story:** RD-3.6, CWBA-250 (epic CWBA-212). **Date:** 2026-12-08.

**Scope:** everything RD-3 built in the web Report Designer:
- the data sources panel (#56);
- the SQL/JNDI editor (#57);
- the Metadata/MQL editor (#58);
- the Mondrian/MDX editor (#59);
- the table editor (#60);
- the QueryGuard quoting fix (#61);
- the engine's JDBC policy (rmansoor/pentaho-reporting #1 on `helix/11.1`, CWBA-298).

This review adds a test matrix for the gaps it found, plus the fixes listed under "Found and fixed".

## Threat model

The web designer turns a report author's browser into a client that edits `.prpt` files, which the server then runs. It also runs some queries directly, for the field list, preview, test runs, formula evaluation and top/bottom rules.

**Actors:**
- report authors: may edit a file, but are not administrators;
- viewers: run reports someone else wrote;
- administrators.

**What we protect:**
- the server: no code execution, no file reads, no outbound connections an author chooses;
- databases: only connections an administrator approved, read-only where the designer runs SQL;
- secrets: connection passwords, and secrets inside URLs;
- the server's availability: bounded work per request.

**The boundary:** every change arrives as a JSON document. `DocumentApplier`, `ReportData` and the per-type `*Sources` classes diff it against the file as stored and apply only what they allow. The browser never supplies a connection, a script, a class name or a value the server hasn't checked.

## Controls

| Area | Control | Where |
|---|---|---|
| Who may change data sources | Editing a file needs repository write access to it (the save is the user's own `updateFile`). Writing or changing SQL, MQL or MDX, a connection, a catalog or a mode needs the **Write Report Queries** permission (CWBA-104), on save and on every test run. Static tables and query names need only edit access to the report, since they reach no data. | `SqlSources.mayWrite`, `MqlSources.built/raw`, `MdxSources.writable`, `DesignerFields.test` |
| Which data sources | Only types the designer runs (`DesignerFields.QUERYABLE`: table, SQL, PMD, Mondrian and olap4j MDX) can be edited, renamed or deleted. Scripting, PDI, external and other sources are shown read-only and are never run. New sources may be SQL, Metadata, Mondrian or table only, and only after the report's own (at most 20 per save). Sources keep their stored id, order and type; the only type change allowed is between the three Mondrian kinds. | `ReportData`, `WebEditable.dataSourceReason` |
| JNDI and catalogs | Queries written on the web run only on **approved** JNDI connections and Mondrian catalogs (CWBA-104). The pickers list only approved names, a catalog brings its own data source, and the connection itself isn't editable on an MDX source. | `SqlSources.runnable`, `MdxSources.approved` |
| Embedded JDBC (CWBA-298) | `JdbcPolicy` (java.* only; the same class in the plugin and the engine): JNDI only, or a scheme allow-list with per-driver deny-lists plus a generic rule for options naming classes, factories, callbacks, interceptors, plugins or handlers. It also: allows only driver classes known per scheme; refuses `SQL_CONNECT`; refuses H2/HSQLDB file databases, and in-memory ones for non-admins; checks olap4j (`jdbc:mondrian` inner JDBC URL, `JdbcDrivers`, `DynamicSchemaProcessor`, server-file catalogs, XMLA over http(s)); double-URL-decodes option names. It is enforced by the **engine** for every server run (viewer, schedules, exports) and by the plugin on save and on every designer run. The mode comes from the engine's global configuration only, so a report can't carry its own. Desktop Report Designer sets `OFF`. | `sources/JdbcPolicy`, `ConnectionRules`, engine `DriverConnectionProvider` (core and olap4j) |
| Query guard (non-admins) | SQL: one SELECT/WITH; no `;`, comments or writes; `${…}` only for the report's parameters; file and command functions refused (FILE_READ, CSVREAD, LOAD_FILE, PG_READ_FILE, XP_CMDSHELL, OPENROWSET, …, however quoted); no backslashes, `E''`/`U&''` strings or dollar quoting. MDX: one SELECT, `Parameter()` only for declared parameters, no DRILLTHROUGH or cube writes, no backslashes. The guard is a safeguard; the boundary is the connection's database account, as the admin dialog says. | `sources/QueryGuard` |
| Read-only runs | Every SQL query the designer runs uses a read-only connection, in a transaction that is never committed and is rolled back on close; asking for a writable or auto-commit connection is ignored. | `ReadOnlyConnections` (an adapter to studio-common's `ReadOnlyJdbc`, CWBA-334) |
| Scripts | Per-query and global scripts (Groovy, JavaScript) are shown by language only; their code isn't sent. They can't be set, changed, removed or added on any source type. The designer doesn't run scripted queries (field list, preview, evaluation, top/bottom rows, test). | `SqlSources`, `MqlSources`, `MdxSources`, `ConnectionRules.scriptReason` |
| Secrets | Connection passwords are never sent ("saved", replace-only). Secrets in URLs are masked: `password=`, `pwd`, `token`, …, `user:pass@` and Oracle's `user/pass@`. A changed URL can't keep the mask. Mondrian's JDBC password and JNDI credentials aren't in the document. | `SqlSources.connection/redact`, `MdxSources.read` |
| XML | Raw MQL is parsed with DTDs and external entities off. PIR import and the `.prpt` parser are confined (existing tests). | `MqlSources.xml`, `DocumentIO`, `PirConverter` |
| Preview and test limits | At most 100 rows; values cut to 200 characters; binary values not sent; a 30 s time limit that cancels every child source; the per-user OpenLimit; generic errors with an id (details at DEBUG); nothing cached. Top/bottom rows read at most 50,000 rows, keeping only the needed columns. | `DesignerFields` |
| Parameter defaults | Only the stored report's defaults are used, never values from the browser. Default formulas go through `DesignerFormulas` (refused functions, size guards, bounded pool, 2 s limit); a refused one falls back to the stored default, with a note. List-parameter queries are never run. | `ParameterDefaults` |
| Bounds | Query text 20,000 characters (SQL, MDX); MQL 100,000; names 200; 200 queries per source. Tables: 100 columns, 10,000 rows, 200,000 values, 4,000 characters a value, 2,000,000 characters in all, types from a list, every value converted by the engine's converters. | the `*Sources` classes, `TableSources` |
| Approval storage | The CWBA-104 allow-list and the JDBC policy are kept on the server's file system (`system/studio-reporting-settings/sources.json`) and written only by the administrators' API. | `SourceRegistry` |

## Found and fixed

1. **File functions inside a SELECT (#57 review).** On an embedded H2 database the author is SA, so `SELECT FILE_READ('/etc/passwd')` read server files. Fixed: the function deny-list; embedded H2/HSQLDB for administrators only; read-only connections. (#57)
2. **Backslash quoting bypass (Studio Models review).** The guard treated only `''` as an escaped quote, while MySQL and PostgreSQL `E''` strings also take `\'`, so `SELECT 'a\'' , LOAD_FILE('/etc/passwd') , '' AS x` passed and MySQL ran LOAD_FILE. Fixed: backslashes, `E''`/`U&''` strings and dollar quoting are refused. (#61)
3. **The allow-list under `/etc` (semantic-model-editor-c9's finding).** The repository's create and publish permissions grant `jcr:write` on all of `/etc` (its magic ACEs), so any author could overwrite `/etc/studio-reporting/sources.json`, approve a connection or catalog for themselves, and then write queries on it. Admin-only saving didn't help, because the file was trusted on read. Fixed (this PR):
   - the allow-list now lives on the server's file system;
   - an old repository copy is imported once, only if its newest version's author is in the administrator role, and is never read again;
   - otherwise it is ignored, with a warning.
4. **Oracle URL credentials (this review).** `jdbc:oracle:thin:user/password@host` wasn't masked. Fixed (this PR).
5. **Table size (review of #60).** A total character budget per table (2 million). Fixed (this PR).
6. **Edits applied to copies (#56).** `CompoundDataFactory.get(i)` returns a copy, so edits must use `getReference(i)`. Fixed in #56 and noted here as a trap.

## Residual risks and notes

- **The guard is a deny-list.** It can't see what a database function called inside a SELECT does. The database account is the boundary: approve connections whose accounts are read-only and see only what every query writer may read. The admin dialog says so.
- **MQL conditions** are Pentaho metadata formulas, compiled to SQL by the metadata engine. They reach only the model's columns, with the model's own security. Raw MQL needs Write Report Queries.
- **Viewer runs of stored queries** aren't read-only; only designer runs are. A stored query is the report's own and runs as it always has. CWBA-298 still applies to it in the engine.
- **Other `/etc` users:** studio-dashboards keeps load-time queries under `/etc/studio-dashboards` (`LoadTimeQueries`). The same magic-ACE question applies there; reported to its owner.
- **Engine policy upgrades:** the default is `ALLOW_LIST`. A refused embedded connection fails its query with a clear message. JNDI reports, such as all the SteelWheels samples, are unaffected (live-checked on :8090).

## Test matrix

| Refusal | Tests |
|---|---|
| Data source changes need Write Report Queries | `SqlEditorTest.writingQueriesNeedsThePermissionAndPassesTheGuard`, `.newSqlSourcesFollowTheSameRules`, `.theTestRunUsesTheStoredConnectionAndTheRules`; `MqlEditorTest.builderEditsBecomeMqlOnTheServer`, `.newMetadataSourcesUseTheBuilder`, `.theTestRunBuildsOrChecksTheQuery`; `MdxEditorTest.writingMdxNeedsThePermissionAnApprovedCatalogAndTheGuard`, `.theTestRunUsesTheRules` |
| Sources the web doesn't run stay read-only; none can be added | `DataSourcesTest.sourcesTheWebDoesntRunAreKeptAsTheyAre`, `.badEditsAreRefused`; `DataSourceSecurityReviewTest.scriptingAndPdiSourcesCantBeAdded` |
| JNDI and catalogs must be approved | `SqlEditorTest.aConnectionThatIsntApprovedIsRefused`; `MdxEditorTest.theCatalogIsAnApprovedOneWithItsDataSource` |
| Embedded JDBC policy (plugin) | `JdbcPolicyTest` (7); `SqlEditorTest.embeddedConnectionsFollowThePolicyOnSave`, `.theDesignerDoesntOpenConnectionsThePolicyRefuses`; `MdxEditorTest.olap4jConnectionsFollowThePolicy` |
| Embedded JDBC policy (engine) | pentaho-reporting `JdbcPolicyTest` (8), `DriverConnectionProviderPolicyTest`, `JdbcPolicyDesktopTest` |
| Query guard | studio-common `SqlRulesTest` (the shared SQL rules, CWBA-334), `QueryGuardSharedRulesTest`, `SqlEditorTest`, `MdxEditorTest` |
| Read-only runs | studio-common `ReadOnlyJdbcTest`, `ReadOnlyConnectionsTest` |
| Scripts | `SqlEditorTest.scriptsAreShownNeverChangedAndNotRun`, `MqlEditorTest.scriptsAndTheDomainStayAsTheyAre`, `MdxEditorTest.theCatalogIsAnApprovedOneWithItsDataSource` |
| Secrets | `SqlEditorTest.passwordsNeverReachTheDocumentAndAreReplaceOnly`; `DataSourceSecurityReviewTest.oracleUrlPasswordsAreMasked`, `.mondrianJdbcPasswordsStayOnTheServer` |
| XML (XXE) | `MqlEditorTest.rawMqlIsChecked`, `.conditionsTheBuilderCantShowAreRawOnly`; `DocumentIOSecurityTest`; `PirConverterTest` |
| Preview limits | `DataSourcesTest.thePreviewShowsAtMostAHundredRows`, `.thePreviewRunsWithTheStoredParameterDefaults`, `.dataSourcesTheWebDoesntRunArentPreviewed`; `DesignerFieldsTest` (timeouts, generic errors, endpoint inputs) |
| Parameter defaults | `DataSourcesTest.defaultFormulasGoThroughTheFormulaRules` |
| Bounds | `DataSourcesTest.badEditsAreRefused`; `TableEditorTest.tablesAreBounded`, `.valuesGoThroughTheirTypesConverter`; `DataSourceSecurityReviewTest.aTableHasACharacterBudget`; `SqlEditorTest.rowLimitAndTimeoutAreBounded` |
| Approval storage | `SourceRegistryStorageTest` (4) |
