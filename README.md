# Studio Reporting

Pentaho Server plugin (`studio-reporting`) for ad-hoc reports on Pentaho Metadata models: the report
editor, the `.xtable` file type, server PDF/CSV export, scheduling with alerts and per-schedule
parameters, and compilation of reports to Pentaho Reporting (PRD) `MasterReport`s rendered through the
classic engine (epic CWBA-83).

## Part of the Studio plugin family

| Plugin | Repo | Owns |
|---|---|---|
| `analytics-studio` | `pentaho-analytics-studio` | Analysis (Analyzer replacement), `.xview`, Studio home page |
| `studio-reporting` | `pentaho-studio-reporting` | Reports (Interactive Reporting replacement), `.xtable`, Pentaho Reporting engine |
| `studio-dashboards` | `pentaho-studio-dashboards` | Dashboards (Dashboard Designer replacement), `.xboard` |

Shared code lives in `pentaho-studio-common` (a Java jar bundled into each plugin's `lib/`, and the
`@studio/common` web package linked as TypeScript source). Build it first:
`cd ../pentaho-studio-common/java && mvn -s ../../maven-config/settings.xml -Dpentaho.lib=… install`
and `cd ../pentaho-studio-common/web && npm install`.

## Build and deploy

```bash
./build.sh            # backend jar + web app -> dist/<plugin> (+ .zip); bundles studio-common
./deploy.sh           # copy into PENTAHO_SYSTEM (default ~/Downloads/pentaho-server/pentaho-solutions/system)
WEB_ONLY=1 ./deploy.sh  # web-only changes: no restart needed
```

`build.sh` reads `PENTAHO_LIB` (default the ~/Downloads/pentaho-server 11.1 install) and detects the
platform and Jackson versions from it. plugin.xml, Spring or jar changes need a server restart.

## REST API (`/pentaho/plugin/studio-reporting/api`)

| Path | What |
|---|---|
| `GET meta/models`, `GET meta/model`, `GET meta/values`, `POST meta/query` | Metadata models and queries (also used by studio-dashboards for report widgets and "report model column" filters) |
| `POST report/render/{pdf\|xlsx\|rtf\|csv\|html\|prpt}` | Compile the report (`{"file": …, "params": {…}}`) and render it through the Pentaho Reporting engine (CWBA-88). `html?page=N` returns one page of the paginated layout with an `X-Page-Count` header; plain `html` is the whole report. `prpt` returns the bundle for Report Designer. Every editor export uses this. |
| `POST report/save-prpt` | Save the report as a Report Designer file next to its `.xtable` (`{file, params, path}`); one-way copy, the `.xtable` is never written (CWBA-91). The domain's XMI is embedded when all its connections are JNDI, so Report Designer previews without edits; the bundle is stamped `<major>.0.0` so any Report Designer of the server's major version opens it. |
| `GET quick-report/conversion?path=` | What a saved `.xtable` would lose as a `.prpt` (`{notes}`); runs and writes nothing (CWBA-262) |
| `POST quick-report/conversion` | `{path, target}`: converts a saved `.xtable` to a new `.prpt` for the web Report Designer; 409 if the target exists, and the `.xtable` is never written (CWBA-262) |
| `GET system/status` | Health; (re)registers `.xtable` |

## Report queries on approved sources: security (CWBA-104)

- **Who:** writing SQL or MDX for a report needs the **Write Report Queries** permission
  (`org.pentaho.studio.reporting.writeQueries`), which administrators assign to roles in Administration >
  Users & Roles. Creating content is not enough. Everyone else only runs the query saved in a report they can read.
- **The boundary is the database account.** Allowing a connection lets everyone with the permission read
  everything its account can see. Use a read-only account limited to the data those people may read.
- **The query checks are a safeguard, not the boundary.** Studio accepts one SELECT with bound parameters, and
  opens the connection read-only with a row limit and timeout. The SQL check reads the statement's text, so it
  can't stop a database function with side effects inside a SELECT (PostgreSQL `pg_sleep`, `dblink_exec`; H2
  `CSVWRITE`; HSQLDB file functions).
- **Saved `.prpt` copies** use the plain JNDI connection, as every `.prpt` does: Pentaho's own viewer and scheduler
  run the query without Studio's read-only setting, row limit and timeout. The save dialog says so.
- **Upgrading (release note):** on an existing server nobody but administrators has Write Report Queries
  after the upgrade, so authors who wrote SQL or MDX before (any content creator could) can no longer write or
  change queries until an administrator grants the permission to their role. Their saved reports keep running.
- **Upgrading from a version before CWBA-250 (RD-3.6):** an administrator may have to approve the report
  connections and Mondrian catalogs again. Open **Report data sources**, choose them, and save once.
  - **Why:** the approved list used to be kept in the repository, at `/etc/studio-reporting/sources.json`. There,
    the repository's create and publish permissions let any author rewrite it and approve a connection for
    themselves. It now lives on the server's file system, at
    `pentaho-solutions/system/studio-reporting-settings/sources.json`. Only the administrators' API writes it, and
    plugin redeploys leave it alone.
  - **The old list is imported once,** and only when the repository shows that an administrator wrote it last.
    When it can't show that (for example, no author is recorded or versioning is off, as after a move to Oak), the
    list isn't carried over. The server then logs it at ERROR, and Report data sources shows a notice to
    administrators until they save the list. Check each entry before saving it again: one may have been added by
    someone else.

## Web Report Designer (epic CWBA-209, in progress)

A browser editor for Report Designer reports (`.prpt`), next to Studio Report's `.xtable` builder. Design:
`docs/spikes/prd-replacement.md`. Its API is under `/designer`:

- `GET /designer/document?path=` — a `.prpt` as the designer's JSON document, read as the signed-in user. Parsing is
  confined to the file itself: nothing it references by `file:`, `http(s):` or `res:` is loaded.
- `PUT /designer/document` — saves an edited document (409 if the file changed since it was opened).
- `GET /designer/metadata` — element, style, expression and data source types from the engine's metadata.

- **Report Designer version (release note):** the server writes reports with its own reporting engine (11.1) and
  stamps them with that version, as Report Designer does when it saves. Report Designer **11.0** refuses files stamped
  by a newer version ("created with Pentaho Reporting 11.1"), so a report saved from the web designer, or exported with
  Studio Report's **Save a copy for Report Designer**, opens in Report Designer **11.1** or later. Authors who still use
  Report Designer 11.0 need to upgrade before editing such files on the desktop.

## Beans other plugins use

- `xtable.backgroundExecution` — scheduler action.
- `xtable.tableData` — `BiFunction<String,String,String>` (report JSON, parameter JSON → table JSON), the
  studio-common cross-plugin contract; studio-dashboards renders report widgets in dashboard PDFs with it.

## Report compiler (`prd/ReportCompiler`)

wizard-core generates the detail rows; groups, group headers, per-group summaries, the grand total and
the column header (page header) are plain engine elements, so a saved `.prpt` opens in a stock Report
Designer. Templates (Clean, Banded, Compact, Corporate) are band styles; prompts become MQL `[param:x]`
parameters bound to report parameters. Tests boot the engine (surefire `additionalClasspathElements`).

## Output parity suite (CWBA-92)

One command checks that the Pentaho Reporting engine produces the same report as the pre-engine table renderer
(`POST report/table`, which dashboards still use): every saved `.xtable` on the server, in CSV, XLSX, HTML and
PDF. It compares group headers in order, every data row cell by cell (numbers as numbers, dates as dates) and the
grand total; engine-only per-group summary rows are expected from the report spec. A failure prints the report,
the format and the first differing row, and the exit code is 1.

```sh
python3 scripts/parity.py                                   # all reports on http://localhost:8090/pentaho
python3 scripts/parity.py --folder "/home/admin/Studio split test" -v
PENTAHO_URL=http://host:8080/pentaho PENTAHO_PASSWORD=… python3 scripts/parity.py --format csv --format xlsx
python3 -m unittest discover -s scripts                     # offline self-tests of the comparison
```

Standard library only; PDF needs `pdftotext` (poppler) and is skipped without it. The fixture server is the
:8090 sample server (Steel Wheels); its test reports live in `/home/admin/Studio split test`.


<!-- CWBA-1318 probe: docs-only change, do not merge -->
