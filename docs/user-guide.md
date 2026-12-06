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

Each column's menu sets its **Aggregation** (sum, average, count, count distinct, min, max) and its **Summary** at
group and report level. It can also add a calculation: running total, % of group or report total, rank, or the
difference from the previous row.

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

### Images in the web Report Designer

An image is either **embedded** (a PNG, JPEG or GIF of up to 5 MB and 40 megapixels, saved inside the report) or
**linked** to a web address that the server fetches each time the report runs. Linked images must be on the public
internet. Addresses on the server itself or on a private network (localhost, 10.x, 192.168.x, cloud metadata
addresses and the like) are refused, as are addresses with a user name or password. To use images from an internal
server, embed them. Alternatively, an administrator can list the hosts images may be linked from with the system
property `studio.reporting.designer.imageHosts`, for example `-Dstudio.reporting.designer.imageHosts=*.corp.example,cdn.example.com`.
Only the listed hosts are then accepted, and they're trusted even on a private network.

## What to expect

- You only see models, and rows within them, that your permissions and the model's row-level security allow.
- Reports open in Studio Dashboards as table widgets, and dashboard filters apply to them there.
- Screenshots were taken on a Pentaho Server 11.1 test server with the SteelWheels sample data.
