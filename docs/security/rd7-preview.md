# RD-7.1 preview of the unsaved document: security notes

**Story:** CWBA-259. `POST /designer/preview` runs a report the author is still editing. It must not run anything a
save would refuse, nor with more rights than the caller's.

| Risk | Control | Where | Test |
|---|---|---|---|
| Edits a save refuses | The preview makes the .prpt with the save's own code and previews that file. There is no second set of rules to keep in step. | `ReportPreview.edited` → `DocumentSave` | `ReportPreviewTest.refusesTheEditsASaveRefuses` |
| Edits by someone who can't save the file | A document with changes needs write access to the file (403). | `DesignerPreviewResource` | `DesignerPreviewResourceTest.editsNeedWriteAccess` |
| What the file already held (Report Designer, an upload) | The whole report is checked, sub-reports included: expression types, formulas that run queries, chart scripts, pre-processors. | `PreviewRules.check` | `ReportPreviewTest.refusesWhatTheFileAlreadyHolds` |
| Data sources | Queries the designer may not run for this user are taken out of the report before it runs (type, scripts, JDBC policy, approved connection or catalog, query guard). SQL connections are read-only. | `PreviewRules.confine`, `ParameterPreview.reason` | the same, `connectionsOnlyRead` |
| Another user's rights | The report runs on the request's thread. The designer's other queries (field list, data preview, parameter lists) now use a new thread each: the pooled threads they used kept the session of the user they were created for. | `PreviewRun`, `DesignerFields.start` | `QuerySessionTest` |
| Another user's rows | The engine's data cache is off for a preview. | `PreviewRules.confine` | |
| Server-side requests through images, DNS rebinding | The report can load only its own files and images through one loader, which resolves a host once, checks every address, connects to those addresses, and does so again for each redirect. | `PreviewImages`, `ImageValues.addresses` | `PreviewImagesTest` |
| Addresses the engine fetches without saying so (RD-8.3) | The null value of every element that draws content, such as a barcode's, is fetched like an image although its metadata says text. It takes the same addresses as an image, and neither it nor the content base takes a formula. On save and in the preview. | `ImageValues.fetched` | `DrawnElementsTest.whatTheServerFetchesIsCheckedOnEveryType` |
| Script in the page | The page comes back in JSON and shows in a sandboxed frame: no scripts, no windows, a policy that loads nothing. | `previewApi.framed` | `ReportPreview.test.tsx` |
| Load | 60 s, 10,000 rows a query, 100 columns a crosstab, 500 pages, 24 MB a page, 2 runs a user, one run a view; document size as for a save. | `PreviewRun`, `ReportPreview` | `rowsAndPagesAreLimited`, `CrosstabTest.aPreviewLimitsHowWideACrosstabGets`, `stopsAfterItsTime`, `aNewerPreviewReplacesTheOlderOneOfItsViewOnly` |
| Details in errors | An id; the cause is in the server log at DEBUG. | `DesignerPreviewResource` | `failuresDontLeak` |

## Notes

- **Crosstabs (RD-9.1)** are sub-reports in the engine, and a save still refuses new sub-reports. A new crosstab comes as
  a definition (fields, totals, measures), a query name and a name; the server makes its content, and a node with
  anything else is refused (`CrosstabTest.otherNewSubReportsAreStillRefused`). It has no data source of its own, so its
  query runs under the rules of the report's. Its aggregation is one of the engine's registered ones.
- **Crosstabs with empty cells (CWBA-436).** An engine without that fix can keep a thread busy for hours putting about
  100 columns in order, and nothing stops it. `CrosstabPaths` recognises such an engine and counts its steps
  beforehand: a preview shows fewer columns, an export is refused. The viewer and schedules have no such check; they
  need the fixed engine. An engine without the second fix can also print values under the wrong column: `CrosstabOrder`
  asks the engine for the order of the columns, and a preview or export that would come out wrong is refused.
- **Stopping a run** ends its report processor, database connections and downloads. It doesn't interrupt the thread:
  an interrupt during a repository read can close the repository's files for the whole server. A query that ignores
  both its time limit and a closed connection, and a Metadata or MDX query that ignores its time limit, keeps its
  thread until it returns.
- **Formulas** run as they will in the saved report, so one that builds a very long text uses that memory here too.
- **The viewer isn't changed.** Schedules, exports and the viewer still fetch linked images without this check.
