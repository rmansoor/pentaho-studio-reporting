# Studio Report: user guide

Studio Report replaces Interactive Reports. You build table reports by dragging a reporting model's fields into
columns, groups and filters, then save the result as a report (`.xtable` file). You can view it, print it through
the Pentaho Reporting engine, export it, schedule it, or put it on a dashboard.

The other Studio tools have their own guides:

| Tool | What it's for | Guide |
| --- | --- | --- |
| Data access | Connections and datasets, which become reporting models | `data-access/docs/user-guide.md` |
| Studio Analysis | Charts and pivot tables on a cube (`.xview`) | `pentaho-analytics-studio/docs/user-guide.md` |
| Studio Report | Table reports on a reporting model (`.xtable`) | this page |
| Studio Dashboard | Dashboards built from analyses and reports (`.xboard`) | `pentaho-studio-dashboards/docs/user-guide.md` |

## Starting a report

There are three ways to start:
- In the Helix console (`/pentaho/console`), choose **New → Studio Report**.
- In the classic user console, choose **File → New → Studio Report**.
- Open an existing `.xtable` file from **Files**.

A new report asks which reporting model to use. Reporting models come from datasets and from Pentaho Metadata
domains that you have permission to see.

![The New menu in the Helix console](images/console-new-menu.png)

## The editor

![Editing a report: total and quantity by product line](images/report-edit.png)

The left panel has three tabs:

- **Data** lists the model's fields by category. Text fields are marked **A**, numbers **#** and dates with a clock.
  **Find a field** searches them, and **Add calculated column** adds a column from a formula.
- **Format** styles the report: fonts, colors, alignment, number and date formats, and conditional rules (for
  example negatives in red, a color scale, or the top 10% in bold).
- **General** sets the title and subtitle, the **Template** (Clean, Banded, Compact or Corporate), the row limit,
  **Remove duplicate rows**, row numbers, rows per page, the grand total row, and page setup for printing (paper size,
  orientation, page numbers).

The report itself is the canvas on the right:

- Drag fields into the column strip to add columns, and drag the chips to reorder them. Click a column header to
  sort by it.
- **Groups**: drop a field here to group rows by it, with a total for each group.
- **Filters**: drop a field here to filter it. A filter can also be a **prompt**, which asks for the value each time
  the report is viewed. Prompts can be a drop-down, a list, radio buttons, check boxes, toggle buttons or a date
  picker, can allow several values, and can cascade (a prompt's values depend on another prompt's choice).

A filter's **Filter on** choice says what it compares: **Each row's value**, or a total, average, count, distinct count,
minimum or maximum per row of the report. A filter on a total keeps the report rows whose total matches, after the row
filters; it is joined to the others with AND. A filter saved without a choice compares each row's value.

Each column's menu sets its **Aggregation** (sum, average, count, count distinct, min, max) and its **Summary** at
group and report level. It can also add a calculation: running total, % of group or report total, rank, or the
difference from the previous row.

An averaged or distinct-counted column has no total made from the report's rows, because adding up or averaging
averages gives a wrong figure. Set its summary to the same aggregation (**Average** for an average, **Count distinct**
for a distinct count) to show the database's own figure over all the rows each group covers. The report asks the
database once per group level and once for the grand total. The totals stay empty when the report's rows were cut
short, when a filter compares an aggregated value, or for SQL and MDX sources, whose columns aren't aggregated.
PDF, Excel, CSV and the other exports show them too. There the database is asked once per group, so only the first
100 groups at each level get these totals and later ones stay empty; the grand total is always filled in. Exports
also leave them empty for groups by a date.

The status bar shows the row count and how long the query took. **View query** shows the query that runs, for
people who know MQL.

## Viewing, printing and exporting

**View** hides the editor so the report can be read. Prompts appear at the top.

![Viewing a report: the latest orders, newest first](images/report-view.png)

**Print layout** shows the report paginated by the Pentaho Reporting engine, exactly as it will print.

**Export** offers these formats:
- **PDF (server)**;
- **Excel (.xlsx)**, where page breaks also start a new sheet;
- **Word (.rtf)**;
- **Web page (HTML)**;
- **CSV (data)**;
- **Print (browser)**;
- **Save a copy for Report Designer (.prpt)…**, a copy you can keep refining in Pentaho Report Designer.
- **Open in Report Designer…**, which converts the report and opens it in the web Report Designer (see below).

**Import Interactive Reports…** turns an existing Interactive Report (`.prpti`) into a Studio Report.

## Scheduling

The schedule button runs the report on a timetable and saves the output (PDF or CSV) to a folder. Each schedule can
set its own prompt values. A schedule can also have an alert, which delivers the report only when a condition on its
data is met. Scheduled runs appear in the console under **Schedules**.

## Report Designer files

Studio Report and the web Report Designer (coming in a later release) both work with Pentaho Report Designer
(`.prpt`) files. Files the server saves are stamped with the server's reporting version (11.1), as Report Designer stamps
the files it saves. **Report Designer 11.0 can't open them**; use Report Designer 11.1 or later. This applies to
**Save a copy for Report Designer** today, and to every save from the web Report Designer.

The web Report Designer opens, previews, exports and saves reports of up to 50 MB, and up to 200 MB unpacked (a `.prpt`
is a packed file). A larger report can't be used there, and the message says which limit it is over. Real reports are far
below: the samples unpack to less than 1 MB, and pictures unpack to about their packed size. An administrator can change
the limits with system properties: `helix.prpt.maxUnpackedMB` (200), `helix.prpt.maxEntries`, the most files inside a
report (10000), and `helix.prpt.maxRatio`, how many times larger one file in a report may get unpacked (100). The same
limits apply when the server imports a `.prpt`.

### Fields on the web Report Designer's canvas

A field on the canvas shows its column's name from the data model, such as **Total Charges**, once the Data tab has
read the report's fields. Hover over it to see the field's id, such as `LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM`.
A field without a name shows its id.

That text stays on one line and is cut off at the field's edge, so the canvas draws the field and its band at the
height they print with. Labels and messages wrap as they print. The saved report, the preview and the exports aren't
affected.

### Opening a Quick report in the web Report Designer

**Export → Open in Report Designer…** makes a new Report Designer report (`.prpt`) from a saved Quick report
(`.xtable`) and opens it. Use it when a report needs something the Quick report editor can't do.

- **It is one-way.** A Report Designer report can't be turned back into a Quick report.
- **The Quick report stays as it is.** Dashboards, links and schedules keep using it.
- **Nothing is replaced.** If a file with that name is there already, choose another name.

The new report prints the same as the Quick report did when it was converted. Some things can't carry over, and the
dialog lists the ones in your report before you convert:

| In the Quick report | In the new report |
|---|---|
| A prompt's list of choices, its checks, and prompts that depend on each other | A plain box for the value |
| A prompt whose default is a formula | The value it had when you converted |
| A prompt without a saved value | No prompt and no filter. Save a value first to keep it |
| A prompt on a date, or with *contains*, *between* and similar | A fixed filter with the saved value |
| The date, the user and the filters in page headers and footers | Fixed text |
| Top/bottom formatting, and colour scales or icons on calculated columns | Limits from the data on that day |
| Sub-reports and the logo | Copies that don't follow the originals |
| Studio's read-only connection, row limit and timeout for SQL | The plain connection; its database account must be read-only |

Two things are different to edit:

- A **crosstab** prints as before, but the web Report Designer can't change it. It can change the rest of the report.
- With a title or a chart at the top, the **column headings** are there twice: in the report header for page 1, and in
  the page header for later pages. Change both.

### Quick settings kept in a Report Designer file

This is on by default. A Quick report saved as a `.prpt` keeps its Quick settings inside the file, also after a save in
the desktop Report Designer. For this release an administrator can still turn it off by starting the server with
`-Dstudio.reporting.quickInPrpt=false`. New › Report then no longer offers "Quick report", and reports are saved
without their Quick settings. Reports that already have them open in Designer.

- The server can then tell what was changed by hand. Fonts, colours, formats, widths and conditional formatting don't
  count as a changed layout. Moving, adding, copying or deleting an element does, and so does changing a chart's fields or
  type, a generated function, a parameter or the data source.
- The settings hold no passwords and no query text. If you change the data source or query in the web Report Designer, the
  next save removes them, because they were made for the old query.
- The server can change such a report from its Quick settings and put the hand edits back, for a screen that comes later.
  If the layout was edited by hand, only these changes are possible: replacing or removing a field, filters, parameters,
  sorting and formats. Rebuilding the layout makes the others possible again, and first lists what is lost.
- A file whose settings are damaged or too large opens as an ordinary report. Settings written by a newer version are kept,
  but not used.

In the web Report Designer, such a report has a **Quick | Designer** switch in the toolbar.

- It opens in Quick, or in Designer if its layout was edited by hand. A note then says what was changed.
- Quick shows the report as it is now, with your unsaved changes. Changing a report there comes in a later version; until
  then, change it in Designer.
- Other reports have no switch, and neither does a report whose data source or query was changed.

**New › Report** then asks how to start:

- **Quick report**: choose a data model, or a query on an approved SQL or OLAP source, and a name. The server makes the
  `.prpt` from Quick settings the same way it makes a Quick change, and the report opens in Quick.
- **Blank canvas**: an empty report for forms, letters and special layouts. Choose a data model, or no data yet; SQL
  queries, cubes and typed-in tables are added in Designer's Data tab. The model's data source is the new report's first
  change, so save the report to keep it.

Without the setting, New › Report opens the web Report Designer as before, and its **New report** offers only the
blank canvas.

With the setting on, no new Quick report (`.xtable`) is made:

- **New › Studio Report**, the Home page's **Studio Report** and links to a new report on a data model open the same
  **New report** dialog. A link's model is already chosen if you may read it; otherwise a note says so.
- An older Quick report still opens and saves as before, with a note. Its **Save as** makes a `.prpt` with its Quick
  settings, which opens in Quick and in Designer. An administrator can convert all Quick reports at once with
  **New › Convert Quick reports…**.

### Previewing a report in the web Report Designer

**Preview** in the toolbar shows the report as it is now, with your unsaved changes, page by page.
Nothing is saved. The preview opens under the canvas (split view); **Full view** gives it the whole window. It runs
again shortly after each change, and **Run again** runs it with fresh data.

![The preview under the canvas, with the report's parameters beside the page](images/designer-preview.png)

- **Pages and zoom:** the arrows, the page box and the zoom list at the top of the preview.
- **Parameters:** a report with parameters shows them beside the page, as a viewer sees them. The report runs once
  every parameter has a valid value.
- **Limits:** each query returns at most 10,000 rows, and a note says when the report's main query was cut (totals and
  charts then cover only those rows; a sub-report's cut isn't noted). A preview stops after 60 seconds or at more than
  500 pages. You can have two previews running at once, and a newer one replaces the older one of the same report tab.
- **Wide crosstabs:** the preview shows the first 100 columns of a crosstab, with a note that says how many there are. The
  finished report has them all. With many empty cells it can show fewer, and an export can be refused, until the server
  has the reporting engine that handles such crosstabs.
- **Crosstabs with empty cells:** an older reporting engine can print values under the wrong column. On such a server the
  preview and the export refuse a crosstab this would happen to. A query that returns a row for every combination of
  its row and column fields, empty ones included, avoids it, also when the report runs in the viewer.
- **Links** aren't active in the preview. It is drawn as the server's HTML output, so a **watermark**, and elements that
  **overlap** others, may be missing from it; they print in the PDF. In a long report, a page can also end a few rows
  earlier or later than in the PDF.

The preview follows the rules of saving, so a change that can't be saved can't be previewed either, and previewing
changes needs permission to save the report. It also leaves some reports to Report Designer, with a message that says
why: reports that run scripts, use a type of data source the web designer doesn't run, or query a connection or
catalog an administrator hasn't approved for report queries.

Linked images are fetched by the server and follow the rules below each time, for every address the preview meets,
including addresses that come from the data. One that isn't allowed, or can't be loaded, is left out with a note. The
server fetches them directly, without a proxy.

### Passing values to a sub-report in the web Report Designer

Open the sub-report (right-click it in the structure panel, **Open sub-report**), then choose **Edit…** next to
**Parameters** on the **Data** tab.

- **Imports** give the sub-report a field or parameter of the report around it. To show only what belongs to the parent's
  current row, import the row's field, for example `PRODUCTLINE` as `LINE`, and use it in the sub-report's query:
  `WHERE PRODUCTLINE = ${LINE}`. The value is read once, as the sub-report starts.
- **Exports** give a field of the sub-report to the parent, which can print it after the sub-report. It keeps its name.
- **Every field:** a new sub-report imports every field of its parent, under the same names. Clear the checkbox to choose
  them yourself.

Names of system values, such as `env::username`, can't be used for an import or export. To pass a system value on, import
it under another name.

### Tables of contents and indexes in the web Report Designer

A table of contents and an index are sub-reports that fill themselves as the report runs. A table of contents lists the
values of the report's groups with the page each one starts on; an index lists the values of a field with the pages they
appear on.

**To add one**, right-click a band in the structure panel and choose **Add a table of contents here** or **Add an index
here**. It opens in its own tab with a first line in its details. Put a table of contents in the report header and an
index in the report footer, as Report Designer does.

**What it lists** is set in its properties (select it in the report):

- A table of contents: **group-fields**, the fields whose values it lists, separated by commas (at most ten levels).
  Each entry's title comes from **title-field**, or from **title-formula**. Turn on **collect-details** to list the
  details rows too; **index-separator** goes between the numbers of an entry, as in 1.2.
- An index: **data-field**, or **data-formula**, gives the value of each entry. **index-separator** goes between the
  page numbers, and **condensed-style** shortens runs of pages.

**Its layout** is edited in its tab like any sub-report's. Its fields are the ones the report fills in:

- A table of contents: `item-title`, `item-page`, `item-index` and `group-value-0` to `group-value-9`.
- An index: `item-key`, `item-pages` and `item-data`.

Its data comes from the report, so its data source and query can't be changed, and it has no parameters. The preview
shows the entries with their page numbers.

### SQL data sources in the web Report Designer

An **SQL** data source runs SQL on a database connection. **+ SQL** in the Data tab adds one; **Edit SQL** next to it
changes its connection and queries. Two example reports were built this way, only by clicking in the web designer, on
the sample databases. Their files are in [examples/sql-reports](examples/sql-reports):

- *Support SLA by Priority* (Flowboard SaaS): a query with parameters, a list that depends on another list, groups
  with totals and a percentage of totals.
- *Encounters and Charges by Department* (Meridian Health): a query joining four tables, and a list that stores an id
  but shows a name.

**Before you start**, an administrator approves the connections reports may use. Until then the connection list is
empty. (The approval dialog can't yet be reached from the designer; see CWBA-806.)

#### A query with parameters

**Step 1.** Add an SQL data source. Keep **Server (JNDI)** and choose the approved connection, here *Flowboard SaaS*.
Type the query. `${Region}`, `${Country}` and `${Year}` become parameters; their values are passed to the database
as values, never pasted into the SQL text.

![Add an SQL data source](images/sql-reports/20-01-sql-main.jpg)

**Step 2.** Add a query (**+**) for each list the reader chooses from. The countries query uses `${Region}`, so it
depends on the region the reader picked.

![A query for each list](images/sql-reports/20-02-sql-lists.jpg)

**Step 3.** Back in the Data tab, rename the queries (pencil), choose *Tickets* as the report's query, and delete
the empty *Table* data source the blank report came with.

![The queries in the Data tab](images/sql-reports/20-03-sql-queries.jpg)

**Step 4.** In **Parameters**, make *Region* and *Country* lists from their queries, and *Year* a whole number typed
in a text box. Because the countries query uses `${Region}`, the country choices follow the region.
**Re-evaluate on failed values** works out the default again when the chosen value is no longer a choice. With a
fixed default (*Germany*) the reader picks a new country instead.

![Country is a list from the Countries query](images/sql-reports/20-04-sql-cascading.jpg)

#### Groups and totals

**Step 5.** **Groups → Edit**: one group, *Priority*. The query already sorts by a rank (Urgent, High, Normal, Low),
so the groups come in that order.

![One group on PRIORITY](images/sql-reports/20-05-sql-group.jpg)

**Step 6.** **Functions → Edit**. Two Open Formulas work on each row: the share of tickets that breached, and the
average first response in hours.

![Two formulas on each row](images/sql-reports/20-06-sql-formulas.jpg)

**Step 7.** For a priority and for the whole report, **Sum Quotient** divides the sums (breaches by tickets), so the
percentage is never an average of percentages.

![Sum Quotient for the group and the report](images/sql-reports/20-07-sql-quotient.jpg)

**Step 8.** Right-click a number column, **Add a total**: *Sum* for the Priority group, then again for the whole
report. Each total lands in its footer, under its column.

![Add a total](images/sql-reports/20-08-sql-total.jpg)

**Step 9.** The page footer names who ran the report and when: `env::username` and `report.date` are under
**Data → System values**.

![The page footer](images/sql-reports/20-09-sql-footer.jpg)

**Step 10.** Preview with the default values: Germany, EMEA, 2026. The numbers match the database: 370 tickets,
24 outside the service level (6.5%).

![The preview](images/sql-reports/20-10-sql-preview.jpg)

**Step 11.** Choose another region and the country list follows, because its query runs again with the new
`${Region}`. The old country is marked until you pick one of the new choices, here Australia.

![The country list follows the region](images/sql-reports/20-11-sql-cascade.jpg)

#### A join, and a list that shows names

**Step 12.** The second report, on Meridian Health. One query joins encounters, facilities, departments, providers
and dates, and adds up each provider's encounters, days of stay, charges and payments.

![A query joining several tables](images/sql-reports/20-12-sql-join.jpg)

**Step 13.** A list can store one column and show another: the report filters on `FACILITY_ID`, a whole number,
while the reader sees `FACILITY_NAME`.

![Value column and label column](images/sql-reports/20-13-sql-id-label.jpg)

**Step 14.** **Run query** tries the query on the saved connection with the parameters' default values and shows the
first rows. (Save the report first after changing the connection.)

![Run query](images/sql-reports/20-14-sql-run.jpg)

#### Running them

Readers open the reports from **Files** in the console like any other. They need to be able to read the report
and use the connection; no other permission is needed. The parameters show on the left, and **View as** switches
between web page and PDF.

![The report in the console, run by a non-administrator](images/sql-reports/20-15-sql-console-viewer.jpg)

What was checked for both reports:

- the totals match the same SQL run on the database (*Support SLA*: 370 / 346 / 24 tickets; *Encounters*: 399
  encounters, 96 days, $1,511,038 charged, $493,613 paid);
- the PDF (1 and 3 pages), Excel and HTML exports;
- two non-administrators (Business Analyst and Report Author roles) ran both reports;
- Report Designer's own libraries open both files, save them again and reopen them without errors.

### MDX (Mondrian) data sources in the web Report Designer

An **OLAP** data source runs MDX on a Mondrian cube. **+ OLAP** in the Data tab adds one; the edit button next to it
changes its queries. Three example reports were built this way, only by clicking in the web designer, on the sample
cubes. Their files are in [examples/mdx-reports](examples/mdx-reports):

- *Procedure Charges by Category* (Healthcare cube): a parameter, a hierarchy shown as groups, a calculated measure,
  a running total and percent of total.
- *MRR Movement by Month* (SaaS cube): two parameters, quarters as groups, net new MRR year to date.
- *Allowed Amount by Region* (Meridian Regions cube): two groups from one hierarchy, and a cube whose roles decide
  which regions a reader sees.

**Before you start**, an administrator approves the catalogs reports may use, as for SQL connections. A catalog's
connection comes with it; you don't choose one.

#### A query with a parameter and a calculated measure

**Step 1.** Add an OLAP data source and choose the catalog, here *Meridian Health cubes*. Keep **Banded**: one row
per member, with a column for each level of the row hierarchy. The query adds a calculated measure with
`WITH MEMBER`, each procedure's share of all charges, and takes the year from the report:
`WHERE Parameter("Year", [Date], [Date].[2025])`.

![Add an OLAP data source](images/mdx-reports/21-01-mdx-main.jpg)

**Step 2.** `Parameter()` wants a member, such as `[Date].[2025]`. A second query lists the years with each year's
unique name as a calculated measure, `[Date].CurrentMember.UniqueName`. **Run query** shows what it returns.

![A query for the Year list](images/mdx-reports/21-02-mdx-years.jpg)

**Step 3.** In **Parameters**, Year is a list from that query: it stores the unique name and shows the year.

![The Year parameter](images/mdx-reports/21-03-mdx-param.jpg)

**After adding an OLAP data source, save and reopen the report** before changing anything else. Until then the
designer refuses further changes with "the connection follows the catalog" (CWBA-815).

#### A hierarchy as groups

**Step 4.** In banded mode each level of the row hierarchy is its own column (`[Procedure].[Procedure Category]`,
`[Procedure].[Procedure]`), so a group can use the upper level. **Groups → Edit**: one group, *Category*, on
`[Procedure].[Procedure Category]`. Wait until the query's columns are in the field list before you add the field.

![A group on the hierarchy's upper level](images/mdx-reports/21-04-mdx-group.jpg)

#### Running totals and percent of total

**Step 5.** **Functions → Edit**. **Percent of Total (Running)** divides each procedure's charges by its category's
total (Reset on Group Name: *Category*). Turn off **Scale Result To 100** when the field shows a percentage format.

![Percent of total within the category](images/mdx-reports/21-05-mdx-percent.jpg)

**Step 6.** **Sum (Running)** adds the charges up row by row: the last row equals the total. **Sum Quotient**
gives each category's average charge.

![A running total](images/mdx-reports/21-06-mdx-running.jpg)

To use an MDX column in an Open Formula, put its name in quotes inside the brackets:
`=["[Measures].[Margin]"] / ["[Measures].[Allowed Amount]"]`. To print the year rather than its unique name,
`=MID([Year]; 9; 4)` turns `[Date].[2025]` into `2025`.

**Step 7.** Preview with the default year. The totals match the database and Analytics Studio: 9,060 procedures,
$9,880,360.

![The preview](images/mdx-reports/21-07-mdx-preview.jpg)

#### Months, quarters and a second parameter

**Step 8.** The second report uses the SaaS catalog. `Descendants()` of the chosen year gives its months, and the
Month hierarchy's Year and Quarter come with each row. A second parameter, Segment, goes in the `WHERE` slice.

![Months of the chosen year](images/mdx-reports/21-08-mdx-descendants.jpg)

**Step 9.** Segment is a list of *All Segments* and each segment, made the same way as Year.

![The Segment parameter](images/mdx-reports/21-09-mdx-segment.jpg)

**Step 10.** Sum (Running) of Net New MRR is the year to date; Percent of Total gives each month's share of the
year's new MRR.

![Year to date and share of the year](images/mdx-reports/21-10-mdx-ytd.jpg)

![Report 2's preview](images/mdx-reports/21-13-mdx-mrr-preview.jpg)

#### A cube with roles

**Step 11.** The third report uses the *Meridian Regions* catalog, whose schema has roles. The MDX names no role: it
runs as the report's viewer, and Mondrian applies the viewer's roles. Each platform role is matched to the
Mondrian role of the same name. An administrator sees every region.

![The Meridian Regions catalog](images/mdx-reports/21-11-mdx-roles.jpg)

**Step 12.** Two groups from one hierarchy: Region outside, State inside.

![Two groups from one hierarchy](images/mdx-reports/21-12-mdx-two-groups.jpg)

**Step 13.** A reader with the role *Regional Manager West* sees only West, and the totals are West's. A reader with
*Regional Manager Midwest* sees the Midwest without Ohio, as that role says. A reader with none of the cube's roles
can't run the report (for now with an unclear message; see CWBA-816).

![The report as a Regional Manager West](images/mdx-reports/21-14-mdx-role-west.jpg)

What was checked for the three reports:

- the totals match the same question asked in Analytics Studio and the same SQL on the database (*Procedures*:
  9,060 and $9,880,360; *MRR*: $1,372,582 new and $1,423,022 net new in 2025; *Allowed amount*: $6,493,846 for all
  regions, $1,492,541 for West);
- the PDF, Excel and HTML exports;
- two non-administrators (Business Analyst and Report Author) ran the reports on the Healthcare and SaaS cubes; the
  two regional managers saw only their own part of the third;
- Report Designer's own libraries open the files, save them again and reopen them without errors. Before you use them
  in the desktop Report Designer, remove the quotes around the JNDI name (CWBA-815).

### PDI data sources in the web Report Designer

A **PDI** data source reads the rows one step of a PDI transformation passes on. Only administrators add or change
one (**+ PDI** in the Data tab); everyone else sees it read-only, and its queries run for them as for anyone.

- **The transformation** is a `.ktr` file in the repository, in the folder administrators chose for transformations
  (the data sources' transformation settings; by default `/public/datasets/transformations`).
- **The step** is the one whose rows the report reads.
- **Arguments and parameters** give the transformation values: a field such as `[CUSTOMER]`, or a formula such as
  `=[YEAR] + 1`. A parameter also has the name the transformation knows it by.

The same transformation policy as datasets applies whenever the web designer runs one (fields, query preview, report
preview):

- the file is in the administrators' folder, and no one but administrators can change it;
- it is the version an administrator approved: applying the PDI editor approves the transformation as it is then. If
  the file changes later, the query doesn't run until an administrator applies again;
- steps that run code (scripts, Java, processes, other transformations or jobs) are refused unless administrators
  allowed them;
- the file is read as you.

Transformations kept inside the report, or in a PDI repository, as Report Designer can make them, are shown read-only
and don't run in the web designer.

### XML data sources in the web Report Designer

An **XML** data source reads rows from an XML file with XPath, as in Report Designer. **+ XML** in the Data tab adds
one; the edit button next to it changes its file and queries.

- **The file** is one of the report's own files (a path such as `customer.xml` or `data/customer.xml`) or a file in
  the repository (a path that starts with `/`, such as `/public/data/customer.xml`), read as you. Web addresses and
  files on the server's disk aren't read; a report from Report Designer that names one keeps it, and its queries
  don't run in the web designer until the file is changed.
- **Each query** is an XPath expression. Every node it selects is a row and its child elements are the columns.
  Report parameters are used as `$name`. **Older query style** runs the query as reports made with earlier versions
  do.
- A file with a document type declaration (`<!DOCTYPE ...>`) isn't read, because one can make the file pull in other
  files or addresses. Files up to 10 MB are read.

The sample *XML controls JDBC* reads `customer.xml` from the folder it was published to. Point it at the repository
path of that file (for example `/public/Steel Wheels/customer.xml`) to run it here.

### Sequence, CDA, external and olap4j data sources in the web Report Designer

- **Sequence** (**+ Sequence**) makes rows without a database: a run of numbers (a start, a step and how many, at most
  10,000), *true* and *false* with the texts you choose, or the values of a parameter that holds a list. Sequences of
  other kinds that Report Designer offers (such as the server's printers) are shown read-only and aren't run here.
- **CDA** (**+ CDA**) runs the queries of a CDA file in the repository (a path such as `/public/sales/orders.cda`),
  through this server's CDA plugin, as you. Each query names the CDA file's query id; its parameters take the values
  of report fields or parameters. A CDA source from Report Designer that calls another server (an address, a user
  name or a password) is kept as it is, read-only, and isn't run here.
- **External** (**+ External**) adds a data source whose table is handed over by whatever runs the report, as a
  parameter. It has no queries of its own, so the web designer doesn't run it.
- **olap4j**: in **+ OLAP**, tick **Through olap4j** before choosing the catalog. The server makes the connection from
  the approved catalog and its database, with Mondrian's olap4j driver; addresses, other drivers and connection
  settings aren't typed in. Its MDX is edited and run like a Mondrian source's. Other olap4j sources from Report
  Designer are shown read-only.

### Scriptable data sources in the web Report Designer

A **scriptable** data source makes its rows with a script. Scripts run inside the server, so they are off by default:

- **Allowing scripting** is done on the server only. An administrator with access to the server's files puts
  `scripting.json` holding `{"enabled": true}` in `pentaho-solutions/system/studio-reporting-settings`, next to the
  approved data sources. Nothing on the web changes it; any other content, or no file, means off.
- **While scripting is off**, a report's scriptable source is shown read-only and kept exactly as it is when the report
  is saved. The report still runs as before when viewed.
- **While scripting is allowed**, administrators (only) see **+ Script** and the edit button: the language
  (JavaScript or Groovy), each query's script, and the start and end scripts.
- The web designer never runs a script, not even while scripting is allowed: preview such a report in Report Designer.

### Charts in the web Report Designer

**To add a chart**, select a band and click **Chart** in the palette, or drag it onto a band. The report header or footer,
or a group's, is the usual place: in the details band a chart is drawn for every row. A new chart is a bar chart of the
report's first text and number fields, so it shows something at once, and its dialog opens. Choose another **chart
type** there: all of the server's types are offered, each with fields it can draw. The fields come from the saved
report, so save a new query first.

![A new chart: a bar chart of the report's fields, in its dialog](images/designer-chart-new.png)

**To edit a chart**, double-click it, or select it and choose **Edit chart…**. The dialog has two sides, with a preview of the report
beside them that follows your changes. A change that can't be saved shows its reason there. **Apply** puts the
changes in the report as one step you can undo; they are saved when you save the report.

- **Data:** where the chart's values come from: the collector, and the fields it reads for values, categories or
  series. A chart that draws bars and lines, or areas and lines, has data for two plots.
- **Look:** the chart's properties, such as its title, legend, colors, fonts and axes. **Find a property** searches
  them. A cleared property goes back to its default.

Changing the **chart type** keeps the settings both types have. If the new type needs another kind of data, the dialog
switches the collector too, so check the fields it reads.

A chart's script is kept but can't be edited on the web, and a report with one can't be previewed.

A property under **Look** can be worked out by a formula for each chart, such as a title that names the region:
click **ƒ Add formula** under the property and write it. The formula is shown under the property; click it to change
or remove it. Text, numbers, yes/no, colours and fonts can have a formula. A script, an image, or a property that is
itself a formula can't, because the server would have to run or fetch a value it can't check first. Formulas follow
the same rules as other formulas on the web, so one that runs a query is refused, on save and in the preview.

Charts can be copied, pasted and duplicated like other elements, also into another report; check the fields it reads
there. A copy keeps the formulas on its properties, but doesn't take along the chart's script, a formula on a property
that can't have one, or a background image that is a file inside the other report. A message says what was left out.

![The chart dialog: the chart's look, with the report's preview beside it](images/designer-chart.png)

### Barcodes, sparklines and survey scales in the web Report Designer

Add them from the palette, like any other element, and set them up under **Attributes** in the properties. Each shows the
value of its **field**. To work the value out instead, click **ƒ** next to **value** and write a formula.

| Element | Its value | Main settings |
|---|---|---|
| **Barcode** | Text or digits that suit the barcode type. It can also be fixed text, typed into **value** | **type** (Code 128 at first), **checksum**; with **Expert** on, bar width and height, and whether the text shows |
| **Bar sparkline**, **Line sparkline** | Several numbers: text such as `10,5,6,3`, or a formula that gives a list | **spacing**; the colours are under **Style** |
| **Pie sparkline** | One number from 0 to 1, such as 0.75 for three quarters | The **low**, **medium** and **high** slices: where the colour changes; the start angle and direction |
| **Survey scale** | One or more numbers, marked on the scale | **lowest** and **highest** (1 to 5 at first), and an optional range to shade |

**If a barcode's value doesn't suit its type** (letters in an EAN-13, for example), the preview shows a message in the
barcode's place, and a note above the page names the barcode and some of the values. The rest of the report shows as
usual. Fix the values or choose another type before you run or schedule the report: in a finished report such
a barcode is empty or unreadable, without a message.

![The preview with a message in a barcode's place and a note above the page](images/designer-barcode-message.png)

The element's **null value** is an image shown when there is no value. Like any image, it has to be a web address the
server may use, and a formula can't work it out.

### Crosstabs in the web Report Designer

A crosstab adds up values where its rows and columns meet, such as sales by product line and year.

**To add one**, select a report or group header or footer, the details or the no-data band, and click **Crosstab** in the
palette. The crosstab prints below the elements of that band.

![The crosstab dialog: the query's fields, rows, columns and measures on the left, the preview on the right](images/designer-crosstab.png)

1. Choose the **query**. The crosstab needs one row for each value to add up; it sorts them itself.
2. Put each field where it belongs with the buttons beside it:
   - **Row** and **Column**: each value becomes a row or a column. With more than one field, the first is the outer level.
   - **Measure**: what the cells show. Choose how it is added up (sum, count, maximum…) and its number format.
   - **Each**: makes a separate crosstab for each value, such as one for each region.
3. Set the **titles**, and switch **totals** on or off for each field. Totals on the first row field give a grand total.

The preview beside the fields shows the report as it would be. **Add crosstab** puts it in the report as one undo step.

**To change one**, double-click it below its band or in the structure tree, or select it and click **Edit crosstab…**. The
headers and cells keep their look when you change fields, add totals, or move a field between rows and columns.

**To change how its headers and cells look**, save the report, select the crosstab and click **Headers and cells…**. The
crosstab opens in its own tab as a table that shows each header and cell once. Select a text, a value or a whole cell and
set its font, colours, borders and number format in the properties on the right, with a formula if you like.

![A crosstab's headers and cells, with the properties of the selected one](images/designer-crosstab-look.png)

- Fields, totals and titles are changed with **Edit crosstab…**, so the properties show them as read-only here.
- After you add a field or a total, save the report to see its new headers and cells in the table.
- If you delete a crosstab, save, and then undo the deletion, it comes back without the look you gave it.

Good to know:

- Use the query's own columns. Report functions aren't worked out inside a crosstab.
- A field with very many values makes a very wide crosstab. The preview shows the first 100 columns, with a note.
- With several measures, each has room for amounts into the millions (`1234567.89` in its own number format and the default
  font). A number that doesn't fit ends with `..` on screen and in PDF; CSV, Excel and RTF files have the whole number. To
  make room, use a shorter number format or a smaller font, or set the width of the cell in **Headers and cells…**.
- A PDF prints only the columns that fit on the page and isn't continued on a page to the right. The preview says how many
  fit, and the PDF itself says beside the crosstab how many columns are left out. Use wider paper, smaller text or fewer
  columns, or export to Excel or CSV, which have all columns.
- A crosstab made in Report Designer can be changed here too, unless its cells are laid out in a special way. It is then
  shown as read-only, with the reason.

### Images in the web Report Designer

An image is either **embedded** (a PNG, JPEG or GIF of up to 5 MB and 40 megapixels, saved inside the report) or
**linked** to a web address that the server fetches each time the report runs. Linked images must be on the public
internet. Addresses on the server itself or on a private network (localhost, 10.x, 192.168.x, cloud metadata
addresses and the like) are refused, as are addresses with a user name or password. To use images from an internal
server, embed them. Alternatively, an administrator can list the hosts images may be linked from with the system
property `studio.reporting.designer.imageHosts`, for example `-Dstudio.reporting.designer.imageHosts=*.corp.example,cdn.example.com`.
Only the listed hosts are then accepted, and they're trusted even on a private network.

An image can also be one of the **report's files** (below), which several elements can share. To replace an image
embedded in an element, open **Files…** and choose **Replace** next to the element.

### Report files in the web Report Designer

**Files…** in the toolbar lists the files saved inside the report, as Report Designer keeps them: images and resource
bundles (`.properties` files, which resource labels read their texts from).

- **Upload a file…** adds a PNG, JPEG or GIF image (up to 5 MB) or a resource bundle (up to 1 MB). Images go into the
  report's `images/` folder; a resource bundle keeps its name, such as `Texts.properties` or `Texts_de.properties`.
- **Image from the repository…** copies an image you can read in the repository into the report. Later changes to the
  repository file don't change the copy.
- **Replace** gives a file new contents under the same name; every element that uses it shows the new one.
- **Delete** removes a file. A file that an element still uses can't be deleted; the list says which elements use it.
  A resource bundle's last file can't be deleted while a resource label reads that bundle.
- Images embedded in a single element are listed too, and can be replaced there.

Changes are saved with the report, and each one can be undone. Other kinds of files in a report made with Report
Designer are kept as they are and can be deleted, but not replaced, on the web.

### Texts in other languages in the web Report Designer

A report can show its titles and labels in the reader's language, as in Report Designer. The texts are kept in
resource bundles inside the report: a default file (`Inventory.properties`) and one file for each language
(`Inventory_de.properties`, `Inventory_fr.properties`). A **resource label** names a bundle (its *resource identifier*)
and a key, and shows that key's text. A **resource message** works like a message, and a **resource field** takes
its key from the data.

- **Texts…** in the designer's toolbar shows a bundle's keys as rows and its languages as columns. Edit a text, add a
  key with its default text, or add a language by its code (`de`, `fr`, `pt_BR`). A language's empty cell shows, in
  grey, the default text that the report prints there. Delete a key with its bin button; delete a language's file
  under **Files…**.
- In the property sheet, a resource label's *resource identifier* offers the report's bundles, and its *value*
  offers the bundle's keys with their default texts.
- **Preview** has a **Language** list when the report has texts in other languages. It shows the report as a reader
  with that language sees it. A key that the language's file lacks shows the default text.

The texts are saved with the report. A file that was written on the web keeps its texts, but loses the comments it
had. Files you don't change are kept exactly as they were.

### Checking a report in the web Report Designer

The **Checks** tab, next to **Report** and **Data**, lists what will go wrong when the report runs, or what is likely a
mistake. Click an entry to select its element. The list updates as you edit.

- **Missing fields**: an element shows a field the report doesn't have, a group is by one, or a formula reads one.
  Fields are compared with the saved report's fields. When some data source's columns can't be listed, fields aren't
  checked, and the tab says so.
- **Formulas**: a formula that can't run, with the reason.
- **Overlapping elements**: elements drawn over another element in the same band.
- **Deprecated**: element types, settings and functions the engine keeps only for older reports.
- **Missing files**: an image or other file the report refers to but doesn't hold.

Only the report in the tab is checked. Open a sub-report to check it.

### Styles in the web Report Designer

A report's stylesheet gives many elements the same look at once, as in Report Designer. A **rule** has a selector, which
says which elements it applies to, and the styles it gives them:

| Selector | Applies to |
| --- | --- |
| `label` | every label |
| `.header` | every element whose *style class* is `header` |
| `text-field[field="CUSTOMERNAME"]` | text fields that show the CUSTOMERNAME field |
| `report-header label` | labels in the report header |
| `.header, .title` | either one |

- **Styles…** in the designer's toolbar lists the report's rules. Change a rule's selector, add a style to it, change
  or remove one, move a rule up or down, or add and delete rules. Each change is one step to undo.
- An element's own styles win over a rule's, and a rule's win over what the bands around it pass down. Where more than
  one rule sets the same style, the report engine chooses one (not always the most specific, as a web page would); the
  canvas, the property sheet and the preview all show the one it prints.
- An element's *style class* is in the property sheet's Attributes tab. Once the rules name classes, it is shown
  without **Expert** and offers them. Typing two classes separated by a space gives the element both.
- Where an element doesn't set a style, the property sheet shows the value a rule gives it in grey, with the rule's
  selector, for example `20 (rule .header1)`.
- **Style files** (`.prptstyle`, as Report Designer saves them) can be kept inside the report: add an empty one with
  **File**, or **Upload…** one made in Report Designer. **Rules of** switches between the report's own rules and a style
  file's. **Also uses** chooses the style file the report uses as well as its own rules. An uploaded file is read and
  written again when the report is saved, so only its rules are kept.
- A report from Report Designer that uses a style file stored elsewhere (in the repository or at an address) keeps
  that reference. The web designer doesn't load it or show its rules, and can remove it. A report can only be given a
  style file it holds.

The rules are saved with the report. A style file can't be deleted under **Files…** while the report uses it.

### Templates in the web Report Designer

**New › Report › From a template** starts a report from a finished look: Report Designer's four templates (Cobalt,
Jade, Maple and Nickel), and the reports in the repository's templates folder (`/public/Templates`). The new report is
the template as it is, named after the new file: its bands, styles, page setup and sample query. Change the data in
Designer's Data tab.

**Save as template…** in the designer's toolbar copies the saved report into the templates folder under a name you
choose, so that others can start from it. Unsaved changes have to be saved first. A template with the same name is
replaced only after you confirm.

Who can see and add templates depends on the folder's permissions. The folder isn't made automatically: an
administrator creates it, and can choose another folder with the system property
`studio.reporting.designer.templateFolder`, for example `-Dstudio.reporting.designer.templateFolder=/public/Shared/Templates`.

### The report wizard in the web Report Designer

**Wizard…** in the designer's toolbar makes a report's layout from four answers, as Report Designer's report wizard
does:

1. **Look**: one of the templates (as in *New › Report › From a template*), or the report's own look.
2. **Data**: which of the report's queries the report shows. Add data sources and queries in the Data panel first.
3. **Layout**: the fields to group by, in order, and the fields to show in the details, in order.
4. **Format**: labels, a format for numbers and dates, a total for each detail field (sum, average, count and the
   other totals that Report Designer offers), its alignment, a width in percent of the page, and whether to show a
   value only when it changes. Each group can have its own label and a label for its totals.

**Make the report** replaces the report's layout with the one the wizard makes, and saves the report. The report
keeps its data sources and parameters. The wizard works on the saved report, so save your changes first. Undo
doesn't take a wizard run back; where the repository keeps versions, the earlier one is there. The made report is ordinary
elements, groups and functions, so you can go on editing it in the designer.

## What to expect

- You only see models, and rows within them, that your permissions and the model's row-level security allow.
- Reports open in Studio Dashboards as table widgets, and dashboard filters apply to them there.
- Screenshots were taken on a Pentaho Server 11.1 test server with the SteelWheels sample data.
