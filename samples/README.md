# Example reports

Seven reports made entirely in the web Report Designer (CWBA-379) on the two sample datasets, using their Metadata
models. No desktop Report Designer and no hand-written XML. They are plain `.prpt` files, so the desktop Report
Designer opens them too.

| Dataset | Report | What it shows |
|---|---|---|
| Meridian Health (`healthcare.xmi`) | Encounter Summary | Encounters grouped by region and facility, a line per department, with totals; parameter Year. |
| | Lab Results Review | Landscape list of lab results that need attention; parameters for category (cascading to tests), flags and a date range; conditional colours. |
| | Patient Sheet | One page about one patient: a details card, a barcode and the list of visits; parameter MRN. |
| Flowboard SaaS (`saas.xmi`) | MRR Review | Monthly recurring revenue on one page: three summary figures, two charts, and a table with small charts in each row; parameter Year. |
| | Support Tickets | One customer's tickets grouped by priority, with the count within the service level; parameter Account. |
| | Customer Health | Survey scores (0 to 10) per customer, each linking to its Support Tickets; parameter Segment. |
| | Chart Gallery | All 17 chart types on the same four rows of data. |

## Where they run

The server ships the same files as samples under `/public/Meridian Health/Reports` and
`/public/Flowboard SaaS/Reports` (pentaho-platform `assemblies/pentaho-samples`, CWBA-445). The copies there are the
source of truth: when one changes, copy it here too. `SampleReportsTest` fails when a file is added or removed here.

To run them you need the server's healthcare and saas sample data; the reports reach it only through the Metadata
models, with no connection details of their own.

## What the test checks

`backend/src/test/java/com/crosswalkdata/studio/reporting/designer/SampleReportsTest.java` opens each file the way the
desktop Report Designer does (a default resource manager, reading the file by name), without a database, and checks:

- the report's query is one of its Metadata source's queries, on that dataset's model;
- every element has a type the engine knows and none is deprecated; every function is registered;
- saving it with the engine's bundle writer and opening it again keeps every element and function;
- the web designer opens it with no part read-only.
