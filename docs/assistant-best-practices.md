<!-- SPDX-FileCopyrightText: 2026 CrossWalk Data
     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->
# Getting the most from the Report assistant

This guide is about using the Report assistant **well**: when to reach for it, how to ask, how to check what it gives
you, and when to do the job yourself. It doesn't repeat how each assistant works or how an administrator turns it on.
For that, see [The AI assistant](report-designer-guide.md#the-ai-assistant) in the Report Designer guide.

The examples use the sample data that comes with the server:

- **Meridian Health:** encounters, facilities, departments, providers and lab results.
- **Flowboard SaaS:** monthly recurring revenue by plan.
- **Retail:** sales by region, channel and department.

Every prompt below was typed as shown, and every answer is what came back. Your answers will differ in the details:
the assistant is a language model, and the same sentence can give a slightly different formula or layout each time.

## Three habits that matter more than anything else

1. **Name what you mean.** Use the field names you see in the field list (*Lab Category*, *net_sales*), not words
   the data doesn't have (*department of the lab*, *revenue*). The assistant only knows the names and descriptions of
   your fields, never their values.
2. **Say the shape you want.** Grouping, sorting, totals, format and page in one sentence beat three rounds of
   changes: *encounters per facility, grouped by region, largest first, with a total per region, landscape*.
3. **Check it before you use it.** The assistant only proposes, and every proposal passes the same checks as your own
   work. But a formula can be valid and wrong, and a query can run and count the wrong rows. See
   [Check every answer](#check-every-answer).

> **What is sent to the AI provider**
>
> Only what the assistant needs to understand your request:
> - names and descriptions of fields, tables and parameters;
> - the values in your filters, when you change a Quick report;
> - the formula or query in the editor;
> - error text;
> - for scheduled summaries, the report's totals.
>
> **Your report's rows are never sent.** A value you type yourself, in a filter, a formula or a query, is sent with it.
> Details per assistant: [What is sent to the AI provider](report-designer-guide.md#what-is-sent-to-the-ai-provider).

## The limits to know

| Limit | What it means for you |
|---|---|
| **20 requests an hour** per user, all assistants together | Draft, Write, Explain, Fix it and Propose each count as one. Make each request count: one clear sentence beats five small changes. When you're over, the assistant says so; everything else in the designer keeps working |
| **Layouts edited by hand** | Once a Quick report's layout was changed in Designer mode, Quick's **Assistant** is no longer offered. The formula and parameter assistants still work in Designer |
| **Approved connections only** | The SQL assistant works on a saved SQL data source whose connection an administrator approved for reports, and you need **Write Report Queries**. It never proposes anything but a read-only `SELECT` |
| **Fields of your data only** | The assistant can't invent a field. A draft or formula naming a field your data doesn't have is refused; add a calculated column or change the data first |
| **Request length** | 1,000 characters for a description. Long requests rarely help: split the job instead |
| **Language** | It answers in the language of the designer's screen |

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
- Say the order: *largest first*, *by month*.
- Choose the data yourself when you know it. Leaving it to the assistant works, but it picks from all the data you may
  use, so a vague sentence can land on the wrong dataset.
- Read the draft's summary before **Create report**: it lists the data, columns, groups, filters and totals. If one is
  wrong, say what to change with **Change the draft**: *group by department instead of facility*.

**Worked examples**

<!-- EXAMPLES: Describe it (to be run on the private server; answers and screenshots from real runs only) -->
1. Meridian Health, data chosen: *Lab results by lab category with the number of abnormal results per category and a
   grand total*.
2. Retail, data left to the assistant: *net sales by region and channel this year, largest region first, landscape*.
3. Change the draft: after example 2, *add returned as a second column and a subtotal per region*.

**Common mistakes**

- **Asking for a field the data doesn't have:** *profit margin by region* on data with no cost field. The draft is
  refused. Add a calculated column in Quick afterwards, or choose data that has the field.
- **Packing several reports into one sentence:** *sales by region and also a chart of returns by month and a list of
  top customers*. Draft one report, then add to it.
- **Accepting a count when you wanted a sum:** *encounters per facility* may count rows. If you meant total charges,
  say *total charges per facility*.

## Quick's Assistant: change a report

**Where:** in a Quick report, **Assistant** in the toolbar.

**Use it when** the change is about the layout: add or remove columns, group or regroup, add totals, filter, sort,
change the page or add a chart. One sentence can do what would take several clicks.

**Don't use it when** the change is a single click away (remove one column, rename a heading): clicking is faster and
doesn't use your quota. It isn't offered once the layout was edited by hand in Designer mode.

**Tips**

- Describe the result, not the clicks: *show only the Northeast and West regions* rather than *add a filter*.
- Changes stack: each **Apply** is one step that **Undo** takes back, so try a bold change and undo it if you don't
  like it.
- Filter values you type are sent to the provider (see the box above). Avoid naming a patient or customer in a
  filter request; choose the value in the filter yourself.

**Worked examples**

<!-- EXAMPLES: Quick Assistant -->
1. Meridian Health encounters report: *group by facility within region and add the average length of stay per
   facility*.
2. Flowboard SaaS MRR report: *only the Pro and Enterprise plans, by month, with a line chart of mrr*.
3. Retail report: *move net_sales before units and sort by net_sales, largest first*.

**Common mistakes**

- **Expecting it to change the data:** it changes the report, not the dataset. A field the data doesn't have needs a
  calculated column.
- **Losing hand edits:** if you plan to fine-tune in Designer, finish the Quick changes first.

## The formula assistant: write, explain and fix

**Where:** the formula editor in Designer (the **f** beside any property, a function's formula, a condition).

**Use it when** you know what a value should be but not the formula language's spelling: *IF*, *DATEDIF*, text
functions, conditions for colors and visibility. **Explain** is the quickest way to understand a formula someone else
wrote. **Fix it** reads the engine's error and proposes a correction.

**Don't use it when** you're doing a sum, count or average per group: add a function (Report › Functions) instead: it is
built for that and needs no request.

**Tips**

- Name the fields as they appear in the editor's field list: *[CHARGES]*, *[FACILITY_NAME]*.
- Say the output's type and format: *as a percentage with one decimal*, *"Yes" or "No"*, *a color: red when …,
  otherwise black*.
- For a condition, say both branches: *red when the result is above the reference high, otherwise the normal text
  color*.
- Always run **Evaluate against the report's first row** before **Save formula**.

**Worked examples**

<!-- EXAMPLES: formula assistant (Write, Explain, Fix it) -->
1. Write, Meridian Health encounters report: *the facility name in upper case*.
2. Write, a color for a value: *red when charges are above 10000, otherwise black*.
3. Fix it: a formula with a misspelled field or a missing bracket, and the proposed fix.

**Common mistakes**

- **Trusting "valid":** the check says the formula can run, not that it's right. A percentage multiplied by 100 twice
  is valid.
- **Dividing without a guard:** ask for *… and 0 when the total is 0* when a value can be zero.

## The parameter assistant

**Where:** **Edit** beside Parameters (the parameter editor). It works on the saved report, so save first if you changed
its query.

**Use it when** a report needs the usual prompts: a date range, a list of regions or facilities, a yes/no switch.
It proposes each parameter's type, where its choices come from and its default. When the query is SQL the designer can
change, it also adds the filter to the query.

**Don't use it when** the parameter needs unusual wiring (cascading lists that depend on each other, a value computed
from another parameter): propose a simple version, then finish it by hand.

**Tips**

- Say what the viewer chooses and the default: *a region filter, several values, all regions by default*.
- Name the column: *on the admission date*, *on PROVIDER_NAME*.
- Read the proposal's **filter** line (*keeps rows where …*) before **Add to the list**: that's the change to your
  query.

**Worked examples**

<!-- EXAMPLES: parameter assistant -->
1. Meridian Health encounters report: *add a filter on the provider name that defaults to all providers*.
2. Same report: *a date range on the admission date, the current year by default*.

**Common mistakes**

- **Proposing before saving:** the assistant reads the saved report's query. Save first.
- **Too many at once:** at most 8 parameters per proposal, and a long list is hard to review. Ask for two or three.

## The SQL assistant: write and fix

**Where:** a saved SQL data source's editor (**Data** tab, the source's pencil). The connection must be approved for
reports, and you need **Write Report Queries**.

**Use it when** you know the question but not the joins: *number of encounters per facility*, *average length of stay
per department this year*. **Explain** describes a query you inherited. **Fix it** reads the error that **Run query**
got.

**Don't use it when** the report can use a dataset instead: datasets are prepared and certified for reporting, and
Quick works on them directly.

**Tips**

- Name the tables when you know them: *from ENCOUNTER and FACILITY*.
- Say the grouping and the order: *per facility, largest first*.
- Use the report's parameters by name: *for the facility chosen in the Facility parameter*. The assistant writes them
  as `${Facility}`.
- **Run query** and look at the first rows before **Apply**.

**Worked examples**

<!-- EXAMPLES: SQL assistant -->
1. Write: *number of encounters per facility, largest first*.
2. Write with a parameter: *total charges per department for the year chosen in the Year parameter*.
3. A request to change data: *delete all encounters*. You get a question or a refusal, never a query.

**Common mistakes**

- **Counting joined rows:** a join to lab results multiplies encounters. If a count looks too big, ask
  *count each encounter once*.
- **Leaving a value in the query:** `WHERE region = 'West'` is sent with every later request and fixes the report to
  one region. Use a parameter.

## Calculated columns in Quick

**Where:** in a Quick report, **Add calculated column** with **Calculation: Formula**. The assistant is above the formula
box.

**Use it when** the value is per row: a ratio, a difference, a flag, a label built from two fields.

**Don't use it when** you need a total per group: that's a summary, set on the column itself.

**Tips**

- Say the column's purpose as its heading would: *how far the result value is above the reference high*.
- Give the format: *as a percentage*, *rounded to whole numbers*.

**Worked examples**

<!-- EXAMPLES: Quick calculated columns -->
1. Meridian Health lab results: *how far the result value is above the reference high*.
2. Retail: *net sales per unit*.

**Common mistakes**

- **Not checking empty values:** a field that's empty on some rows makes the column empty there. Ask *… and 0 when
  units is empty*.

## Scheduled summaries

**Where:** an administrator ticks the schedule under **Scheduled summaries** in **More › Report assistant settings**. You
don't type anything: each run adds a short paragraph, marked as written by the assistant.

**Use it when** the people who get a scheduled report want the headline: the total, and what changed since last time.

**Don't use it when** the report shows no totals (there's nothing to summarise), or when its group names shouldn't leave
the server: leave **Group names** off.

**Tips**

- Give the report a grand total in its footer: that's what the summary is built from.
- Keep **Group names** off unless the group names (regions, plans) may go to the provider.

**Worked examples**

<!-- EXAMPLES: scheduled summaries -->
1. A scheduled Retail sales report with a grand total: the summary paragraph in the email.
2. A report with no totals: the "Summary skipped" line.

**Common mistakes**

- **Reading the summary instead of the report:** every number in it is checked against the report, but a total can
  still be described wrongly. Read it next to the report.

## The summary note on the Schedules page

**Where:** the console's **Schedules** page, under the schedule's name, for the schedule's owner.

**Use it** to see at a glance what the last run said, or why it skipped the summary, without opening the email or
the file.

**Limits:** only the last run's note. It goes away when the schedule is no longer ticked or a run fails.

<!-- EXAMPLE: the Schedules page with a summary note -->

## Check every answer

The assistant is a language model. It can be wrong in ways that every check passes:

- **Formulas:** run **Evaluate against the report's first row** and compare the result with a value you work out by
  hand.
- **Queries:** **Run query** and check a count you know, for example the number of facilities.
- **Drafts and Quick changes:** preview, and compare one total with a figure you trust.
- **Parameters:** run the report with a non-default choice and check the rows match it.
- **Summaries:** read the summary next to the report's totals.

When an answer is wrong, say what's wrong rather than starting over, for example *that counts lab results, I want
encounters*: the next proposal starts from the previous one.
