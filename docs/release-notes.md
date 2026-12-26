# Studio Reporting release notes

## Helix 1.1

### Ids, codes and years show without thousands separators (CWBA-1051)

- A number field whose dataset format is a whole number **without a thousands separator** ("0", "#", "#0") now shows
  without one on screen too, as it already printed: 25722 and 2024 instead of 25,722 and 2,024. That covers Quick's
  canvas, dashboards, analyses' tables and Excel exports.
- Decimal formats without a separator (such as "0.00") keep their on-screen grouping. Formats with a separator are
  unchanged.
- New dataset models give key, id and year columns the format "0", so they show this way without extra work. Existing
  models are not changed: give such a field the format "0" in Datasets to get it.

### Numbers without a format follow the dataset's format (CWBA-1040)

- A number column with no format of its own shows as its dataset (model) field's format says, the same in Quick and on
  dashboards: a dataset field formatted "#,##0.00" shows 100.50 in both. A format with optional decimals ("#,###.##")
  now means up to two decimals, shown only when a value has them.
- In printed and scheduled output, **totals now use the column's format from the dataset**, as its cells already did
  (they used up to two decimals). Set a format on the column to keep the old look.
- A new Quick column no longer copies the field's format into the report, so a later change to the dataset's format
  reaches reports that didn't set their own. Columns saved with a format keep it.
- Fields without a format print as before.

### The SQL editor's assistant writes, explains and fixes queries (CWBA-1010)

- With the report assistant on, a saved SQL data source's editor has an **SQL assistant**: **Write** a query from a
  sentence, **Explain** the one in the editor, or **Fix it** after **Run query** failed. **Use this query** only puts the
  proposal in the editor; nothing runs until **Run query**.
- The server reads the saved connection's tables and columns (names and types, never rows) on a read-only connection,
  as the author: it needs Write Report Queries and an approved connection. A proposal must pass the shared read-only SQL
  rules and name only those tables before it is offered.
- Drafts, formulas, parameters and SQL share the hourly limit of 20 requests per user.

### The parameter editor's assistant proposes parameters (CWBA-1009)

- With the report assistant on, the parameter editor has a **Parameter assistant**: say which parameters the report
  should ask for and **Propose**. The server checks each proposed parameter against the saved report (its columns, names,
  types, defaults and default formulas) before it is shown; **Add to the list** puts them in the editor to review.
- **Apply** adds them as one undo step. On a report whose query is SQL the web designer can change, it also filters the
  query with them and adds a query for each list of choices; elsewhere the parameters are added and the filters left to
  the author.
- Field names and types are sent, never the query or data. Drafts, formulas and parameters share the hourly limit of 20
  requests per user.

### The formula editor's assistant writes, explains and fixes formulas (CWBA-1008)

- With the report assistant on, the formula editor has a **Formula assistant**: **Write** a formula from a sentence,
  **Explain** the one in the editor, or **Fix it** when it fails. Every proposal is checked by the reporting engine and
  may use only the report's fields before it is offered; **Use this formula** puts it in the editor, and **Save formula**
  saves it.
- Field names and types are sent, never values. Drafts and formulas share the hourly limit of 20 requests per user.

### The last summary on the Schedules page (CWBA-1028)

- The owner of a ticked schedule sees its last summary, or the "Summary skipped" line, as a note on the schedule's row
  on the Schedules page, also when the schedule sends no email.

### Scheduled summaries for Report Designer reports (CWBA-1017)

- Schedules of `.prpt` reports, including Quick reports saved as `.prpt`, can have the summary too, under the same
  settings, daily limit and checks. It goes in the email only; the report file is unchanged. Its figures are the
  numbers printed in the report footer (and, with the group names tick, the first grouping's footer).

### Scheduled reports can open with a short summary (CWBA-1011)

- An administrator can tick schedules of older Quick reports (`.xtable`) under **More › Report assistant settings ›
  Scheduled summaries**. Each run then opens with two or three sentences from the assistant on its totals and what
  changed since the last run, in the report and in the email, labelled as written by the AI assistant.
- This sends the report's totals to the AI provider (and, only with a second tick, the names of its largest groups).
  No rows are sent. A summary that names a figure the report doesn't show is replaced by a "Summary skipped" note.
- **For administrators:** off for every schedule; a server-wide limit of 50 summaries a day. See "For administrators"
  in the [user guide](user-guide.md).

### The report assistant drafts a Quick report from a description (CWBA-1007)

- New › Report › **Describe it**: say what the report should show and read the assistant's draft before **Create
  report** makes it. In Quick, **Assistant** changes the open report from a sentence, as one undo step.
- It uses the shared AI provider and is sent field names and descriptions, never data. Only fields of the data the user
  may read are accepted.
- **For administrators:** off by default. Turn it on in the web designer, **More › Report assistant settings**, which
  also lists recent requests. See "For administrators" in the [user guide](user-guide.md).

### One report editor: Quick settings in .prpt files are on by default (CWBA-707)

- New › Report offers **Quick report** on every server. A Quick report is saved as a Report Designer file (`.prpt`) that
  keeps its Quick settings, so the same file opens in Quick and in Designer. See "Quick settings kept in a Report
  Designer file" in the [user guide](user-guide.md).
- New reports are no longer `.xtable` files. Existing `.xtable` files still open, and can be converted to `.prpt`.
- **For administrators:** to keep the earlier behaviour for this release, start the server with
  `-Dstudio.reporting.quickInPrpt=false`, for example in `CATALINA_OPTS`. The switch will be removed in the next
  release, together with the old Quick editor's code for creating `.xtable` files.

## Helix 1.0

### A filter compares what its "Filter on" choice says (CWBA-529)

- A number filter used to compare the column's total when the column adds up by default (for example a sales amount
  whose aggregation is Sum), even where the report showed "Each row's value". It now compares what its "Filter on"
  choice says: each row's value, or the total, average, count, minimum or maximum chosen.
- **Check saved reports with a number filter.** A saved filter that has no choice stored now compares each row's value.
  If such a filter was meant for the total, open the report, edit the filter, choose the total under **Filter on**, and
  save. The report's figures can change after this update for that reason.
- The filter dialog now stores the choice for every new or edited filter, "Each row's value" too.
- A filter on each row's value and a filter on a total can't be joined with OR: the totals are compared after the row
  filters. Such a report says so and asks for AND.
- Dashboards apply these filters the same way.
