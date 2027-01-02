# Studio Report: user guide

Studio Report is Helix's reporting tool. It makes pixel-perfect reports that you can view in the browser, print, export
to PDF, Excel and other formats, schedule, and put on a dashboard. It has two ways of working on a report:

- **Quick**: choose fields, and get a finished table with groups, totals, prompts and formatting. No layout work.
- **Designer** (the web Report Designer): place every text, field, chart and picture yourself on a banded page, as in the
  desktop Report Designer. For forms, letters, invoices and any layout Quick can't make.

Both work on the same file, a Report Designer report (`.prpt`), and you can switch between them. Older Quick reports
(`.xtable` files) still open and run; see [Older Quick reports (.xtable)](#older-quick-reports-xtable).

This page describes every screen, option and message. For a hands-on start, the
[illustrated guide](report-designer-guide.md) builds seven reports step by step, with screenshots.

The other Studio tools have their own guides:

| Tool | What it's for | Guide |
| --- | --- | --- |
| Data access | Connections and datasets, which become reporting models | `data-access/docs/user-guide.md` |
| Studio Analysis | Charts and pivot tables on a cube (`.xview`) | `pentaho-analytics-studio/docs/user-guide.md` |
| Studio Report | Reports (`.prpt`, and older `.xtable`) | this page |
| Studio Dashboard | Dashboards built from analyses and reports (`.xboard`) | `pentaho-studio-dashboards/docs/user-guide.md` |

**Contents**

- [Who can do what](#who-can-do-what)
- [Starting a report](#starting-a-report)
- [Quick reports](#quick-reports)
- [The web Report Designer](#the-web-report-designer)
- [Data sources](#data-sources)
- [Parameters](#parameters)
- [Groups](#groups), [Functions and formulas](#functions-and-formulas)
- [Crosstabs](#crosstabs), [Charts](#charts), [Barcodes, sparklines and survey scales](#barcodes-sparklines-and-survey-scales)
- [Sub-reports](#sub-reports), [Tables of contents and indexes](#tables-of-contents-and-indexes)
- [Images](#images), [Report files](#report-files), [Texts in other languages](#texts-in-other-languages), [Styles](#styles)
- [Templates and the report wizard](#templates-and-the-report-wizard), [Checking a report](#checking-a-report)
- [Page setup and report properties](#page-setup-and-report-properties)
- [Previewing](#previewing), [Exporting](#exporting), [Saving](#saving)
- [Publishing, opening and sharing](#publishing-opening-and-sharing)
- [Scheduling](#scheduling) (and [bursting](#bursting))
- [Reports on dashboards](#reports-on-dashboards)
- [The example reports](#the-example-reports)
- [Older Quick reports (.xtable)](#older-quick-reports-xtable)
- [Messages and what to do](#messages-and-what-to-do)
- [For administrators](#for-administrators)
- [Limits, tips and questions](#limits-tips-and-questions)

## Who can do what

Everything in Studio Report runs as you: you see only the folders, files, data models and rows your permissions allow.
On top of that, four permissions decide what you can do. Administrators give them to roles in the console, under
**Administration › Users & Roles**; administrator roles have them all.

| To do this | You need |
| --- | --- |
| Open and run a report, and use its prompts | **Read** on the file, and access to its data (the data model, or the approved connection or catalog) |
| Open a report in the web Report Designer and explore it | **Read** on the file. Without the next permission the designer shows **Explore only**, and **Save** is greyed out |
| Make, change and save reports, start from a template, run the wizard, import Interactive Reports | **Create Content**, and **Write** on the folder you save in |
| Preview or export a report with unsaved changes | **Write** on the report (the preview follows the rules of saving) |
| Change a report in Quick mode | **Write** on the report |
| Write or change queries: SQL, MDX, MQL typed as text, **Run query** on a query you wrote, **Report on a query…** | **Write Report Queries**. Without it, queries are shown read-only and the report's saved queries still run |
| Add or change a PDI (transformation) data source | Administrator |
| Add or change a scriptable data source | Administrator, and scripting allowed on the server |
| Approve the connections and catalogs reports may query (**Approved data sources…**) | Administrator |
| Convert all Quick reports in a folder, and remove the originals | Administrator; also the right to change each report, its folder and its permissions |
| Save as template | **Write** on the templates folder |
| Schedule a report, or run it in the background | The console's schedule permission; **Allow scheduling** must be on for the file |
| Share a report (change who has access) | **Manage** on the file |

Data models list only the models you may read. A model you can't use, or a field hidden from you by its model, gives a
message that names it and asks you to see an administrator. On a cube with roles, the roles you have decide which members
you see; with none of its roles, the report doesn't run for you.

## Starting a report

In the Helix console choose **New › Report**, or the **Report** card under **Create** on the Home page. The **New report**
dialog asks how to start. You can switch between Quick and Designer later.

- **Quick report**: choose fields and get a finished table with groups and totals.
  1. Under **Data**, choose a dataset or data model. With **Write Report Queries** you can instead choose **Report on a
     query (approved SQL or OLAP source)…**.
  2. Under **Fields**, tick the fields to start with (at least one). You can add, group and sort in Quick.
  3. The report opens in Quick. This choice is greyed out when an administrator has turned Quick reports in `.prpt`
     files off.
- **Blank canvas**: place texts, fields, charts and images yourself. Good for forms, letters and special layouts.
  Choose a data model, or **No data yet**. SQL queries, cubes and typed-in tables are added later in Designer's Data tab.
- **From a template**: start from a finished look: Report Designer's four templates (Cobalt, Jade, Maple and Nickel), or
  your organisation's (see [Templates and the report wizard](#templates-and-the-report-wizard)). The report starts with
  the template's sample query; change the data in Designer's Data tab.
- **Describe it** (shown only when an administrator has turned the report assistant on): say in a sentence what the
  report should show, for example *monthly paid claims by region, subtotal per region, landscape*. Choose the data, or
  leave it to the assistant, which picks from the data you may use. Choose **Draft**: the assistant answers with a
  summary of the report (data, groups, columns, filters, totals, page, chart), or with a question when it needs one.
  **Change the draft** sends a new sentence along with the draft; **Discard** drops it. Nothing is made until you choose
  **Create report**; the report then opens in Quick like any Quick report. See [The report assistant](#the-report-assistant).

![The New report dialog](images/designer-guide/01-01-new-report.jpg)

A new report is an unsaved draft. Its tab says **New report (not saved)** until the first **Save**, which asks for a name
and a folder. See [Saving](#saving).

To change an existing report, open it from **Files** (the row's menu, **Edit**, opens it in the web designer), or use
**Open** in the designer, which lists `.prpt` files.

### The report assistant

The assistant drafts a Quick report from a description. It is sent the names and descriptions of the fields in the data
you may use, never its rows. To change a Quick report it is also sent the report's layout, including the values in its
filters. It can only use fields of that data; a draft naming anything else is refused.
Every draft is shown to you before anything changes.

- In **New › Report**, choose **Describe it** (see above).
- In the formula editor, use the **Formula assistant** (see [Functions and formulas](#functions-and-formulas)).
- In the parameter editor, use the **Parameter assistant** (see [Parameters](#parameters)).
- In an SQL data source's editor, use the **SQL assistant** (see [The SQL assistant](#the-sql-assistant)).
- In Quick, choose **Assistant** in the bar, and say what should change, for example *add a subtotal per country and make
  the page landscape*. Choose **Draft**, read the summary, then **Apply**. Apply changes the report as one step:
  **Undo** puts it back. The assistant isn't offered in Quick when the layout was edited by hand in Designer.
- In Quick's **Add calculated column** dialog (Calculation: **Formula**), use the formula assistant above the formula box:
  **Write** or **Explain**, then **Use this formula**, which only fills the box. The column changes when you add or save it,
  and **Undo** removes it.

Each user may ask 20 times an hour, drafts, formulas, parameters and SQL together. Answers come in the language of the
designer's screen. They can be wrong even when they pass the checks: read them and check the preview. Administrators
turn the assistant on and see the requests (see [For administrators](#for-administrators)).

The illustrated guide has a step-by-step section for every assistant, with what is sent to the AI provider in each case:
see [The AI assistant](report-designer-guide.md#the-ai-assistant).

For when to use each assistant, how to ask, and how to check its answers, with worked examples on the sample data, see
[Getting the most from the Report assistant](assistant-best-practices.md).

## Quick reports

A Quick report is a `.prpt` that keeps Quick settings inside it. In the designer's toolbar, the **Quick | Designer**
switch changes how you work on it; it is there only for reports that have usable Quick settings. Switching asks nothing
and converts nothing.

### The Quick editor

The left panel has three tabs: **Data**, **Format** and **General**. The report itself is the canvas on the right.

![Editing a report in Quick: total and quantity by product line](images/report-edit.png)

**Data tab**

- The model's fields, by category: **A** for text, **#** for numbers, a clock for dates. **Find a field** searches them.
- Drag a field onto the report, or double-click it, to add it as a column. Its **…** menu also has **Add as column**,
  **Group by**, **Filter…** and **Add as prompt…**.
- **Add calculated column** adds a column worked out from others (below).
- A report built on a query has no **Filter…** or **Add as prompt…**: its prompts are the query's parameters.

**The canvas**

- **Groups**: drop a field here to group rows by it.
- **Filters**: drop a field here to filter it.
- **Columns**: drag fields here; drag the chips above the table to reorder them.

**A column's menu** (right-click its header):

- **Sort ascending**, **Sort descending**.
- **Aggregation**: **None (detail rows)**, or how rows are added up. Numbers offer Sum, Average, Count, Minimum and
  Maximum; other fields Count and Count distinct. A model can list its own choices for a field.
- **Summary**: the figure in the total rows: None, Sum, Average, Count, Count distinct, Minimum or Maximum. Totals that
  would add up averages, distinct counts, minimums or maximums aren't offered, because they would give a wrong figure.
- **Filter…**, **Prompt…**, **Group by this**.
- **Format…** (also in the Format tab), **Move left**, **Move right**, **Remove**.

An averaged or distinct-counted column has no total made from the report's rows. Set its summary to the same aggregation
(**Average** for an average, **Count distinct** for a distinct count) to show the database's own figure over all the
rows each group covers. The report asks the database once per group level and once for the grand total. Those totals
stay empty when the report's rows were cut short, when a filter compares an aggregated value, or for SQL and MDX
sources, whose columns aren't aggregated. In exports the database is asked once per group, so only the first 100
groups at each level get these totals; the grand total is always filled in. Exports also leave them empty for groups by
a date.

**Calculated columns** (**Add calculated column**; a calculated column's menu has **Edit calculation…**):

| Kind | What it gives |
| --- | --- |
| **Formula** | Your own formula. Fields go in square brackets and arguments are separated by `;`, for example `([Sales] - [Cost]) / [Sales]`. Choose the **Result type**: Text, Number or Date |
| **% of total** | The row's share of the report's total |
| **% of group** | The row's share of its group's total. Group the report first |
| **Running total** | Adds up row by row. **Restart at**: never, or at each group |
| **Rank** | 1 for the largest (or smallest) within the innermost group. One rank column per report |
| **Difference from previous** | The change from the row before |

Calculated columns work in every output: the editor, PDF, Excel and the Report Designer file. They can't be sorted,
filtered or grouped. A formula with an error is marked, and left out of exports until it is fixed.

**Groups.** Each group chip is numbered, and has a sort direction (↑/↓), **Σ** for group totals (on at first), **Layout
options**, and **×** to remove it. Removing a group removes its charts; charts of inner groups move up a level.
**Layout options**:

- **Show as a column** (with **Hide repeated values**, on at first), instead of a heading row.
- **Start each on a new page**. Page breaks also start a new sheet in Excel.
- **Keep together on one page**.
- **Repeat header on new pages**.
- **Link…**: the group value links to another report or an address.
- **Total row label**: for example `{value} total`, where `{value}` is the group's value.

Keeping together and repeated headers show in **Print layout** and in exports.

**Filters and prompts.** **Filter on {column}** sets:

- **Filter on**: **Each row's value**, or a total, average, count, distinct count, minimum or maximum per row of the
  report. A filter on a total keeps the report rows whose total matches, after the other filters; filters are joined
  with AND.
- **Condition**: equals, does not equal, is one of, is not one of, greater than, at least, less than, at most, between,
  contains, does not contain, begins with, ends with, is empty, is not empty (which ones depends on the field's type).
- The value. A list shows the first 500 values; type in **Search values** to narrow it.
- **Ask for this value when the report is viewed (prompt)** turns the filter into a prompt:
  - **Label**, and **Control**: Automatic, Drop-down, List, Radio buttons, Toggle buttons, Check boxes (for *equals*,
    *is one of* and *is not one of*), Text, Multi-line text (one value per line), and Date picker or Date and time for
    dates.
  - **Several values**, **Required**.
  - **Default formula**, worked out at each run, for example `DATE(YEAR(TODAY());MONTH(TODAY());1)` for the first of this
    month. The dialog shows what it gives today.
  - **Choices depend on**: the prompt lists only values that go with another prompt's choice (cascading).
  - **Minimum**, **Maximum**, **Pattern (regex)** for text, and **Message when invalid**.

Every listed prompt has an **All** choice, and lists up to 500 values. A filter on a total can't cascade. Prompt values
are kept in the report's address, so a link can open the report already filtered (see **Copy link**).

**Format tab.** Select a column header first. **Header text**; bold, italic and alignment; **Text color**, **Fill**,
**Font size**; **Number format** or **Date format** (Default, Currency, Currency two decimals, Percent, Percent one
decimal, Short, Long or ISO date, or your own, up to 10 decimals); **Link…**; **Hide repeated values**; for numbers a
**Sparkline in total rows** (bars or a line) and **Conditional formatting**; **Reset formatting**.

**Default** number format. A field's own format from its data model or dataset is used first (for example `#,###.##`
shows decimals only where a value has them, and `0` shows an id as 1003). Without one: whole numbers get a thousands
separator (1,003), except a year-like field (Year, a whole number without a format) which shows as 2022, and its Format
tab says **Number (0)**; decimal numbers keep their decimals, and get no currency sign unless you choose **Currency**.
Floating-point values (a DOUBLE column) are shown as they are, 1.3 and not 1. The screen and the printed report (PDF,
HTML, Excel) show the same; a report saved before its model's format changed keeps the old format until it is saved again.

**Column headings** that come from the data model follow the reader's language in the viewer and in exports, when the
model has names in that language. A heading you typed under **Header text** is kept as typed.

**Conditional formatting** (numbers only, up to 10 rules a column):

- **Value is** greater than, at least, less than, at most, equal to, not equal to, or between values.
- **Top / bottom**: the top or bottom N rows, or N % of the rows.
- **Color scale** from a low to a high colour, **Arrows** (▲ top third, ► middle, ▼ bottom third), and **Data bar**.
- Quick starts: **Negatives in red**, **Top 10% bold**, a colour scale, arrows.
- Each rule sets bold, italic, text colour or fill. **Compare values across** the whole report, each group, and so on.
- If two rules set the same style, the upper one wins. **Preview with your data** shows the result.

**General tab**

- **Template**: Clean (the default), Banded, Compact or Corporate. **Title**, **Subtitle**, and **Insert a value**, which
  puts a prompt value or the first row's field into them at each run.
- **Rows per page**: 25, 50 (the default), 100, 250 or All. **Row limit**: 100, 500, 1,000 (the default), 5,000, 10,000
  or 50,000. The status bar says when the limit cut the report.
- **Remove duplicate rows** (on at first), **Grand total row** (on), **Row numbers** (off), **Show only total rows**.
- **Page setup**: paper (Default, which is Letter portrait, A4, Letter or Legal), orientation and margins.
- **Title & page bands**: the title band (title, subtitle, logo up to 2 MB), and a page header and footer with left,
  centre and right parts. Each part can show the report title, *Page X of Y*, the run date, the date and time, the user,
  or the filters used, and prints on every page, the first, the last, all but the first, or all but the last.
  When the server has a published brand (Administration › Branding), **Use company logo** puts the brand's company
  logo in the title band instead of a file. The report keeps only that it uses the company logo, so a new brand
  reaches every such report at once; without a brand it prints no logo and still runs. With a brand, the PDFs Studio
  Reporting makes name it as their Creator (in the PDF's document properties).
- **Layout**: a table, or a **Crosstab** (rows, columns, a summed measure and a total column).
- **Sub-reports**: another saved Quick report on the same data model, embedded under each row or above or below each
  group, with its filters set from the row. For invoices and statements. Up to 5.
- **Charts**: bar, stacked bar, line, area, pie, or bar and line, at the top or end of the report or above or below each
  group. Up to 20. They are drawn by the reporting engine in every output and stay editable in Designer.

When the layout was edited by hand in Designer, the layout, sub-report and chart parts of this tab are replaced by a note.

The status bar shows the row count and how long the query took. **View query** shows the query that runs.

### Quick settings, and editing by hand

A Quick report saved as a `.prpt` keeps its Quick settings inside the file, also after a save in the desktop Report
Designer. This is on by default; an administrator can turn it off (see [For administrators](#for-administrators)). New ›
Report then no longer offers "Quick report", and reports are saved without their Quick settings. Reports that already
have them open in Designer.

- The server can then tell what was changed by hand. Fonts, colours, formats, widths and conditional formatting don't
  count as a changed layout. Moving, adding, copying or deleting an element does, and so does changing a chart's fields or
  type, a generated function, a parameter or the data source.
- The settings hold no passwords and no query text. If you change the data source or query in the web Report Designer, the
  next save removes them, because they were made for the old query.
- A file whose settings are damaged or too large opens as an ordinary report. Settings written by a newer version are kept,
  but not used.

In the web Report Designer, such a report has a **Quick | Designer** switch in the toolbar.

- It opens in Quick, or in Designer if its layout was edited by hand. A note then says what was changed.
- Quick shows the report as it is now, with your unsaved changes, and you change it there with Quick's own panels (see
  [The Quick editor](#the-quick-editor)). Each change goes to the server and comes back as the new report; nothing is
  saved until you choose **Save**.
- Other reports have no switch, and neither does a report whose data source or query was changed.

While Quick reports in `.prpt` files are on, no new older-style Quick report (`.xtable`) is made. Links to a new report
on a data model open the **New report** dialog with that model chosen, if you may read it. An older Quick report still
opens and saves, with a note; see [Older Quick reports (.xtable)](#older-quick-reports-xtable).

**What happens when you edit a Quick report in Designer**

- At the first change to the layout, a banner says **The layout is now edited by hand**, with **Undo…** and **Keep it**.
  Fonts, colours, formats, widths and conditional formatting don't count as a layout change.
- Quick then works in a limited way: you can change fields, filters, parameters, sorting and formats; change groups,
  totals and the layout in Designer.
- **Rebuild the layout…** makes the whole report from its Quick settings again. It lists what you lose, and what you
  keep: fields, groups, filters, totals and conditional formatting, and fonts, colours, column widths and alignment.
  **Undo** brings your layout back until you close the report.
- A Quick change that would lose edits made in Designer asks first (**Don't change** / **Change anyway**).
- Changing the data source or query in Designer asks first: Quick can't be used afterwards, and the next save removes
  the Quick settings.

A report doesn't open in Quick when its data source or query was changed, when it wasn't made in Quick, or when its
Quick settings can't be read or were written by a newer version. It opens in Designer, with a note that says why.

## The web Report Designer

The web Report Designer edits Report Designer reports (`.prpt`) in the browser. Reports made in the desktop Report
Designer open here, and reports made here open in the desktop Report Designer 11.1 or later.

### The screen

- **Tabs** at the top, one per open report. A dot marks unsaved changes; closing such a tab asks **Close without
  saving?** The page's address keeps the open tabs, so reloading or bookmarking reopens them. **New** and **Open** are
  at the right.
- **The toolbar**, from left to right:
  - **Quick | Designer**, for reports with Quick settings.
  - **Save** (Ctrl+S), **Undo** (Ctrl+Z), **Redo** (Ctrl+Shift+Z or Ctrl+Y), and the state: **Saved** or **Unsaved
    changes**.
  - **Zoom** (50 to 200 %).
  - **Edit**: Cut, Copy, Paste, Duplicate, Paste format, Delete.
  - **View**: rulers and grid (below).
  - **Report properties…** (see [Page setup and report properties](#page-setup-and-report-properties)).
  - **More**: **Files…**, **Texts…**, **Styles…**, **Wizard…** and **Save as template…**.
  - **Preview**, **Export** and **Arrange**.
- **Left**: the **Insert** palette, and below it the structure panel with three tabs: **Report** (the structure tree),
  **Data** (fields, data sources, parameters, groups and functions) and **Checks**.
- **Centre**: the report's bands, with rulers.
- **Right**: the selected element's type and **Name**, its **Link…**, **Delete element**, and its properties. With the
  report itself selected, a summary of its data sources, queries, parameters and files.

![The web Report Designer: palette and structure on the left, the bands in the centre, properties on the right](images/designer-guide/01-23-drop-field.jpg)

In Quick mode the toolbar has only **Save**, **Undo**, **Redo**, **Preview** and **Export**.

### Bands

A report is a stack of bands, printed in this order: **Page Header**, **Report Header**, **Group Header** (one per
group), **Details Header**, **Details** (once per row), **Details Footer**, **No Data** (when the query returns no rows),
**Group Footer**, **Report Footer**, **Page Footer**, and **Watermark** (behind every page). A **Band** element groups
elements inside another band.

- Click a band's name to select it; drag its lower edge to change its height; the arrow folds it on the canvas.
- A band's options (page breaks, visibility, background and so on) are in its properties. A group's header and footer
  options are in the group editor (see [Groups](#groups)).
- **Hide in the designer** (in the structure tree's menu) hides a band or element on the canvas only. It still prints.

### Adding elements

Click an element in the **Insert** palette to add it to the selected band, or drag it onto a band:

| Palette | What it prints |
| --- | --- |
| **Label** | Fixed text |
| **Text field**, **Number field**, **Date field** | A field's value, with a number or date format |
| **Message** | Text with fields in it, such as `Page $(PageNumber) of $(TotalPages)` |
| **Content** | A picture: embedded, linked, or one of the report's files (see [Images](#images)) |
| **Content field** | A picture from a field |
| **Rectangle**, **Ellipse**, **Horizontal line**, **Vertical line** | Shapes |
| **Band** | A band inside a band, to keep elements together |
| **Chart** | A chart (see [Charts](#charts)) |
| **Barcode**, **Bar sparkline**, **Line sparkline**, **Pie sparkline**, **Survey scale** | See [Barcodes, sparklines and survey scales](#barcodes-sparklines-and-survey-scales) |
| **Resource label**, **Resource field**, **Resource message** | Texts in the reader's language (see [Texts in other languages](#texts-in-other-languages)) |
| **Crosstab** | A crosstab (see [Crosstabs](#crosstabs)) |

New elements are 100 by 20 points, as in Report Designer. Sub-reports, tables of contents and indexes are added from the
structure tree's menu instead (see [Sub-reports](#sub-reports)).

**Fields from the Data tab.** Drag a field from **Data › Fields** onto a band to place a text, number or date field. On
the Details band a heading label is added to the Details Header too. Fields are listed as **Query columns**,
**Functions**, **Parameters** and **System values**. A new or renamed query, or a new sub-report, needs a save before its
fields are listed.

A field on the canvas shows its column's name from the data model, such as **Total Charges**, once the Data tab has
read the report's fields. Hover over it to see the field's id, such as `LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM`.
A field without a name shows its id.

That text stays on one line and is cut off at the field's edge, so the canvas draws the field and its band at the
height they print with. Labels and messages wrap as they print. The saved report, the preview and the exports aren't
affected.

### Selecting, moving and arranging

- **Select**: click an element; Shift-click or drag a frame on a band to select several. With several selected, the
  properties show the last one, and **(mixed)** where values differ; a change applies to all of them as one undo step.
- **Move and resize**: drag the element or its handles. Arrow keys move the selection by 1 point, Shift+arrow by the grid
  size. Escape cancels a drag.
- **Edit menu**: **Cut** (Ctrl+X), **Copy** (Ctrl+C), **Paste** (Ctrl+V), **Duplicate** (Ctrl+D, 10 points down and to
  the right), **Paste format** (Ctrl+Shift+V, the copied element's look), **Delete** (Del or Backspace). Up to 500
  elements and 8 MB can be copied, also into another report; an embedded image can't be copied to another report.
- **Arrange menu**: **Align** left, centre, right, top, middle or bottom (2 or more elements); **Distribute** edges,
  centres or gaps (3 or more); **Same size as the last selected** (width, height or both); **Bring to front**, **Bring
  forward**, **Send backward**, **Send to back**; and **Morph into**, which turns an element into another type (label,
  text, number or date field, message, content, content field, rectangle, ellipse or line) and keeps its place and look.
- **Right-click** a number field for **Add a total…**, or a chart for **Edit chart…**.
- Text is edited in the properties, not on the canvas.

![The Arrange menu](images/designer-guide/03-14-align.jpg)

**The View menu** (remembered for you): **Rulers** and the **Ruler unit** (inches, millimetres, centimetres or points);
**Show grid**, **Snap to grid**, **Grid size (pt)** (5 at first) and **Divisions**; **Snap to elements**; **Show guide
lines** and **Snap to guide lines**; **Alignment hints**; **Highlight overlapping elements**; and **Reset to Report
Designer's defaults**. Click a ruler to add a guide line; drag it to move it; drag it off the ruler, double-click it,
or select it and press Delete to remove it.

**The structure tree** (Report tab) lists every band, group, element and sub-report. Click to select (Shift, Ctrl or Cmd
to add), drag rows to reorder or move elements between bands, and double-click to open a sub-report, table of contents,
index or crosstab. Its menu has the actions of the selected item: open, add or delete sub-reports, tables of contents
and indexes, cut, copy, paste, duplicate, bring to front, send to back, hide in the designer, and delete.

### Properties

The properties of the selected element have three tabs:

- **Style**: position and size, font, colours, borders, padding, and the other styles of that element.
- **Attributes**: its field, format, value, link, style class and the other settings of that element.
- **Formulas**: the properties worked out by a formula.

**Find a property** filters them. **Expert** shows the rarely used ones. A value that the element inherits from its band,
or gets from a stylesheet rule, is shown in grey (for example `20 (rule .header1)`); the reset button clears a value so
it inherits again. Lengths are in points, or in % of the band.

- **ƒ** next to a property works it out with a formula for each row, for example a red text colour for negative values.
- Number fields have **Number format…** and **Conditional formatting…**, date fields **Date format…**, and messages
  **Edit message…**. Each format dialog shows samples.
- **Link…** makes an element a link: **Goes to** no link, a report or other Studio content (drill-down, with parameter
  values), a web address, or a formula; with a tooltip, and where it opens (the same window, a new one, and so on). Links
  work in the viewer and in HTML, PDF and Excel output, not in the preview.

![A formula on a property](images/designer-guide/02-11-style-formula.jpg)

Some parts of a report made in the desktop Report Designer can't be edited on the web, such as raw HTML or script
attributes and kinds of elements the web doesn't know. A banner lists them; they're shown read-only, saved exactly as
they are, and can be deleted as a whole. **Edit in Report Designer** downloads the report for the desktop Report Designer.

## Data sources

A report's data comes from its data sources, each with one or more queries. The report uses one query (the one with the
selected radio button in **Data › Data sources**); parameters and sub-reports can use the others.

**Add data source** opens one menu of the kinds, each with a line on what it is for: **SQL**, **Metadata**, **OLAP**,
**XML** and **CDA** (when the CDA plugin is installed) read data from somewhere; **Table**, **Sequence** and **External**
make or receive it; administrators also see **PDI transformation**, and **Script** while scripting is allowed. Each data source has an edit button,
**Add a query** and delete; each query has **Rename**, **Preview the first rows** (the first 100) and **Delete**. A new or
renamed query is saved before it can be previewed. A data source has at most 200 queries.

Data sources of other kinds, made in the desktop Report Designer, are kept as they are; the web designer doesn't run
them, so such a report is previewed in Report Designer.

### Metadata (business models)

A **Metadata** data source asks a business model (a data model or dataset) for rows, without SQL. It's the easiest
source, and what the example reports use.

- **Model**, then **Fields**: the columns to return, each with **Total of** to add them up.
- **Filters**: a field, a condition and a value, or a report parameter, so the reader chooses the value.
- **Sorts**, and **Distinct rows**.
- **Edit as MQL…** shows the query as text, for conditions the builder can't make. Writing it needs **Write Report
  Queries**; the server checks it before saving.

You see only the models, fields and rows your permissions and the model's row-level security allow, and so do your
readers.

![A Metadata query: columns, filters with a parameter, and sorts](images/designer-guide/01-07-query-filter-param-sort.jpg)

### Table (typed-in data)

A **Table** data source holds a small table you type in: columns with a type, and rows. Up to 100 columns, 10,000 rows and
200,000 values. Good for targets, labels and lists of choices.

### SQL

An **SQL** data source runs SQL on a database connection. **+ SQL** in the Data tab adds one; **Edit SQL** next to it
changes its connection and queries. Two example reports were built this way, only by clicking in the web designer, on
the sample databases. Their files are in [examples/sql-reports](examples/sql-reports):

- *Support SLA by Priority* (Flowboard SaaS): a query with parameters, a list that depends on another list, groups
  with totals and a percentage of totals.
- *Encounters and Charges by Department* (Meridian Health): a query joining four tables, and a list that stores an id
  but shows a name.

**Before you start**, an administrator approves the connections reports may use. Until then the connection list is
empty. An administrator approves them with **Approved data sources…** in the SQL data source's connection list (see [For administrators](#for-administrators)).

#### The SQL assistant

With the report assistant on, a saved SQL data source's editor has an **SQL assistant** above the query. You need the
**Write Report Queries** permission, and the connection must be approved and saved: the assistant reads the saved one.

- **Write**: say what the query should return, for example *total sales per region this year, largest first*.
- **Explain**: what the query in the editor does, in plain words.
- **Fix it**, after **Run query** failed: a corrected query, with what was wrong.

The assistant is sent your request, your query, the error you saw, and the names and types of the connection's tables
and columns and of the report's parameters. It never gets rows. Every query it proposes is checked before you see it:
it must be a single SELECT that passes the same read-only rules as queries you write, and it may name only the
connection's own tables. A proposal that fails is shown with why and can't be used. **Use this query** puts it in the
editor; nothing runs until you choose **Run query**, and nothing is saved until **Apply** and **Save**.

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

**The SQL editor's fields**

- **Server connection**: the server's connections (the ones in the console's **Connections and models**), each with its
  database type. Approved ones can be chosen; an administrator also sees the others, marked *not allowed in reports*,
  with **Approve for reports**. **Custom connection (advanced)**, folded away, takes a JDBC address, driver, user and
  password where the server allows it. A saved password is shown only as *saved*, with **Replace…**.
- **Query**: one `SELECT` (up to 20,000 characters, at most 20 parameters). `${name}` is a parameter. Backslashes aren't
  allowed.
- **Row limit** (up to 1,000,000; empty means none) and **Timeout (s)** (up to 3,600).
- **Run query** runs it on the saved connection and shows the first 100 rows.

### OLAP (MDX)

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
can't run the report, and is told that the report's data isn't available to them.

![The report as a Regional Manager West](images/mdx-reports/21-14-mdx-role-west.jpg)

What was checked for the three reports:

- the totals match the same question asked in Analytics Studio and the same SQL on the database (*Procedures*:
  9,060 and $9,880,360; *MRR*: $1,372,582 new and $1,423,022 net new in 2025; *Allowed amount*: $6,493,846 for all
  regions, $1,492,541 for West);
- the PDF, Excel and HTML exports;
- two non-administrators (Business Analyst and Report Author) ran the reports on the Healthcare and SaaS cubes; the
  two regional managers saw only their own part of the third;
- Report Designer's own libraries open the files, save them again and reopen them without errors.

The OLAP editor's **Mode**: **Banded** (a column for each level), **Denormalized**, or **Legacy banded**. Parameters in
MDX are written as `Parameter("name", STRING, "default")`, not `${name}`.

### PDI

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

### XML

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

### Sequence, CDA, external and olap4j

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

### Scriptable

A **scriptable** data source makes its rows with a script. Scripts run inside the server, so they are off by default:

- **Allowing scripting** is done on the server only. An administrator with access to the server's files puts
  `scripting.json` holding `{"enabled": true}` in `pentaho-solutions/system/studio-reporting-settings`, next to the
  approved data sources. Nothing on the web changes it; any other content, or no file, means off.
- **While scripting is off**, a report's scriptable source is shown read-only and kept exactly as it is when the report
  is saved. The report still runs as before when viewed.
- **While scripting is allowed**, administrators (only) see **+ Script** and the edit button: the language
  (JavaScript or Groovy), each query's script, and the start and end scripts.
- The web designer never runs a script, not even while scripting is allowed: preview such a report in Report Designer.

## Parameters

Parameters ask the reader for values, such as a year or a region, and pass them to queries, formulas and sub-reports.
**Data › Parameters › Edit…** opens the parameter editor; **Preview** in it shows the questions as a reader sees them.

- **+ Plain** adds a parameter whose value is typed or picked; **+ List** one whose choices come from a query. Other kinds
  of parameters, made in the desktop Report Designer, are kept and edited there.
- **Name** (used in queries as `${name}` and in formulas as `[name]`), and **Value type**: Text, Whole number (and its
  long and short kinds), Decimal, Float, Exact decimal, Number, True/false, Date, Date (SQL), Timestamp, or Any.
- **Label**, and **Control**: Automatic, Drop-down, List, Radio buttons, Check boxes, Toggle buttons, Text, Multi-line
  text or Date picker.
- **Several values**, **Required**, **Hidden**.
- **Default value** (one per line when there are several; dates as `yyyy-MM-dd`), or **Default formula**, worked out at
  each run (for example `=TODAY()`).
- **Data format**, a **Post-processing formula** that changes the value after the reader chose it, and for dates a
  **Time zone**: the default, the server's, the viewer's, or UTC.
- For a list: **Values from query**, **Value column** and **Label column** (store an id, show a name), **Visible items**,
  **Strict values** (only values from the list), **Re-evaluate on failed values** (work out the default again when the
  chosen value is no longer a choice) and **Auto-fill selection**.

![The parameter editor](images/designer-guide/01-13-parameter-list.jpg)

### The parameter assistant

With the report assistant on, the parameter editor starts with the **Parameter assistant**. Say which parameters the
report should ask for, for example *a date range on the order date and a region filter*, and choose **Propose**. It works
on the saved report: save first if you changed its query.

- Each proposal lists the parameters with their type, where their choices come from, their default and the filter they
  put on the report's query. The server checks every one against the report before it is shown: columns must be columns of
  the report's query, names must be new, defaults must fit the type, and default formulas must pass the reporting engine.
  A proposal that fails is shown with what's wrong and can't be added.
- **Add to the list** puts the parameters in the editor, to review and change like any other. Nothing changes in the
  report yet.
- **Apply** adds them, as one step that **Undo** puts back. When the report's query is SQL the web designer can change, it
  also wraps the query with the filters (`SELECT * FROM (your query) q WHERE q.REGION IN (${Regions})`), and adds a query
  for each list of choices (`SELECT DISTINCT q.REGION FROM (your query) q ORDER BY 1`, named `RegionsValues`). A parameter
  you delete before Apply leaves no filter or query behind.
- Otherwise the parameters are added without filters or lists of choices, and the assistant says so: add them to the query
  yourself. The same goes for a column whose name needs quotes in SQL.

The assistant is sent your request and the names and types of the report's fields, parameters and system values, never
the query or the data.

A list whose query uses another parameter changes its choices when that parameter changes (cascading). The editor's
preview shows the first 500 values of a list. A report has at most 200 parameters.

**System values** are fields every report has: `env::username` (the reader), `env::roles`, `env::locale` (and its
language and short forms), `env::serverBaseURL`, `env::pentahoBaseURL`, `env::hostColonPort`, `env::requestURL` and
`env::solutionRoot`. They are under **Data › Fields › System values**. Names starting with `env::` are reserved.

### Passing values to a sub-report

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

## Groups

Groups divide the rows, for example by region and then by month, each with a header and a footer for headings and
totals. **Data › Groups › Edit…** opens the group editor.

- Groups are listed outermost first: each one nests the next. Sort the query by the same fields.
- Each group has a **Name** and its **Group fields**. A group with no fields is one group for the whole report.
- **Header**: **Repeat on each page**, **Sticky (in sub-reports too)**, **Page break before**.
- **Footer**: **Repeat on each page**, **Sticky**, **Page break after**.
- **Keep the group together on one page when it fits**.
- **Move out**, **Move in** and delete (with its header and footer) change the nesting.

![The group editor](images/designer-guide/01-15-groups.jpg)

A report keeps at least one group, and has at most 64. The groups of a crosstab report can't be changed on the web.

## Functions and formulas

**Functions** work out values as the report runs: totals, counts, running totals, percentages, page numbers, row
banding and more. Their results are fields you can place like any other.

- **Add a total…** (right-click a number field) is the quick way: **Sum**, **Count**, **Average**, **Minimum** or
  **Maximum**, placed in the footer you choose, or **Percent of total** or **Running total**, placed next to the field;
  **For** and **Starting again with** a group or the whole report. Name the group first.
- **Data › Functions › Edit…** lists every function the reporting engine offers, by kind. Choose the **Function type**,
  **Add the function**, then give it a **Name** and fill in its properties (the required ones first; **Show expert
  properties** for the rest). Functions can be moved up and down and deleted. Up to 50 new functions per save, and 1,000
  in a report.
- Functions that run scripts or transformations are marked *restricted* and are read-only on the web.

![The function editor](images/designer-guide/01-26-function-formula.jpg)

Useful functions: **Sum**, **Count**, **Average** and friends for groups; **Sum Quotient** to divide sums (a percentage
that is never an average of percentages); **Percent of Total**; **Sum (Running)**; **Page of Pages**; **Row Banding**
(alternating row colours); **Hide Repeating**; and **Open Formula** for anything else.

**Formulas** use the reporting engine's formula language (OpenFormula, as in spreadsheets): fields in square brackets,
arguments separated by `;`, for example `=IF([Margin] < 0; "#b71c1c"; "#000000")`. The formula editor has:

- the fields (query columns, parameters, system values), with **Find a field** when there are many;
- the functions by **Category**, with **Find a function** and **Insert**;
- a live check (**The formula is valid; uses…; reads…**). **Save formula** works only when it is valid;
- **Evaluate against the report's first row**, which shows the result and the row used;
- **Remove formula**;
- the **Formula assistant**, when an administrator has turned the report assistant on: say what the formula should work
  out (for example *margin as a percentage of revenue*) and choose **Write**; **Explain** says what the formula in the
  editor does; **Fix it**, shown when the formula fails, proposes a corrected one. Every proposal is checked by the
  reporting engine first, and may use only this report's fields. **Use this formula** puts it in the editor; nothing is
  saved until **Save formula**. When the engine refuses the assistant's formula twice, it is shown with the engine's
  error and can't be used. The assistant is sent the fields' names and types, never their values.

A formula has at most 10,000 characters. `SINGLEVALUEQUERY` and `MULTIVALUEQUERY` aren't allowed on the web. There is no
`ROUND`; use `INT`, or a number format. To use an MDX column, put its name in quotes inside the brackets:
`["[Measures].[Margin]"]`.

## Crosstabs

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

## Charts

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

## Barcodes, sparklines and survey scales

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

## Sub-reports

A sub-report is a report inside the report, with its own data, groups and layout: for example the order lines under
each order, or a second table on the same page.

- **To add one**, right-click a band in the structure tree and choose **Add a sub-report here**, or **Add a banded
  sub-report** (which runs after the band). Banded sub-reports go in the report or a group header or footer, the details
  header, details or footer, or No Data.
- **To open one**, double-click it, or right-click it and choose **Open sub-report**. It opens in its own tab, with a
  path back to the report. Saving saves the whole report.
![A sub-report open in its own tab](images/designer-guide/09-02-sub-report-open.jpg)

- It has its own data sources, groups and functions in its Data tab. Its parameters are the values it imports from the
  report around it (below).
- A sub-report can't be moved to another band yet; delete it and add it again there.

## Tables of contents and indexes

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

## Images

An image is either **embedded** (a PNG, JPEG or GIF of up to 5 MB and 40 megapixels, saved inside the report) or
**linked** to a web address that the server fetches each time the report runs. Linked images must be on the public
internet. Addresses on the server itself or on a private network (localhost, 10.x, 192.168.x, cloud metadata
addresses and the like) are refused, as are addresses with a user name or password. To use images from an internal
server, embed them, or ask an administrator to list the hosts images may be linked from (see
[For administrators](#for-administrators)).

An image can also be one of the **report's files** (below), which several elements can share. To replace an image
embedded in an element, open **Files…** and choose **Replace** next to the element.

## Report files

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

## Texts in other languages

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

## Styles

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

## Templates and the report wizard

**New › Report › From a template** starts a report from a finished look: Report Designer's four templates (Cobalt,
Jade, Maple and Nickel), and the reports in the repository's templates folder (`/public/Templates`). The new report is
the template as it is, named after the new file: its bands, styles, page setup and sample query. Change the data in
Designer's Data tab.

**Save as template…** in the designer's toolbar copies the saved report into the templates folder under a name you
choose, so that others can start from it. Unsaved changes have to be saved first. A template with the same name is
replaced only after you confirm.

Who can see and add templates depends on the folder's permissions. The folder isn't made automatically: an
administrator creates it, and can choose another folder (see [For administrators](#for-administrators)).

### The report wizard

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

## Checking a report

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

## Page setup and report properties

**Report properties…** in the toolbar has three tabs:

![Report properties: the Page tab](images/designer-guide/01-18-properties-page.jpg)

- **General**: title, author, description, subject and keywords.
- **Page**: paper (Letter, Legal, Tabloid, Executive, A3, A4, A5, B5 or a custom size), orientation (portrait, landscape
  or reverse landscape), the unit (inches, millimetres or points), and the four margins. A side of the paper is at most
  200 inches, margins can't be negative, and at least half an inch must be left to print on. A report with several page
  formats has its page setup changed in the desktop Report Designer.
- **Output**: **Preferred output** (ask when run, PDF, HTML on pages or on one page, Excel, CSV, rich text or text), and
  **Lock it**, so readers get that format; and the HTML and CSV character encodings.

## Previewing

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

## Exporting

**Export** in the designer's toolbar makes a file from the report as it is now, with your unsaved changes and the
preview's parameter values. Nothing is saved.

| Format | Notes |
| --- | --- |
| **PDF** | As it prints. Only the columns of a wide crosstab that fit on the page |
| **Excel (XLSX)**, **Excel 97–2003 (XLS)** | A page break starts a new sheet. Crosstabs have every column |
| **CSV** | The rows, without layout |
| **Rich text (RTF)** | For Word. No charts, barcodes or PNG images |
| **HTML** | A web page with charts and pictures |
| **Plain text**, **XML** | Text, and the report's content as XML |

![The Export menu](images/designer-guide/01-41-export-menu.jpg)

Each query of an export returns at most 50,000 rows; when one was cut, the file's name says so. An export is at most
64 MB, and stops after 60 seconds. Run the saved report from the console for a larger one.

In the console's viewer, **Download** offers the formats the report allows, and **View as** switches between the web page
and PDF.

## Saving

- **Save** (Ctrl+S) saves the report over its file, as you. If someone else saved it since you opened it, the save is
  refused; reopen the report to see their changes.
- **A new report** is a draft until its first save, which asks for a folder and a name (**Home** and **Public** are
  shortcuts). If a report with that name is already in the folder, the designer asks **Replace the report?**:
  **Replace it**, or **Choose another name**. Drafts are
  kept in a hidden folder in your home folder; up to 20, and a draft left for 7 days is deleted.
- **Unsaved changes** are marked by a dot on the tab. Closing the tab asks first, and so does the browser when you leave
  the page.
- **Undo** and **Redo** cover every change since the report was opened, including changes in dialogs (each **Apply** is
  one step). A wizard run can't be undone; where the repository keeps versions, the earlier one is there.
- There is no **Save as** in the designer. To copy a report, use **Duplicate** or **Copy** in **Files**.
- **Sizes**: a report can be up to 50 MB (200 MB unpacked); up to 100 files inside it, with images up to 5 MB and
  resource bundles up to 1 MB, and up to 20 MB of new files per save.

Files the web designer saves are stamped with the server's reporting version (11.1), as Report Designer stamps the files
it saves. **Report Designer 11.0 can't open them**; use Report Designer 11.1 or later.

## Publishing, opening and sharing

A saved report is published: everyone who may read its folder can open it in the console.

- **Files** lists reports with the other content. A row's menu has **Open**, **Open in new window**, **Edit** (the web
  designer), **Run in background**, **Schedule…**, **Add favorite**, **Download**, **Share…**, **Cut**, **Copy**,
  **Paste**, **Move…**, **Duplicate**, **Rename**, **Info** and **Send to trash**. Which ones you see depends on your
  permissions on the file.
- **Opening a report** shows it in the console's viewer. Its parameters are on the left (**Show parameters** / **Hide
  parameters**); the report runs as soon as every required parameter has a value, or when you click **View report** if
  the report asks for that. The toolbar has **View as** (web page or PDF), page buttons, **Copy link** (a link that opens
  the report with these parameter values), **Refresh** (fresh data), **Print** and **Download**. A long run shows its
  progress and can be cancelled. **More › Classic viewer** opens the reporting engine's own viewer, for features this
  viewer doesn't have.
![A report in the console's viewer](images/designer-guide/09-06-console-viewer.jpg)

- **Sharing**: **Share…** or **Info › Sharing** sets who may read, write, delete or manage the file: users, roles, or
  everyone who can sign in. **Use the folder's permissions** makes the file follow its folder.
- **The desktop Report Designer**: **Download** the `.prpt`, or use **Edit in Report Designer** in the web designer's
  banner. Upload a changed file again in **Files**.

## Scheduling

A schedule runs a report on the server on a timetable and saves the output to a folder, and can email it. In **Files**,
choose **Schedule…** in the report's menu, or in the viewer. The schedule starts with the viewer's current parameter
values.

- **Output file name**, with **Append a timestamp to the name** and its format.
- **Save output to**: a **Helix folder** (**Overwrite files with the same name**, otherwise a number is added), **Cloud
  storage**, or for a `.prpt` a **Database table** (the rows are added, or replace the table's rows).
- **Repeat**: once, every few seconds, minutes or hours, daily, weekly (or weekdays), monthly (a day, or the first …
  last weekday), yearly, or a cron expression; **Starting**, **At**, **Ending (optional)**, **Time zone**, and a preview
  of the next runs.
- **Report parameters**: the report's own parameters, as in the viewer. The **output format** is chosen here too. The
  schedule can't be saved until every required parameter has a value.
- **Email the output**: To, Cc, Bcc, Subject, Message and the attachment's name. This needs the server's mail settings.
- **Schedule owner** (administrators): the user the schedule runs as.

![Scheduling a report](images/designer-guide/09-05-schedule.jpg)

The console's **Schedules** page lists every schedule with its next and last run, owner and state (Active, Paused,
Finished, Error, Blocked). Each has **Run now**, **Pause** / **Resume**, **Edit**, **Delete** (output already made stays)
and **History**. **Run in background** runs a report once, now, and saves its output.

Older Quick reports (`.xtable`) are scheduled from their own **Schedule…** button too, which can also make an **alert**:
see [Older Quick reports (.xtable)](#older-quick-reports-xtable).

### Bursting

Helix has no bursting: a schedule doesn't make one output per value (per customer, per manager) with a recipient list
read from the data. What comes closest:

- **One schedule per value**: give each schedule its own parameter values (for example one region), its own output name
  or folder, and its own email recipients.
- **A report per reader**: readers who open the report see only their own rows when the data model's row-level
  security, or the cube's roles, limit them.
- **Alerts** on older Quick reports deliver only when a condition on the data holds.

## Reports on dashboards

Studio Dashboard shows reports as table widgets, and dashboard filters apply to them there. A `.prpt` made in Quick shows
as its Quick table to every dashboard reader who may read the report; a report made only in Designer has no table view
for dashboards. A dashboard can link to a report with prompt values filled in, and the report then shows **← Back to**
the dashboard. Converting a Quick report leaves dashboards on the old file.

## The example reports

A new server comes with example reports, made only in the web designer, in the console under **Files › Public**. They
are also in this repository, under [samples/](../samples/) and [examples/](examples/).

**On business models (Metadata)**, built step by step in the [illustrated guide](report-designer-guide.md):

| Report | Folder | Shows | Main features |
| --- | --- | --- | --- |
| Encounter Summary | Meridian Health › Reports | Visits, days of stay and charges by region, facility and department | Parameter, groups, totals, page setup |
| Lab Results Review | Meridian Health › Reports | Lab results that need attention | Cascading parameters, formulas, conditional formatting |
| Patient Sheet | Meridian Health › Reports | One page about one patient | Image, barcode, shapes, bands |
| MRR Review | Flowboard SaaS › Reports | Monthly recurring revenue for a year | Charts, sparklines, summary figures |
| Support Tickets | Flowboard SaaS › Reports | One customer's tickets by priority | Survey scale, target of a link |
| Customer Health | Flowboard SaaS › Reports | Survey scores per customer | Filter on a total, arrows, links |
| Chart Gallery | Flowboard SaaS › Reports | Product usage by region | All 17 chart types |

**On SQL**, in [examples/sql-reports](examples/sql-reports): *Support SLA by Priority* and *Encounters and Charges by
Department* (see [SQL](#sql)). **On MDX**, in [examples/mdx-reports](examples/mdx-reports): *Procedure Charges by
Category*, *MRR Movement by Month* and *Allowed Amount by Region* (see [OLAP (MDX)](#olap-mdx)).

To use a file on a server that doesn't have it, upload it in **Files**. The Metadata reports need the healthcare and saas
sample models.

## Older Quick reports (.xtable)

Before Quick reports were `.prpt` files, Studio Report saved them as `.xtable` files. They still open, run, save and
schedule, in their own page, which has the Quick editor described above and these extras:

- A note says it is an older Quick report. **Save as** makes a `.prpt` with its Quick settings, which opens in Quick and
  in Designer.
- **Copy link** copies a link with the current prompt values. **Print layout** shows the report paginated, as it will
  print. **View** hides the editor so the report can be read.
- **Export**: PDF, Excel (.xlsx), Word (.rtf), CSV and Web page (HTML); **Save a copy for Report Designer (.prpt)…**; and
  **Open in Report Designer…** (below).
- **Schedule…** runs it on a timetable: **Repeat** once, daily, weekly or monthly; a folder; a format (PDF, Excel, Word,
  CSV or HTML); **Values for this schedule** for each prompt; and **Also email the result**. It can also be an **alert**:
  **Only deliver when a condition is met**: any row, every row, the grand total or the number of rows, compared with a
  value. When the condition isn't met, nothing is saved or emailed; when it is, the email starts with the rows that
  matched.
- **Import Interactive Reports…** turns Interactive Reports (`.prpti`) from your computer or the repository into
  `.xtable` reports, without replacing anything, and lists for each file what was carried over exactly, approximately or
  not at all. Up to 200 files of 10 MB at a time.

### Opening an older Quick report in the web Report Designer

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

**Converting all Quick reports** (administrators): **New › Convert Quick reports…** gives each `.xtable` in a folder and
its sub-folders a `.prpt` next to it, with the same name, owner and permissions, which opens in Quick and in Designer.
**Check** shows what would happen; **Convert** does it, up to 5,000 files per run. Links, favourites and schedules lead
to the new report, unless the old one is edited later. The `.xtable` files stay until **Remove originals…** moves them
to the trash, where they can be restored. Schedules of a Quick report in the trash stop running; schedule its converted
report instead.

## Messages and what to do

| Message | What it means | What to do |
| --- | --- | --- |
| **Explore only** / *Making and saving reports needs the Create Content permission* | You may look, not save | Ask an administrator for Create Content |
| *…needs the Write Report Queries permission* | You changed or ran a query you wrote | Ask an administrator for the permission, or use the report's saved queries |
| *…isn't approved for reports; an administrator approves connections* (or catalogs) | The connection or catalog isn't on the approved list | Ask an administrator to approve it, or choose an approved one |
| *This data can't be opened. Its data model … doesn't exist, or you don't have access to it* | The model was removed, or you may not read it | Ask an administrator |
| *This report uses a field you can't see, or that was removed from its data model* | A field is hidden from you | Ask an administrator, or remove the field |
| *The report was changed since you opened it; reopen it to see the changes* | Someone else saved it | Reopen it, and make your change again |
| *You can't save changes to this report, so they can't be previewed* (or exported) | You have no Write on the file | Save a copy you may change, or ask for Write |
| *You are already opening 2 reports; try again in a moment* | Two reports are opening, saving or being read for you at once | Wait; the designer tries again by itself for a few seconds |
| *You already have 2 previews running; try again in a moment* | Two previews or exports are running for you | Wait for one to finish |
| *The preview took longer than 60 seconds and was stopped* | The report is slow or large | Filter its data, or set a row limit |
| *The report has more than 500 pages, more than the preview shows* | It's too long to preview | Filter its data, or export it |
| *The preview stops at the first 10,000 rows of the report's query; totals and charts cover only those* | The query returned more | Filter, or run the saved report for all rows |
| *The export is larger than 64 MB; run the saved report to export it in full* | The export was too large | Run it from the console |
| *Give the marked parameters a valid value to run the report* | A required parameter is empty or wrong | Fill it in beside the preview |
| *… part(s) of this report can't be edited on the web yet* | The report has parts the web doesn't edit | Leave them, or edit them in the desktop Report Designer |
| *The web designer doesn't run this type of data source*, *…has a script, which the web designer doesn't run* | The data source runs only in the desktop Report Designer or the viewer | Preview it in Report Designer; it still runs in the viewer |
| *The report is larger than N MB unpacked*, *…holds more than N files* | The report is over a size limit | Remove pictures or files from it |
| *Quick isn't available for this report* | No usable Quick settings | Work in Designer |
| *This change loses edits made in Designer* | A Quick change would replace hand edits | **Don't change**, or **Change anyway** |
| *Save the file first: schedules run the saved version* | The report has unsaved changes | Save, then schedule |
| *Your session has ended* | You were signed out | Sign in again to keep working |

Messages that end in *(error …)* mean something failed on the server. Give the number to an administrator: it is in the
server's log.

## For administrators

**Permissions.** Give **Create Content** to people who make reports, and **Write Report Queries** only to people you
trust to query the databases directly (with it they write SQL and MDX on the approved connections and catalogs). Both are
under **Administration › Users & Roles**. See [Who can do what](#who-can-do-what).

**Approved data sources.** Reports may query only the connections and Mondrian catalogs an administrator approved. Open
an SQL or OLAP data source's connection list and choose **Approved data sources…**, tick the ones reports may use, and
save. Until then the lists are empty. If another administrator saved the list while you had the dialog open, your Save
is refused with *Another administrator changed this list while you were editing*; the dialog then shows their list with
your ticks kept, and **Save** again stores both. A connection's database account should be read-only. The list is kept in
`pentaho-solutions/system/studio-reporting-settings/sources.json`, next to the server; edit it only through the dialog.
Only the server's JNDI connections, and JDBC addresses for the usual databases (PostgreSQL, MySQL, MariaDB, SQL Server,
Oracle, Db2, HSQLDB, H2, Snowflake, Redshift and Vertica), are accepted, and connection options that can run code or read
files on the server are refused.

An approved connection stays approved only while it is the same connection. If it is deleted, or renamed, it leaves the
list, and a new connection made later with the same name isn't approved until you tick it again. (A connection the
server keeps without an id is approved by its name alone.) The same list is behind **Allow in reports** in the console's
**Connections and models**. A list saved by an earlier version is tied once to the connections that have those names; a
name no connection has any more is dropped. Each change is noted in the server log.

**Scripting.** Scriptable data sources are off. To allow administrators to edit them on the web, put a file
`scripting.json` holding `{"enabled": true}` in `pentaho-solutions/system/studio-reporting-settings`. Any other content,
or no file, means off. The web designer never runs scripts.

**Transformations for PDI data sources** follow the data sources' transformation settings (the folder, by default
`/public/datasets/transformations`, and whether steps that run code are allowed), set in the data access settings.

**System properties** (add them to the server's Java options, for example `-Dname=value` in `CATALINA_OPTS`):

| Property | Default | What it does |
| --- | --- | --- |
| `studio.reporting.quickInPrpt` | `true` | `false` turns Quick reports in `.prpt` files off: New › Report offers no Quick report, reports are saved without Quick settings, and reports that have them open in Designer. The switch stays for this release only |
| `studio.reporting.designer.templateFolder` | `/public/Templates` | The repository folder of your organisation's templates. Must start with `/`. Create the folder, and set who may read it and add to it |
| `studio.reporting.designer.imageHosts` | empty (any public address) | A comma-separated list of hosts images may be linked from, such as `*.corp.example,cdn.example.com`. Only those hosts are then accepted, and they're trusted even on a private network |
| `helix.prpt.maxUnpackedMB` | `200` | The most a report may unpack to, in MB |
| `helix.prpt.maxEntries` | `10000` | The most files inside a report |
| `helix.prpt.maxRatio` | `100` | How many times larger than its packed size one file in a report may unpack |

The three `helix.prpt` limits also apply when the server imports a `.prpt`, and take effect without a restart.

**Fixed limits** (not settings): 2 reports opening or saving at once per user, 2 previews or exports at once per user,
60 seconds per preview or export, 10,000 rows per query in a preview and 50,000 in an export, 500 preview pages, 64 MB per
export, 100,000 rows and 120 seconds for an older Quick report's query, and 20 drafts per user, kept 7 days.

**Mail** for emailed schedules is set in **Administration › Mail server**.

**The report assistant** is off until you turn it on. It uses the AI provider set for all assistants under
**Administration › AI providers** in the Console; with none set it isn't offered. In the web designer choose
**More › Report assistant settings** and tick **Turn on the report assistant**. The same dialog lists recent requests
(the user, the data or report, the first 300 characters of the request, the outcome, and the calls and tokens used), newest first,
with a filter by user. Only administrators see it. The newest 1,000 requests since the server started are kept. Users
need **Create Content**; each may ask 20 times an hour, report drafts, formulas, parameters and SQL together. The setting is kept in
`pentaho-solutions/system/studio-reporting-settings/assistant.json`.

The SQL assistant reads a connection's table and column names as the author, and refuses a proposed query that isn't
read-only or names a table the connection didn't list. That check is a helpful filter, not the security boundary: what
a query can read is decided by the connection's own database account, as for any query an author writes. Give report
connections accounts that may only read what reports should show.

**Scheduled summaries** add a short paragraph, written by the assistant, to a scheduled report's email and, for Quick
reports, at the top of the report.
They are off for every schedule until you tick it under **Scheduled summaries** in the same dialog. This is the one part
of the assistant that sends report figures to the AI provider: the report's grand totals and the same totals from the
schedule's previous run. With **Group names** also ticked, it sends the names and totals of the report's ten largest
groups too. Group names are values from the data, such as customer names. No rows are ever sent.

- Schedules of Quick reports (`.xtable`) and of Report Designer reports (`.prpt`, Quick reports saved as `.prpt`
  included) are listed. For a `.prpt`, the summary goes in the email only and the report file is unchanged. Its
  figures are the numbers printed in the report footer and, with **Group names**, in the first grouping's footer. A
  report with no numbers in its report footer gets "Summary skipped: the report shows no totals".
- The schedule's owner also sees the last run's summary, or its "Summary skipped" line, as a note on the schedule's row
  on the **Schedules** page, so a schedule that only saves to a folder still shows it. The note goes when the schedule
  is no longer ticked or a run fails.
- For a Quick report, the paragraph goes above the title when the report header stacks its content, as Studio's own Quick
  reports do. A Quick report converted to `.prpt` whose header was laid out freely (elements placed by position) gets
  the paragraph in the email only, so it never covers the title.
- Each run checks again that the assistant is on, that a provider is set, and that the schedule's owner still has
  **Create Content**. The summary is written as the owner, from figures the run has already computed; no extra query is run.
- A schedule drops off the list when its owner or its report changes, so a new owner or report has to be ticked again.
- The summary is kept only if every number in it is a figure the report shows (as printed, such as `$1,234.50` or `12.5%`,
  or rounded), a difference from the previous run, or a percentage change. Otherwise, and whenever the assistant is
  off, over the limit or doesn't answer, the report carries a one-line "Summary skipped" note instead. The report itself
  is always delivered.
- The label ("Summary written by the AI assistant", with the date) is in the server's language: English, German,
  Spanish, French or Chinese. Other languages get English.
- **Summaries per day** limits the whole server (50 by default; with 0, ticked schedules get the "Summary skipped" note). Each summary and each refusal is
  in the request list, with its calls and tokens.
- The list, the limit and each schedule's previous figures are kept in
  `pentaho-solutions/system/studio-reporting-settings/scheduled-summaries.json`.

## Limits, tips and questions

**Why can't I save?** You need **Create Content**, and **Write** on the folder. The designer shows **Explore only**
without the first.

**Why is the connection list empty?** No connection is approved for reports yet. Ask an administrator.

**Why does my preview stop or show fewer rows than the report?** The preview reads at most 10,000 rows of each query and
stops at 60 seconds or 500 pages. The saved report, run from the console, has no such limits.

**Why are my changes gone after I opened the report in Quick?** They aren't: switching modes changes nothing. If Quick
rebuilt the layout, **Undo** brings it back until you close the report.

**Can I make one output per customer?** Not in one schedule: see [Bursting](#bursting).

**Why does a field show `..`?** Its value doesn't fit. Make the field wider, the font smaller, or the number format
shorter.

**Why does my watermark not show in the preview?** The preview is drawn as a web page; the watermark prints in the PDF.

**Why do arrows from conditional formatting print as ^ > v in a PDF?** The PDF's standard fonts have no arrows.

**Why are the report's fonts different on another server?** A report prints with the fonts installed on the server. A
font the server doesn't have is replaced; use common fonts, or ask an administrator to install yours.

**What can't the web designer do yet?** Edit raw HTML or script attributes, community charts, and data sources that run
code; move a sub-report to another band; and run scripts. Such parts are kept, and the desktop Report Designer edits
them.

Screenshots on this page were taken on test servers with the Steel Wheels, healthcare and saas sample data.
