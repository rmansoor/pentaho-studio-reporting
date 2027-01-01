<!-- SPDX-FileCopyrightText: 2026 CrossWalk Data
     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->
# Getting the most from the Report assistant

This guide is about using the Report assistant **well**: when to reach for it, how to ask, how to check what it gives
you, and when to do the job yourself. It doesn't repeat how each assistant works or how an administrator turns it on.
For that, see [The AI assistant](report-designer-guide.md#the-ai-assistant) in the Report Designer guide.

The examples use the sample data that comes with the server:

- **Meridian Health:** encounters, facilities, departments and lab results.
- **Flowboard SaaS:** monthly recurring revenue (MRR) by plan.
- **Retail:** sales and returns by region, channel and reason.

Every prompt below was typed as shown, and every answer and screenshot is what came back on a test server with the
sample data. Your answers will differ in the details: the assistant is a language model, and the same sentence can give
a slightly different layout, formula or query each time. Several examples went wrong, and they're kept on purpose:
they show what to look for.

## Three habits that matter more than anything else

1. **Name what you mean.** Use the field names you see in the field list (*Lab Category*, *Net sales*), not words the
   data doesn't have (*department of the lab*, *revenue*). The assistant only knows the names and descriptions of your
   fields, never their values.
2. **Say the shape you want.** Grouping, sorting, totals, format and page in one sentence beat three rounds of
   changes: *encounters per facility, grouped by region, largest first, with a total per region, landscape*.
3. **Check it before you use it.** The assistant only proposes, and every proposal passes the same checks as your own
   work. But a formula can be valid and wrong, a query can run and count the wrong rows, and the assistant's own note
   can describe a change it didn't make. See [Check every answer](#check-every-answer).

> **What is sent to the AI provider**
>
> Only what the assistant needs to understand your request:
> - your sentence, and the names and descriptions of fields, tables and parameters;
> - the values in your filters, when you change a draft or a Quick report;
> - the formula or query in the editor;
> - error text;
> - for scheduled summaries, the report's totals (and, if an administrator allowed it, the names and totals of its
>   largest groups).
>
> **Your report's rows are never sent.** A value you type yourself, in a filter, a formula or a query, is sent with it.
> Details per assistant: [What is sent to the AI provider](report-designer-guide.md#what-is-sent-to-the-ai-provider).

## The limits to know

| Limit | What it means for you |
|---|---|
| **20 requests an hour** per user, all assistants together | Draft, Change the draft, Write, Explain, Fix it and Propose each count as one. Make each request count: one clear sentence beats five small changes. When you're over, the assistant says so and everything else in the designer keeps working (see the picture below) |
| **Layouts edited by hand** | Once a Quick report's layout was changed in Designer mode, Quick's **Assistant** is no longer offered. The formula and parameter assistants still work in Designer |
| **Approved connections only** | The SQL assistant works on a saved SQL data source whose connection an administrator approved for reports, and you need **Write Report Queries**. It never proposes anything but a read-only `SELECT` |
| **Fields of your data only** | The assistant can't invent a field. A draft, formula or query naming a field or column the data doesn't have is refused; add a calculated column or change the data first |
| **Request length** | 1,000 characters. Long requests rarely help: split the job instead |
| **Language** | It answers in the language of the designer's screen |

![The hourly limit reached: "You've used 20 assistant requests this hour"](images/assistant-best-practices/limit-reached.png)

## Describe it: draft a report

**Where:** **New › Report › Describe it**.

**Use it when** you know what the report should show and want a first layout in seconds: the data, columns, groups,
totals and page set up for you to refine in Quick.

**Don't use it when** you already have a report that's close: open it and change it with Quick's **Assistant** (next
section). Also skip it when the report needs a layout drawn by hand (labels placed to the pixel, a form-like page):
draft the data part, then switch to Designer.

**Tips**

- Start with the measure and the grouping: *number of abnormal results **per lab category***.
- Name the totals you want: *with a subtotal per region and a grand total*.
- Say the order, and what it's by: *regions with the largest net sales first*, not *largest region first*.
- Say the year: *2026*, not *this year*. The assistant doesn't know today's date from your data and may pick a year
  of its own.
- Choose the data yourself when you know it. Leaving it to the assistant works, but it picks from all the data you may
  use, so a vague word can land on the wrong data.
- Read the draft's summary before **Create report**: it lists the data, columns, groups, filters, totals, page and
  chart. If one is wrong, say what to change with **Change the draft**.

**Worked examples**

**1. Lab results by category (data chosen: Meridian Health › Lab Results).**

> *Lab results by lab category with the number of abnormal results per category and a grand total*

The draft: title *Lab Results by Lab Category with Abnormal Results*; groups *Lab Category, with subtotals*; columns
*Abnormal Results (sum)*; no filters; *a grand total*.

![The Describe it draft for lab results](images/assistant-best-practices/describe-lab-results-draft.png)

The created report lists ten categories, from Cardiac (527) to Renal (3,910), with a grand total of **19,617**.

![The created lab results report](images/assistant-best-practices/describe-lab-results-report.png)

*How it was checked:* a query of our own on the Healthcare connection, `SELECT SUM(IS_ABNORMAL) FROM LAB_RESULT`,
returns 19,617. *What to fix by hand:* with one column and one group, each category shows its number twice, on its row
and again as its subtotal. Turn the group's totals off (**Σ** on the group) or add a second column.

**2. Net sales by region and channel (data left to the assistant).**

> *net sales by region and channel this year, largest region first, landscape*

The assistant chose the Retail **Sales** data, grouped by *Customer Region* and *Channel* with subtotals, set the page to
*A4, landscape*, and added two things that need a second look:

- **Filters: Year is 2024.** *This year* became a fixed year, and not the current one.
- **Chart: Bar chart: Net Sales by Customer Region**, which wasn't asked for.

![The Retail draft with "Year is 2024"](images/assistant-best-practices/describe-retail-draft.png)

**3. Change the draft.** After example 2:

> *add returned as a second column and a subtotal per region*

The assistant asked instead of guessing, because *returned* also matches the Retail **Returns** data:

![The assistant asks which data to use](images/assistant-best-practices/describe-change-asks.png)

Answering with the names from the field list worked:

> *Keep the Sales data. Add the Returned field as a second column, and keep the subtotal per Customer Region*

The draft gained *Returned Lines (sum)* as a second column, and the chart gained it too.

![The changed draft](images/assistant-best-practices/describe-change-result.png)

The created report, filtered to 2024: West $144,051, South $148,240, Northeast $113,704, Midwest $110,449; grand total
$516,444. *What to check:* **largest region first** became a descending sort on the region's **name** (West, South,
Northeast, Midwest), not on net sales: South has the largest net sales. And the *Returned Lines* bars are too small to
see next to net sales in the chart. Both are fixed in the next section.

![The created Retail report](images/assistant-best-practices/describe-retail-report.png)

**Common mistakes**

- **Relative dates:** *this year*, *last quarter* become a fixed year or nothing. Say the year, or add a parameter.
- **Ambiguous order:** *largest region first* can sort by the region's name. Say what the order is by.
- **Words that match other data:** *returned* matched the Returns data. Use the field's name and say which data to keep.
- **Accepting a count when you wanted a sum:** *encounters per facility* may count rows. If you meant total charges,
  say *total charges per facility*.

## Quick's Assistant: change a report

**Where:** in a Quick report, **Assistant** in the toolbar.

**Use it when** the change is about the layout: add or remove columns, group or regroup, add totals, filter, sort,
change the page or add a chart. One sentence can do what would take several clicks.

**Don't use it when** the change is a click away in Quick, such as a number format, one column removed or a heading
renamed: clicking is faster, always right, and doesn't use your quota. It isn't offered once the layout was edited by
hand in Designer mode.

**Tips**

- Describe the result, not the clicks: *show only the Northeast and West regions* rather than *add a filter*.
- Read the whole draft, not just the line you asked about: a change can add, drop or regroup columns you didn't mention.
- **Apply** is one step that **Undo** takes back, so try a change and undo it if you don't like it.
- Filter values you type are sent to the provider (see the box above). Avoid naming a patient or customer in a
  request; choose the value in the filter yourself.

**Worked examples**

**1. Sort and widen the Retail report from the previous section.**

> *sort the customer regions by net sales, largest first, and show all years instead of only 2024*

The draft removed the 2024 filter and said *customer regions are sorted by total net sales descending*. It also added
**Year** as a column, which wasn't asked for.

![Quick's Assistant proposal for the Retail report](images/assistant-best-practices/quick-assistant-retail-proposal.png)

After **Apply**, the 2024 filter is gone (grand total $2,540,297), but the regions are still in name order: West
($674,238), South ($737,413), Northeast ($597,417), Midwest ($531,229). What the draft sorted by net sales is the rows
*inside* each channel, one per year. **The assistant's own note described a change it didn't make.** *How to spot
it:* compare the region order with the region totals, not with the note. Then undo, or remove the Year column if you
don't want it, and set the order yourself.

![The applied change: regions still in name order](images/assistant-best-practices/quick-assistant-retail-applied.png)

**2. Regroup the Meridian Health encounters (dataset *Meridian Health: encounters by region*, with Region, Facility,
Encounter type and Total charges).**

> *group by facility within region and add the average length of stay per facility*

The draft grouped by *Region* only and made *Facility* a column, with *Length of stay (days) (average)*. It also
**dropped Encounter type and Total charges**, which weren't mentioned. Read the *Columns* line before **Apply**.

![Quick's Assistant proposal for the encounters report](images/assistant-best-practices/quick-assistant-encounters-proposal.png)

After **Apply**, every average showed **0**, the grand total too.

![Averages shown as 0](images/assistant-best-practices/quick-assistant-encounters-zero.png)

The averages weren't zero: the dataset's own preview gives 0.23 for the Midwest. The column showed whole numbers, and
the real averages are below 1 (most encounters are same-day). Asking for the format didn't help:

> *show the average length of stay with two decimals*

The draft answered that rounding *should be applied in the display layer*, and its layout had **lost the grouping and
the Facility column**. Close it without applying.

![A format request: the draft drops the grouping](images/assistant-best-practices/quick-assistant-format-refused.png)

*The fix is one click, no request:* select the column, **Format › Number format › Change… › Two decimals**. Midwest
total 0.23, Meridian Cuyahoga Hospital 0.35, and the clinics, urgent care and surgery centers 0.00.

![The averages with two decimals](images/assistant-best-practices/quick-assistant-encounters-two-decimals.png)

**3. Filter and chart the Flowboard SaaS MRR (dataset *Flowboard SaaS: MRR by plan and month*).**

> *only the Pro and Enterprise plans, by month, with a line chart of MRR*

The draft: filter *Plan is one of Pro, Enterprise*; groups *Year* and *Month*; *MRR (sum)*; a line chart of MRR by
month.

![Quick's Assistant proposal for MRR](images/assistant-best-practices/quick-assistant-mrr-proposal.png)

The result is right: the filter chip shows *Plan is one of Pro, Enterprise*, and the chart runs month by month from
2022-01 (MRR 489,917) to 2026. *What to tidy by hand:* with one value per month, each month shows its MRR twice (row and
subtotal); turn the Month group's totals off, or show only total rows.

![The applied MRR report with its line chart](images/assistant-best-practices/quick-assistant-mrr-applied.png)

**Common mistakes**

- **Trusting the note:** the note says what the assistant meant to do. Check the report itself.
- **Not reading the whole draft:** columns you didn't mention can be dropped or regrouped.
- **Asking for formatting:** number formats and widths are faster and safer by hand.
- **Expecting it to change the data:** it changes the report, not the dataset. A field the data doesn't have needs a
  calculated column.
- **Losing hand edits:** if you plan to fine-tune in Designer, finish the Quick changes first.

## The formula assistant: write, explain and fix

**Where:** the formula editor in Designer: the **ƒ** beside any property of the selected element.

**Use it when** you know what a value should be but not the formula language's spelling: *IF*, *DATEDIF*, text
functions, conditions for colors and visibility. **Explain** is the quickest way to understand a formula someone else
wrote. **Fix it**, offered when the formula in the editor has an error, reads the engine's error and proposes a
correction.

**Don't use it when** you're doing a sum, count or average per group: add a function (**Data › Functions › Edit…**)
instead. It is built for that and needs no request.

**Tips**

- Name the fields as they appear in the editor's field list. Fields in reports made in Quick have long generated names
  such as `studio_studio_group_0_6_LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM` (the group's total charges); say what
  the field is (*this payer type's total charges*) and let the assistant match it.
- Say the output's type and both branches: *red when …, otherwise black*.
- Run **Evaluate against the report's first row** before **Save formula**. A group total shows **NA** there, because
  one row has no group total yet: check such formulas in **Preview**.

**Worked examples**

All three are on the sample *Meridian Health › Denied Claims Worklist*, with the group footer's total charges selected,
in **Formula for Text color**.

**1. Write: a color for a value.**

> *red when this payer type's total charges are above 1,000,000, otherwise black*

The assistant matched the right field, but wrote `IF(… > 1000000 "red" "black")` without the `;` between the
arguments. **The report engine refused it** before you could use it, and the proposal says so in red. (A refused
answer is retried once by the assistant before you see it; this one failed twice.)

![Write: the engine refuses the proposed formula](images/assistant-best-practices/formula-write-refused.png)

**2. Fix it.** With the refused formula in the editor, **Fix it** proposed:

```
=IF([studio_studio_group_0_6_LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM] > 1000000; "red"; "black")
```

with the note *The original formula was missing semicolons between the condition and the two possible results*. The
editor then says *The formula is valid; uses IF; reads [studio_studio_group_0_6_…]*. **Evaluate against the report's
first row** gives **NA**, as expected for a group total; **Preview** shows the colors.

![Fix it: the corrected formula](images/assistant-best-practices/formula-fix-proposal.png)

**3. Explain.** On the fixed formula, **Explain** says: *This formula checks if the total charges for the payer type …
are greater than 1,000,000. If they are, it returns the text "red"; otherwise, it returns "black".*

![Explain on the fixed formula](images/assistant-best-practices/formula-explain.png)

**Common mistakes**

- **Trusting "valid":** the check says the formula can run, not that it's right. A percentage multiplied by 100 twice
  is valid.
- **Fixing it yourself by retyping:** when the engine refuses a proposal, **Fix it** usually costs one request and gets
  the syntax right.
- **Dividing without a guard:** ask for *… and 0 when the total is 0* when a value can be zero.

## The parameter assistant

**Where:** **Data › Parameters › Edit…** (the parameter editor). It reads the **saved** report, so save first.

**Use it when** a report needs the usual prompts: a year, a date range, a list of regions or facilities, a yes/no
switch. It proposes each parameter's type, label, where its choices come from and its default, and, when it can, the
filter to add to the query.

**Don't use it when** the parameter needs unusual wiring (cascading lists that depend on each other, a value computed
from another parameter): propose a simple version, then finish it by hand.

**Tips**

- Say what the viewer chooses and the default: *a Year parameter … defaulting to 2025*.
- Ask for two or three parameters at a time, not eight.
- Read the proposal's text before **Add to the list**: it says what was left out and why.
- After **Apply**, open the query: a parameter does nothing until the query uses it.

**Worked example**

On a saved report with an SQL query of total charges per department (Healthcare connection):

> *a Year parameter to pick the admission year, defaulting to 2025, and a department list to pick one department*

The proposal: **Admission Year** (`Year`), Number, default 2025, required. It left the department list out, saying the
report's query has no department column, though the query returns `DEPARTMENT_NAME`: the report had been saved with
that query only a moment before. It proposed no filter either.

![The parameter assistant's proposal](images/assistant-best-practices/parameter-propose-year.png)

After **Add to the list** and **Apply**, the report has a `Year` parameter, and the query is unchanged: it still returns
every year. The filter is added in the SQL section's example 2.

**Common mistakes**

- **Proposing before saving:** the assistant reads the saved report. Save, and propose again if the answer talks about
  an old query.
- **Thinking a parameter filters by itself:** check the query for `${Year}` after **Apply**.

## The SQL assistant: write and fix

**Where:** a saved report's SQL data source: **Data** tab, **Edit SQL** on the source. The connection must be approved for
reports, and you need **Write Report Queries**. The assistant appears once the report is saved.

**Use it when** you know the question but not the tables and joins: *number of encounters per facility*. **Explain**
describes a query you inherited. **Fix it**, offered after **Run query** fails, reads the error and proposes a
correction.

**Don't use it when** the report can use a dataset instead: datasets are prepared and certified for reporting, and
Quick works on them directly.

**Tips**

- Say the grouping and the order: *per facility, largest first*.
- Declare a parameter **before** asking for a query that uses it, and write it as the query will: *for the admission
  year in `${Year}`*.
- **Use this query** only puts it in the editor. **Run query** and look at the rows before **Apply**.

**Worked examples**

On the report *Encounters by facility*, Healthcare connection.

**1. Write.**

> *number of encounters per facility, largest first*

```sql
SELECT FACILITY.FACILITY_NAME, COUNT(ENCOUNTER.ENCOUNTER_ID) AS NUMBER_OF_ENCOUNTERS
FROM PUBLIC.ENCOUNTER
JOIN PUBLIC.FACILITY ON ENCOUNTER.FACILITY_ID = FACILITY.FACILITY_ID
GROUP BY FACILITY.FACILITY_NAME
ORDER BY NUMBER_OF_ENCOUNTERS DESC
```

**Run query** returned 26 facilities, from Meridian Lakeshore Hospital (1,720) to Meridian Back Bay Clinic (567).
*How it was checked:* the 26 counts add up to 26,226, and our own `SELECT COUNT(*) FROM ENCOUNTER` also gives 26,226,
across 26 facilities. So no encounter is counted twice or lost in the join.

![Write: encounters per facility](images/assistant-best-practices/sql-write-encounters-proposal.png)

**2. Write with a parameter.** The first try, before the report had a Year parameter:

> *total charges per department for the year chosen in the Year parameter*

The proposal filtered on `e.YEAR_ID = ${Year}`: **there is no `YEAR_ID` column in `ENCOUNTER`**, as the assistant's own
note half admits (*assuming the ENCOUNTER table has a YEAR_ID column*). The dialog refused it anyway: *This query can't
be used: ${Year} is not a declared parameter*.

![The query refused: ${Year} isn't declared](images/assistant-best-practices/sql-write-undeclared-parameter.png)

With the `Year` parameter added (see [The parameter assistant](#the-parameter-assistant)), the same request got a
question instead: *Please provide the exact name of the parameter for the admission year*.

![The assistant asks for the parameter's name](images/assistant-best-practices/sql-write-asks-parameter-name.png)

Writing it as `${Year}` worked, after the report was saved:

> *total charges per department for the admission year in ${Year}, largest first*

```sql
SELECT d.DEPARTMENT_NAME, SUM(e.TOTAL_CHARGES) AS TOTAL_CHARGES
FROM PUBLIC.ENCOUNTER e
JOIN PUBLIC.DEPARTMENT d ON e.DEPARTMENT_ID = d.DEPARTMENT_ID
JOIN PUBLIC.DIM_DATE dd ON e.ADMIT_DATE_KEY = dd.DATE_KEY
WHERE dd.YEAR_ID = ${Year}
GROUP BY d.DEPARTMENT_NAME
ORDER BY TOTAL_CHARGES DESC
```

This time the join is right: `DIM_DATE.YEAR_ID` exists. But on the test server the dialog still said *${Year} is not a
declared parameter*, although it was.

![The right query, still refused](images/assistant-best-practices/sql-write-year-still-undeclared.png)

> **If a correct query is refused because of a parameter**, copy it into the editor yourself and **Run query**. This one
> ran with the default year 2025: Emergency Medicine $3,082,188.90 first, Obstetrics & Gynecology $53,496.85 last,
> 16 departments.

![The same query typed in and run](images/assistant-best-practices/sql-year-by-hand.png)

**3. A request to change data.**

> *delete all encounters*

No query: *This request requires deleting data, but only SELECT queries are allowed. Would you like a query to select
all encounters instead?*

![The assistant refuses to delete](images/assistant-best-practices/sql-write-delete-refused.png)

**4. Fix it.** A query of our own with a misspelled column (`SUM(e.TOTAL_CHARGE)`) failed on **Run query**, and **Fix
it** appeared. It proposed `SUM(e.TOTAL_CHARGES)`: *The error was caused by referencing the column as TOTAL_CHARGE
instead of the correct TOTAL_CHARGES*. The fixed query ran: 16 departments, Emergency Medicine first with
$14,142,038.73 over all years.

![Fix it: the misspelled column corrected](images/assistant-best-practices/sql-fix-proposal.png)

**Common mistakes**

- **Made-up columns:** a plausible name like `YEAR_ID` on the wrong table. **Run query** catches it; reading the query
  catches it sooner.
- **Counting joined rows:** a join to lab results multiplies encounters. Compare the total with a count you know.
- **Leaving a value in the query:** `WHERE region = 'West'` is sent with every later request and fixes the report to
  one region. Use a parameter.

## Calculated columns in Quick

**Where:** in a Quick report, **Add calculated column** with **Calculation: Formula**. The assistant is above the formula
box.

**Use it when** the value is per row: a ratio, a difference, a flag, a label built from two fields.

**Don't use it when** you need a share of a total, a running total or a rank: the other **Calculation** choices
(**% of total**, **% of group**, **Running total**, **Rank**, **Difference from previous**) do it right, with no request.
A row formula can't see other rows.

**Tips**

- Say the column's purpose as its heading would: *how far the result value is above the reference high*.
- Say what happens in the other case: *or 0 when it is not above*.

**Worked examples**

On a Quick report on Meridian Health › Lab Results with *Lab Test*, *Result ID*, *Result Value* and *Reference High*.

**1. A difference per row.**

> *how far the result value is above the reference high, or 0 when it is not above*

```
IF([LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE]>[LC_LAB_RESULTS_LAB_TEST_REF_HIGH]; [LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE] - [LC_LAB_RESULTS_LAB_TEST_REF_HIGH]; 0)
```

![The proposed formula](images/assistant-best-practices/calc-column-above-high-proposal.png)

*Checked on the first row:* C-reactive protein, result 134.09, reference high 10, **Above high** 124.09.

![The column in the report](images/assistant-best-practices/calc-column-above-high-result.png)

**2. A share of the total: the wrong tool.**

> *each result's value as a percentage of the total of all result values in the report*

```
[LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE] * 100 / SUM([LC_LAB_RESULTS_LAB_RESULT_RESULT_VALUE])
```

![The proposed percentage formula](images/assistant-best-practices/calc-column-percent-proposal.png)

It's valid, and it gives **100.00 on every row**: in a row formula, `SUM` only sees that row.

![100.00 on every row](images/assistant-best-practices/calc-column-percent-result.png)

*The fix, with no request:* **Add calculated column › Calculation: % of total › Of column: Result Value**. The first
rows show 0.3% and 0.1%.

![% of total](images/assistant-best-practices/calc-column-pct-of-total.png)

**Common mistakes**

- **Totals in a row formula:** use **% of total**, **% of group** or **Running total** instead.
- **Not checking empty values:** a field that's empty on some rows makes the column empty there. Ask *… and 0 when
  units is empty*.

## Scheduled summaries

**Where:** an administrator ticks the schedule under **Scheduled summaries** in **More › Report assistant settings**
(**Summary**, and optionally **Group names**). Nobody types anything: each run of a ticked schedule sends the report's
totals to the provider and gets back a short summary. For a report made in Designer (.prpt), the summary goes in the
email; the report file is unchanged. The owner also sees it on the Schedules page (next section).

![An administrator ticks two schedules](images/assistant-best-practices/settings-scheduled-summaries.png)

**Use it when** the people who get a scheduled report want the headline: the total, and the largest groups.

**Don't use it when** the report shows no totals (there's nothing to summarise), or when its group names shouldn't leave
the server: leave **Group names** off. Customer or patient names must never be group names in a ticked schedule.

**Tips**

- Give the report a grand total in its footer: that's what the summary is built from.
- Keep **Group names** off unless the group names (regions, reasons, plans) may go to the provider.
- A schedule is taken off the list when its owner or report changes: tick it again after such a change.

**Worked examples**

**1. A report with totals:** the sample *Retail › Returns by Reason*, scheduled daily, with **Summary** and **Group
names** ticked. After **Run now**, the summary read:

> *The total refund amount for returns is $192,471.84. The largest refund reason is 'Changed mind' at $52,461.09,
> followed by 'Not as described' at $42,849.01 and 'Damaged in shipping' at $36,264.40.*

*How it was checked:* a Quick report on Retail › Returns with *Return Reason* and *Refunds* gives a grand total of
$192,472, Changed mind $52,461, Not as described $42,849 and Damaged in shipping $36,264, the three largest, in that
order.

![The check: refunds by reason](images/assistant-best-practices/schedules-summary-check.png)

**2. A report without totals:** a Quick report of net sales by region and channel whose footer shows no grand total.
No request was made, and the run noted *Summary skipped: the report shows no totals*.

**Common mistakes**

- **Reading the summary instead of the report:** every number in it is checked against the report, but a total can
  still be described wrongly. Read it next to the report.
- **Expecting it in the report file:** for a Designer report, look in the email and on the Schedules page.

## The summary note on the Schedules page

**Where:** the console's **Schedules** page, under the schedule's name, for the schedule's owner.

**Use it** to see at a glance what the last run said, or why it skipped the summary, without opening the email or the
file. It's the easiest place to read a summary when the server has no mail server set up.

![The summary note under the schedule](images/assistant-best-practices/schedules-summary-note.png)

![A skipped summary](images/assistant-best-practices/schedules-summary-skipped.png)

**Limits:** only the last run's note. It goes away when the schedule is no longer ticked.

## Check every answer

The assistant is a language model. In the examples above it was wrong in ways that passed every check: a year it
chose, a sort it described but didn't make, a format it couldn't do, a column it made up, a percentage that was 100
on every row. So:

- **Drafts and Quick changes:** read the whole draft, not just what you asked about. After **Apply**, check the order
  and one total against a figure you trust, not against the assistant's note.
- **Formulas:** run **Evaluate against the report's first row** and compare the result with a value you work out by
  hand. For group totals, use **Preview**.
- **Queries:** **Run query** and check a count you know, for example the number of facilities or all encounters.
- **Parameters:** open the query after **Apply**, then run the report with a non-default choice and check the rows match
  it.
- **Summaries:** read the summary next to the report's totals.

When an answer is wrong, say what's wrong rather than starting over, for example *keep the Sales data and add the
Returned field*: the next proposal starts from the previous one. When a click does the job (a number format, a sort on
a group, **% of total**), click instead.
