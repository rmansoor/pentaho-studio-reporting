# Build reports in the web Report Designer: illustrated guide

This guide builds seven reports in the browser with the web Report Designer, step by step, using two sample businesses:
**Meridian Health** (hospitals and clinics) and **Flowboard** (a software company). All data is made up. No report
needs SQL: they all read the business models (Metadata) that come with the sample data.

Each step says what to do and shows a screenshot. The red rings show where to click, in order. The screenshots were
taken on 2026-12-16; some screens have gained buttons since then, which the [user guide](user-guide.md) describes.

For every screen, option, setting and message, see the [Studio Report user guide](user-guide.md). This guide is the
hands-on companion to it.

**Where the reports are**

A new server gets all seven with its sample data. They are in the console under **Files, Public**:

- **Meridian Health, Reports**: Encounter Summary, Lab Results Review and Patient Sheet
- **Flowboard SaaS, Reports**: MRR Review, Support Tickets, Customer Health and Chart Gallery

Everyone who is signed in can open and run them. The sample data is imported some seconds after the first start, so
wait a moment if the folders are missing. The same files are in this repository under [samples/](../samples/); upload
them in the console, under **Files**, to a server that doesn't have them. The PDFs linked below are exports of each
report with its default parameter values.

**The reports**

| Report | Shows | Main features |
|---|---|---|
| [Encounter Summary](examples/designer-reports/Encounter%20Summary.pdf) | Visits, days of stay and charges by region, facility and department | Data source, parameter, groups, totals, page setup, all export formats |
| [Lab Results Review](examples/designer-reports/Lab%20Results%20Review.pdf) | Abnormal lab results by test | Cascading parameters, formulas, conditional formatting |
| [Patient Sheet](examples/designer-reports/Patient%20Sheet.pdf) | One page per patient, with a barcode | Image, barcode, shapes, bands, and all the canvas tools |
| [MRR Review](examples/designer-reports/MRR%20Review.pdf) | Monthly recurring revenue for a year | Charts, sparklines, summary figures |
| [Support Tickets](examples/designer-reports/Support%20Tickets.pdf) | One customer's tickets by priority | Survey scale, target of a link |
| Customer Health | Survey scores per customer | Filter on a total, arrows, links |
| [Chart Gallery](examples/designer-reports/Chart%20Gallery.pdf) | Product usage by region | All 17 chart types |

## Before you start

You need a Helix server with the Studio Reporting plugin and the healthcare and saas sample data, and an account
that may create content and has the **Write Report Queries** permission. An administrator has both. The
[user guide](user-guide.md#who-can-do-what) lists every permission.

### Open the designer

**Step 1.** The console. Click New, then Report (web designer). The same choice is a card under Create.

![00-01: The console](images/designer-guide/00-01-console-new-menu.jpg)

*Screenshot 00-01*

**Step 2.** The designer with nothing open. Start a new report, or open one.

![00-03: The designer with nothing open](images/designer-guide/00-03-designer-welcome.jpg)

*Screenshot 00-03*

## Report 1: Encounter Summary

A report grouped by region and facility, with a line for each department and correct totals. It goes through the whole job once: data, parameter, groups, layout, totals, preview and export.

### Create the report

**Step 1.** Choose the folder (Public, Meridian Health, Reports), type a file name ending in .prpt, and click Save. If the finished report is already there, use another name.

![01-01: Choose the folder (Public, Meridian Health, Reports), type a file name ending in .prpt, and click Save](images/designer-guide/01-01-new-report.jpg)

*Screenshot 01-01*

**Step 2.** The new report: 1 toolbar, 2 palette (Insert), 3 Report and Data tabs, 4 canvas with the report's bands, 5 properties of what is selected.

![01-02: The new report: 1 toolbar, 2 palette (Insert), 3 Report and Data tabs, 4 canvas with the report's bands, 5 properties of what is selected](images/designer-guide/01-02-blank-report.jpg)

*Screenshot 01-02*

### Get the data

**Step 1.** The Data tab. Click + Metadata to add a Metadata data source.

![01-03: The Data tab](images/designer-guide/01-03-data-tab.jpg)

*Screenshot 01-03*

**Step 2.** Choose the business model. "Encounters" is in the healthcare domain.

![01-04: Choose the business model](images/designer-guide/01-04-choose-model.jpg)

*Screenshot 01-04*

**Step 3.** Add columns with + next to a field. Measures come with a total (SUM, AVERAGE); change it in the list beside the column. The arrows reorder columns and the cross removes one.

![01-05: Add columns with + next to a field](images/designer-guide/01-05-query-columns.jpg)

*Screenshot 01-05*

**Step 4.** Click "filter" next to a field to limit the rows. Here: Year equals 2025.

![01-06: Click "filter" next to a field to limit the rows](images/designer-guide/01-06-query-filter.jpg)

*Screenshot 01-06*

**Step 5.** Type a parameter name beside the filter to let the reader choose the value (2025 becomes the default). Then sort by the fields you will group by.

![01-07: Type a parameter name beside the filter to let the reader choose the value (2025 becomes the default)](images/designer-guide/01-07-query-filter-param-sort.jpg)

*Screenshot 01-07*

**Step 6.** Back in the Data tab: give the query a clear name (pencil), and delete the empty "Table" data source the blank report came with.

![01-08: Back in the Data tab: give the query a clear name (pencil), and delete the empty "Table" data source the blank report came with](images/designer-guide/01-08-rename-query.jpg)

*Screenshot 01-08*

Click **Save**, so that the query can be tested.

**Step 7.** Reopen the queries any time with the "Edit the queries" button. Test runs the selected query and shows its first 100 rows; below them is the MQL (Metadata Query Language) the server wrote.

![01-09: Reopen the queries any time with the "Edit the queries" button](images/designer-guide/01-09-query-test.jpg)

*Screenshot 01-09*

**Step 8.** The eye beside a query shows its first 100 rows.

![01-10: The eye beside a query shows its first 100 rows](images/designer-guide/01-10-query-preview.jpg)

*Screenshot 01-10*

**Step 9.** Add a second query (+) to the same data source: the list of years a reader can choose from. "Distinct rows" keeps one row per year.

![01-11: Add a second query (+) to the same data source: the list of years a reader can choose from](images/designer-guide/01-11-second-query.jpg)

*Screenshot 01-11*

Rename the second query to `Years`, then save.

### Ask the reader for a year

**Step 1.** Parameters, Edit. "Plain" asks for a typed value, "List" offers values from a query.

![01-12: Parameters, Edit](images/designer-guide/01-12-parameters-empty.jpg)

*Screenshot 01-12*

**Step 2.** A list parameter. Its name must match the parameter name in the query filter. The values come from the Years query. Preview shows what a reader will see.

![01-13: A list parameter](images/designer-guide/01-13-parameter-list.jpg)

*Screenshot 01-13*

**Step 3.** The parameter as a reader sees it, with the years read from the data.

![01-14: The parameter as a reader sees it, with the years read from the data](images/designer-guide/01-14-parameter-preview.jpg)

*Screenshot 01-14*

### Group the rows

**Step 1.** Groups, Edit. The outer group breaks on Region, the inner one on Facility. Give each a name (totals need it), add its field, and choose header and footer options.

![01-15: Groups, Edit](images/designer-guide/01-15-groups.jpg)

*Screenshot 01-15*

### Set up the page

**Step 1.** Report properties, General: title, author, subject, keywords and description are saved in the file and in the PDF.

![01-16: Report properties, General: title, author, subject, keywords and description are saved in the file and in the PDF](images/designer-guide/01-16-properties-general.jpg)

*Screenshot 01-16*

**Step 2.** Output: the format the viewer starts with, whether it is locked, and the text encodings of HTML and CSV.

![01-17: Output: the format the viewer starts with, whether it is locked, and the text encodings of HTML and CSV](images/designer-guide/01-17-properties-output.jpg)

*Screenshot 01-17*

**Step 3.** Page: paper, orientation, units and margins. Half-inch margins leave 7.5 inches (540 points) for the columns.

![01-18: Page: paper, orientation, units and margins](images/designer-guide/01-18-properties-page.jpg)

*Screenshot 01-18*

### Title and columns

**Step 1.** Click a band name to select it, then set its height in points under Style (or drag the band's lower edge).

![01-19: Click a band name to select it, then set its height in points under Style (or drag the band's lower edge)](images/designer-guide/01-19-band-height.jpg)

*Screenshot 01-19*

**Step 2.** Drag a Label from the palette onto the report header. It stays selected, and its properties open on the right.

![01-20: Drag a Label from the palette onto the report header](images/designer-guide/01-20-drop-label.jpg)

*Screenshot 01-20*

**Step 3.** Attributes holds the text ("value"); Style holds position, size, font and colours. Name the element so you can find it again.

![01-21: Attributes holds the text ("value"); Style holds position, size, font and colours](images/designer-guide/01-21-label-text.jpg)

*Screenshot 01-21*

**Step 4.** A message field mixes text and fields: $(Year) is replaced when the report runs. The dialog shows the result on a sample value.

![01-22: A message field mixes text and fields: $(Year) is replaced when the report runs](images/designer-guide/01-22-message.jpg)

*Screenshot 01-22*

**Step 5.** Drag a field from the Data tab onto the Details band. You get a field in the details and a label with its name in the details header.

![01-23: Drag a field from the Data tab onto the Details band](images/designer-guide/01-23-drop-field.jpg)

*Screenshot 01-23*

Do the same for the other columns. Set x, width and alignment under Style, so that they line up.

**Step 6.** The header labels start with the field's name from the model. Where you want other words, select the label and type them under Attributes, value.

![01-24: The header labels start with the field's name from the model](images/designer-guide/01-24-header-label.jpg)

*Screenshot 01-24*

**Step 7.** Number format: pick a common format or type a pattern, and say what to print when there is no value. The samples show the result.

![01-25: Number format: pick a common format or type a pattern, and say what to print when there is no value](images/designer-guide/01-25-number-format.jpg)

*Screenshot 01-25*

### Calculated columns and other functions

**Step 1.** Functions, Edit. Choose a type, click +, then fill it in. An Open Formula computes a value for each row: here days of stay divided by encounters.

![01-26: Functions, Edit](images/designer-guide/01-26-function-formula.jpg)

*Screenshot 01-26*

**Step 2.** Averages and percentages must not be added up. Sum Quotient divides one total by another for a group, so each subtotal is right.

![01-27: Averages and percentages must not be added up](images/designer-guide/01-27-function-quotient.jpg)

*Screenshot 01-27*

**Step 3.** Row Banding shades every other row. The other report functions (page numbers, hide repeating values, running totals) are in the same list.

![01-28: Row Banding shades every other row](images/designer-guide/01-28-function-banding.jpg)

*Screenshot 01-28*

Apply and save. Now drag `AvgStay` and `PaidShare` from Functions onto the details.

**Step 4.** A formula arrives as a text field. Arrange, Morph into, Number field turns it into a number, so it can have a number format.

![01-29: A formula arrives as a text field](images/designer-guide/01-29-morph.jpg)

*Screenshot 01-29*

### Group headings and totals

**Step 1.** Set a band's height, background and text colour and everything in it inherits them. Drag Region and Facility onto their group headers.

![01-30: Set a band's height, background and text colour and everything in it inherits them](images/designer-guide/01-30-group-headers.jpg)

*Screenshot 01-30*

**Step 2.** Right-click a number field in the details and choose "Add a total".

![01-31: Right-click a number field in the details and choose "Add a total"](images/designer-guide/01-31-right-click-total.jpg)

*Screenshot 01-31*

**Step 3.** Choose the function (sum, count, average, minimum, maximum, percent of total, running total) and the group, or the whole report. The total lands in that footer, under its column.

![01-32: Choose the function (sum, count, average, minimum, maximum, percent of total, running total) and the group, or the whole report](images/designer-guide/01-32-total-dialog.jpg)

*Screenshot 01-32*

Repeat this for each column and for Region and the whole report. Drag the `AvgStay_...` and `PaidShare_...` functions into the footers by hand.

### Page footer and watermark

**Step 1.** The run date is the field "report.date". Date format works like the number format.

![01-33: The run date is the field "report.date"](images/designer-guide/01-33-date-format.jpg)

*Screenshot 01-33*

**Step 2.** The page footer: run date, a message with a system value (the reader's locale), and the page number function.

![01-34: The page footer: run date, a message with a system value (the reader's locale), and the page number function](images/designer-guide/01-34-page-footer.jpg)

*Screenshot 01-34*

**Step 3.** What you put on the Watermark band prints behind every page. Use a very light colour.

![01-35: What you put on the Watermark band prints behind every page](images/designer-guide/01-35-watermark.jpg)

*Screenshot 01-35*

### Finish the look

**Step 1.** Select the report itself (top of the Report tree) and set a font: every element without its own font uses it.

![01-36: Select the report itself (top of the Report tree) and set a font: every element without its own font uses it](images/designer-guide/01-36-report-font.jpg)

*Screenshot 01-36*

**Step 2.** So that column headings print again when a facility continues on the next page, select the Details Header band and set repeat-header to true.

![01-42: So that column headings print again when a facility continues on the next page, select the Details Header band and set repeat-header to true](images/designer-guide/01-42-repeat-header.jpg)

*Screenshot 01-42*

**Step 3.** Shift-click selects several elements. A change in the properties applies to all of them, as one undo step. Values that differ show as (mixed).

![01-43: Shift-click selects several elements](images/designer-guide/01-43-multi-select.jpg)

*Screenshot 01-43*

### Preview and export

**Step 1.** Preview shows the report, with unsaved changes, under the canvas. The year is asked for beside it.

![01-37: Preview shows the report, with unsaved changes, under the canvas](images/designer-guide/01-37-preview-split.jpg)

*Screenshot 01-37*

**Step 2.** Full view gives the preview the whole window. Use the arrows or type a page number to move.

![01-38: Full view gives the preview the whole window](images/designer-guide/01-38-preview-full.jpg)

*Screenshot 01-38*

**Step 3.** The last page: subtotals for each facility and region, and the total of all regions.

![01-39: The last page: subtotals for each facility and region, and the total of all regions](images/designer-guide/01-39-preview-last.jpg)

*Screenshot 01-39*

**Step 4.** Choose another year: the report runs again at once.

![01-40: Choose another year: the report runs again at once](images/designer-guide/01-40-preview-parameter.jpg)

*Screenshot 01-40*

**Step 5.** Export makes a file from what you see, with the preview's parameter values. Eight formats are offered. Rich text leaves out charts, barcodes and PNG images, as the menu says.

![01-41: Export makes a file from what you see, with the preview's parameter values](images/designer-guide/01-41-export-menu.jpg)

*Screenshot 01-41*

The numbers were checked against the database for 2025: 6,295 encounters, 1,158 days of stay, $17,999,519 charged and $5,377,351 paid. [Open the PDF](examples/designer-reports/Encounter%20Summary.pdf).

## Report 2: Lab Results Review

A landscape list of lab results that need attention. The reader chooses a category, tests, flags and a range of dates. Colours point out what matters.

### Filters with several values

**Step 1.** A filter on text can offer the values in the data: tick the ones to keep. With a parameter these become the defaults.

![02-01: A filter on text can offer the values in the data: tick the ones to keep](images/designer-guide/02-01-filter-values.jpg)

*Screenshot 02-01*

**Step 2.** Five filters, each with a parameter: lab category, tests, result flags and a date range.

![02-02: Five filters, each with a parameter: lab category, tests, result flags and a date range](images/designer-guide/02-02-filters-parameters.jpg)

*Screenshot 02-02*

### Lists that depend on each other

**Step 1.** The list of tests is filtered by the Category parameter. That is what makes the second list follow the first.

![02-03: The list of tests is filtered by the Category parameter](images/designer-guide/02-03-cascading-query.jpg)

*Screenshot 02-03*

**Step 2.** Lab tests is a list that allows several values. Its values come from the query that uses the Category parameter. Type the default values one per line. "Re-evaluate on failed values" is a setting for the report viewer.

![02-04: Lab tests is a list that allows several values](images/designer-guide/02-04-parameter-cascading.jpg)

*Screenshot 02-04*

**Step 3.** Preview: the questions a reader will see. Choose another category and the list of tests changes.

![02-06: Preview: the questions a reader will see](images/designer-guide/02-06-parameter-panel.jpg)

*Screenshot 02-06*

**Step 4.** With Renal chosen, only the renal tests are offered. The old choices no longer fit, so the panel asks the reader to choose again.

![02-07: With Renal chosen, only the renal tests are offered](images/designer-guide/02-07-parameter-cascade.jpg)

*Screenshot 02-07*

### A date parameter

**Step 1.** A plain parameter for a date, with a date picker and a format. The default is a formula: =DATE(2026;10;31) is that day on every server, and =TODAY() follows the calendar.

![02-05: A plain parameter for a date, with a date picker and a format](images/designer-guide/02-05-parameter-date.jpg)

*Screenshot 02-05*

### Hide repeated values

**Step 1.** Hide Repeating prints a date only when it changes. It works on the element with the name you give here ("ResultDate").

![02-10: Hide Repeating prints a date only when it changes](images/designer-guide/02-10-function-hide-repeating.jpg)

*Screenshot 02-10*

### Formulas on properties

**Step 1.** Any property can be worked out by a formula: click ƒ beside it. Here the flag's text colour depends on its value. The server checks the formula as you type, and Evaluate runs it on the first row.

![02-11: Any property can be worked out by a formula: click ƒ beside it](images/designer-guide/02-11-style-formula.jpg)

*Screenshot 02-11*

**Step 2.** The Formulas tab lists every formula on the selected element.

![02-12: The Formulas tab lists every formula on the selected element](images/designer-guide/02-12-formulas-tab.jpg)

*Screenshot 02-12*

**Step 3.** A mistake is marked where it is, and Save formula stays off until it is fixed.

![02-13: A mistake is marked where it is, and Save formula stays off until it is fixed](images/designer-guide/02-13-formula-error.jpg)

*Screenshot 02-13*

### Conditional formatting

**Step 1.** Conditional formatting on a number field. Rule 1: the three highest results of each test in bold. Rule 2: a colour scale from white to red. "Compare values across" sets the group.

![02-14: Conditional formatting on a number field](images/designer-guide/02-14-conditional-rank-scale.jpg)

*Screenshot 02-14*

**Step 2.** On Turnaround, a rule on the value: red and bold above 24 hours. When you open the dialog again, it shows the rules the field has. Change them, or remove one with its trash icon, and click Apply.

![02-15: On Turnaround, a rule on the value: red and bold above 24 hours](images/designer-guide/02-15-conditional-value.jpg)

*Screenshot 02-15*

**Step 3.** To take a formula away, click ƒ beside the property (blue when there is a formula), then Remove formula.

![02-16-remove-formula: To take a formula away, click ƒ beside the property (blue when there is a formula), then Remove formula](images/designer-guide/02-16-remove-formula.jpg)

*Screenshot 02-16-remove-formula*

### When there is no data

**Step 1.** The No Data band prints when the query returns no rows.

![02-16-no-data-band: The No Data band prints when the query returns no rows](images/designer-guide/02-16-no-data-band.jpg)

*Screenshot 02-16-no-data-band*

**Step 2.** A formula on "visible" shows or hides a band or element. Here the heading is left out when there is no data.

![02-19: A formula on "visible" shows or hides a band or element](images/designer-guide/02-19-visible-formula.jpg)

*Screenshot 02-19*

### The result

**Step 1.** The finished report. The flag colours, the bold top three, the colour scale and the red turnaround times follow the rules.

![02-17: The finished report](images/designer-guide/02-17-preview.jpg)

*Screenshot 02-17*

**Step 2.** No critical TSH result in this month: only the No Data band prints.

![02-18: No critical TSH result in this month: only the No Data band prints](images/designer-guide/02-18-preview-no-data.jpg)

*Screenshot 02-18*

Counts and averages were checked against the database for October 2026 (53 glucose, 44 hemoglobin, 5 lactate and 20 vitamin D results). [Open the PDF](examples/designer-reports/Lab%20Results%20Review.pdf).

## Report 3: Patient Sheet

One page about one patient: a card with details, a barcode, and the list of visits. The second half shows every tool for working on the canvas.

### Parameters of every plain kind

**Step 1.** A plain text parameter. The post-processing formula tidies what the reader types: no spaces around it, and capital letters.

![03-01: A plain text parameter](images/designer-guide/03-01-parameter-text.jpg)

*Screenshot 03-01*

**Step 2.** Other kinds: a date whose default is worked out by a formula (=TODAY()), a multi-line text, and a hidden parameter that a link or schedule can set. The arrows change their order.

![03-02: Other kinds: a date whose default is worked out by a formula (=TODAY()), a multi-line text, and a hidden parameter that a link or schedule can set](images/designer-guide/03-02-parameter-kinds.jpg)

*Screenshot 03-02*

### Images

**Step 1.** An image can be linked to a web address, which the server fetches each time. An address it can't use is refused with a reason.

![03-03: An image can be linked to a web address, which the server fetches each time](images/designer-guide/03-03-image-link.jpg)

*Screenshot 03-03*

**Step 2.** Or embed a PNG, JPEG or GIF file, which is then saved inside the report.

![03-04: Or embed a PNG, JPEG or GIF file, which is then saved inside the report](images/designer-guide/03-04-image-embed.jpg)

*Screenshot 03-04*

### Barcode

**Step 1.** A barcode shows the value of its field. Choose the barcode type under Attributes; Code 128 takes letters and digits.

![03-05: A barcode shows the value of its field](images/designer-guide/03-05-barcode.jpg)

*Screenshot 03-05*

### Bands and shapes

**Step 1.** A Band is a box that holds other elements. They move with it and use its background and font. Drop elements inside it.

![03-06: A Band is a box that holds other elements](images/designer-guide/03-06-band.jpg)

*Screenshot 03-06*

**Step 2.** Rectangles, ellipses and lines. This dot takes its colour from a formula on the risk tier.

![03-07: Rectangles, ellipses and lines](images/designer-guide/03-07-shapes.jpg)

*Screenshot 03-07*

### Rows that grow

**Step 1.** dynamic-height lets a field grow when its text needs more lines, and the row grows with it. Here it is on for the diagnosis.

![03-08: dynamic-height lets a field grow when its text needs more lines, and the row grows with it](images/designer-guide/03-08-dynamic-height.jpg)

*Screenshot 03-08*

### The result

**Step 1.** The finished sheet, with a note typed by the reader.

![03-09: The finished sheet, with a note typed by the reader](images/designer-guide/03-09-preview.jpg)

*Screenshot 03-09*

The totals match the database: 16 visits, $185,306 charged and $53,863 paid. [Open the PDF](examples/designer-reports/Patient%20Sheet.pdf).

### Canvas: view and guide lines

**Step 1.** View: rulers and their unit, the grid, what elements snap to, guide lines, alignment hints, and a red tint on elements that overlap. Your choices are remembered.

![03-10: View: rulers and their unit, the grid, what elements snap to, guide lines, alignment hints, and a red tint on elements that overlap](images/designer-guide/03-10-view-settings.jpg)

*Screenshot 03-10*

**Step 2.** Zoom the canvas from 50% to 200%. The ruler now counts in another unit.

![03-11: Zoom the canvas from 50% to 200%](images/designer-guide/03-11-zoom.jpg)

*Screenshot 03-11*

**Step 3.** Click a ruler to add a guide line; elements snap to it. Guide lines are saved in the report and never printed.

![03-12: Click a ruler to add a guide line; elements snap to it](images/designer-guide/03-12-guide-line.jpg)

*Screenshot 03-12*

### Canvas: select and arrange

**Step 1.** Drag on an empty part of a band to select everything the frame touches.

![03-13: Drag on an empty part of a band to select everything the frame touches](images/designer-guide/03-13-rubber-band.jpg)

*Screenshot 03-13*

**Step 2.** Arrange, Align: line up the selected elements by an edge or their centres.

![03-14: Arrange, Align: line up the selected elements by an edge or their centres](images/designer-guide/03-14-align.jpg)

*Screenshot 03-14*

**Step 3.** Distribute: even out the spaces between three or more elements.

![03-15: Distribute: even out the spaces between three or more elements](images/designer-guide/03-15-distribute.jpg)

*Screenshot 03-15*

**Step 4.** Make the selected elements as wide or as high as the one selected last.

![03-16: Make the selected elements as wide or as high as the one selected last](images/designer-guide/03-16-same-size.jpg)

*Screenshot 03-16*

**Step 5.** The three labels after aligning, distributing and sizing.

![03-17: The three labels after aligning, distributing and sizing](images/designer-guide/03-17-arranged.jpg)

*Screenshot 03-17*

### Canvas: move and resize

**Step 1.** Drag an element to move it. With "Alignment hints" on, a red line shows when its edge lines up with another element.

![03-18: Drag an element to move it](images/designer-guide/03-18-drag-hint.jpg)

*Screenshot 03-18*

**Step 2.** Drag a handle to resize. Arrow keys move the selection by 1 point, Shift and an arrow by one grid step.

![03-19: Drag a handle to resize](images/designer-guide/03-19-resize.jpg)

*Screenshot 03-19*

**Step 3.** The arrow beside a band's name folds the band on the canvas.

![03-28: The arrow beside a band's name folds the band on the canvas](images/designer-guide/03-28-collapse-band.jpg)

*Screenshot 03-28*

**Step 4.** Drag a band's lower edge to make it higher; the height in points shows beside it.

![03-29: Drag a band's lower edge to make it higher; the height in points shows beside it](images/designer-guide/03-29-band-drag.jpg)

*Screenshot 03-29*

### Copy, paste and undo

**Step 1.** Edit: cut, copy, paste, duplicate, paste format and delete, with their keyboard shortcuts.

![03-21: Edit: cut, copy, paste, duplicate, paste format and delete, with their keyboard shortcuts](images/designer-guide/03-21-edit-menu.jpg)

*Screenshot 03-21*

**Step 2.** Copy the title, select the label "One", then Paste format: the label takes the title's font, size and colour.

![03-22: Copy the title, select the label "One", then Paste format: the label takes the title's font, size and colour](images/designer-guide/03-22-paste-format.jpg)

*Screenshot 03-22*

**Step 3.** Undo and Redo go back and forth through every change, also with Ctrl/Cmd+Z and Ctrl/Cmd+Shift+Z.

![03-23: Undo and Redo go back and forth through every change, also with Ctrl/Cmd+Z and Ctrl/Cmd+Shift+Z](images/designer-guide/03-23-undo-redo.jpg)

*Screenshot 03-23*

### Work in several reports

**Step 1.** Open shows the .prpt reports in a folder. The report opens in a new tab.

![03-31: Open shows the .prpt reports in a folder](images/designer-guide/03-31-open-dialog.jpg)

*Screenshot 03-31*

**Step 2.** Several reports can be open at once, each in its own tab. Each keeps its changes when you switch. A dot marks a report with unsaved changes.

![03-20: Several reports can be open at once, each in its own tab](images/designer-guide/03-20-tabs.jpg)

*Screenshot 03-20*

**Step 3.** Closing a tab with unsaved changes asks first. Choose "Keep it open" to go back and save.

![03-32: Closing a tab with unsaved changes asks first](images/designer-guide/03-32-close-question.jpg)

*Screenshot 03-32*

**Step 4.** Copied elements can be pasted into another open report.

![03-24: Copied elements can be pasted into another open report](images/designer-guide/03-24-paste-other-report.jpg)

*Screenshot 03-24*

### The structure tree and properties

**Step 1.** The Report tab lists every band and element. Click one to select it; right-click for its menu.

![03-25: The Report tab lists every band and element](images/designer-guide/03-25-tree-menu.jpg)

*Screenshot 03-25*

**Step 2.** Hide in the designer takes an element off the canvas while you work; it still prints. The crossed-out eye marks it.

![03-26: Hide in the designer takes an element off the canvas while you work; it still prints](images/designer-guide/03-26-hide.jpg)

*Screenshot 03-26*

**Step 3.** Drag in the tree to change the drawing order (later ones are drawn on top) or to move an element into another band. Here the barcode went above the logo.

![03-27: Drag in the tree to change the drawing order (later ones are drawn on top) or to move an element into another band](images/designer-guide/03-27-tree-drag.jpg)

*Screenshot 03-27*

**Step 4.** Find a property by a part of its name. Expert also shows the properties you rarely need.

![03-30: Find a property by a part of its name](images/designer-guide/03-30-find-property.jpg)

*Screenshot 03-30*

## Report 4: MRR Review

Monthly recurring revenue (MRR) on one page: three summary figures, two charts and a table with small charts in each row. It uses the model *Revenue (MRR)* with the columns Year-Month, MRR, the five kinds of change, Net New MRR and Active Accounts.

### Functions for the figures and sparklines

Add **Maximum** and **Sum** functions for the summary figures, then place them as number fields in the report header. Report formulas have no ROUND; use INT.

**Step 1.** Open Formula (Advanced) can use its own value from before. Here it collects the months so far for a line sparkline. It can run more than once for a row, so the formula adds a number only when it is new.

![04-01: Open Formula (Advanced) can use its own value from before](images/designer-guide/04-01-function-advanced.jpg)

*Screenshot 04-01*

### Add a chart

**Step 1.** Drag Chart from the palette onto the report header. A new chart is a bar chart of the first text and number field, and its dialog opens.

![04-02: Drag Chart from the palette onto the report header](images/designer-guide/04-02-chart-new.jpg)

*Screenshot 04-02*

**Step 2.** Data: what the chart reads. This type has two plots, so it has two sets of data: MRR for the bars, active accounts for the line. Series-by-value gives each a name for the legend.

![04-03: Data: what the chart reads](images/designer-guide/04-03-chart-data.jpg)

*Screenshot 04-03*

**Step 3.** Look: titles, colours, legend, axes and number formats. "Find a property" searches them. Here the bars and the line get their own colour.

![04-04: Look: titles, colours, legend, axes and number formats](images/designer-guide/04-04-chart-look.jpg)

*Screenshot 04-04*

**Step 4.** A tick box shows what the chart does now: the legend's border is on until you untick it.

![04-11: A tick box shows what the chart does now: the legend's border is on until you untick it](images/designer-guide/04-11-chart-legend.jpg)

*Screenshot 04-11*

A font size and **x-axis-label-width** under X-Axis make room for longer labels.

### A second chart, stacked

**Step 1.** A chart can read several number fields: add each one under value-columns, and its name, in the same order, under series-by-value.

![04-05: A chart can read several number fields: add each one under value-columns, and its name, in the same order, under series-by-value](images/designer-guide/04-05-chart-series.jpg)

*Screenshot 04-05*

**Step 2.** Set the chart's position and size like any element. On the canvas a chart is a box; double-click it to open its dialog again.

![04-06: Set the chart's position and size like any element](images/designer-guide/04-06-charts-canvas.jpg)

*Screenshot 04-06*

### Sparklines

**Step 1.** A bar sparkline draws a small chart in each row. Its field gives the numbers as text, such as 141,34,36,11. The highest and the last bar have their own colour.

![04-07: A bar sparkline draws a small chart in each row](images/designer-guide/04-07-bar-sparkline.jpg)

*Screenshot 04-07*

**Step 2.** A line sparkline shows a trend: here MRR from the first month up to this row.

![04-08: A line sparkline shows a trend: here MRR from the first month up to this row](images/designer-guide/04-08-line-sparkline.jpg)

*Screenshot 04-08*

**Step 3.** A pie sparkline shows one number from 0 to 1, given by a field or a formula. The slices say up to which value each colour is used.

![04-09: A pie sparkline shows one number from 0 to 1, given by a field or a formula](images/designer-guide/04-09-pie-sparkline.jpg)

*Screenshot 04-09*

### The result

**Step 1.** The finished report. The toggle buttons choose the year.

![04-10: The finished report](images/designer-guide/04-10-preview.jpg)

*Screenshot 04-10*

The months match the database. November 2026: $5,283,152 MRR and 1,831 active accounts. [Open the PDF](examples/designer-reports/MRR%20Review.pdf).

## Report 5: Support Tickets

One customer's tickets, grouped by priority. It is a report of its own, and the next report links to it. It asks for the parameter **Account**, a list of active Enterprise customers.

**Step 1.** A survey scale marks a score on a line. Give it a field, and the lowest and highest score.

![05-01: A survey scale marks a score on a line](images/designer-guide/05-01-survey-scale.jpg)

*Screenshot 05-01*

**Step 2.** Support Tickets for one customer. Customer Health, the next report, opens it for the customer you click.

![05-02: Support Tickets for one customer](images/designer-guide/05-02-tickets-preview.jpg)

*Screenshot 05-02*

All 26 tickets of Juniper Cloud BV were compared with the database row by row, and the 22 within the service level. [Open the PDF](examples/designer-reports/Support%20Tickets.pdf).

## Report 6: Customer Health

Survey answers (0 to 10) per customer, with a link from each customer to its tickets.

### Keep only customers with enough answers

**Step 1.** A filter can look at a total instead of each row: keep the customers with at least five answers.

![06-01: A filter can look at a total instead of each row: keep the customers with at least five answers](images/designer-guide/06-01-filter-total.jpg)

*Screenshot 06-01*

The model's averages used to be cut off to whole numbers (CWBA-437), so this report works out its own: it takes the **SUM** of Average Score and divides it by Responses with an Open Formula named `Score`.

### Arrows and a survey scale with a range

**Step 1.** Arrows compare each value with the others: green up for the top third, amber for the middle, red down for the bottom third.

![06-02: Arrows compare each value with the others: green up for the top third, amber for the middle, red down for the bottom third](images/designer-guide/06-02-conditional-arrows.jpg)

*Screenshot 06-02*

**Step 2.** A survey scale can shade a range: here 7 to 8, the neutral scores. Left of it are unhappy customers, right of it happy ones.

![06-03: A survey scale can shade a range: here 7 to 8, the neutral scores](images/designer-guide/06-03-survey-range.jpg)

*Screenshot 06-03*

### Links

**Step 1.** Browse to the report that the link opens.

![06-04: Browse to the report that the link opens](images/designer-guide/06-04-link-browse.jpg)

*Screenshot 06-04*

**Step 2.** A drill-down link: the report to open, and its parameters with a value from the row. Here the customer's name goes to the parameter Account.

![06-05: A drill-down link: the report to open, and its parameters with a value from the row](images/designer-guide/06-05-link-drill-down.jpg)

*Screenshot 06-05*

**Step 3.** A link can also go to a fixed web address, or to one that a formula works out.

![06-06: A link can also go to a fixed web address, or to one that a formula works out](images/designer-guide/06-06-link-web.jpg)

*Screenshot 06-06*

**Step 4.** The finished report. Links work in the exported files, not in the preview.

![06-07: The finished report](images/designer-guide/06-07-preview.jpg)

*Screenshot 06-07*

**Step 5.** Clicking a customer opens Support Tickets in the server's report viewer, already set to that customer.

![06-08: Clicking a customer opens Support Tickets in the server's report viewer, already set to that customer](images/designer-guide/06-08-drill-down-result.jpg)

*Screenshot 06-08*

Checked against the database: 124 customers, and the averages of the four shown highest. 

## Report 7: Chart Gallery

All 17 chart types on the same four rows. For each one: add a chart, choose its type, give it a title under Look, and set its place and size.

**Step 1.** Choosing another chart type keeps what both have, and fills in fields the new type needs. A note says when the data is read another way. A bubble chart needs three numbers: x, y and size.

![07-01: Choosing another chart type keeps what both have, and fills in fields the new type needs](images/designer-guide/07-01-chart-type-notes.jpg)

*Screenshot 07-01*

**Step 2.** The first page: area, bar, bar and line, line, pie, ring, multi pie and radar charts.

![07-02: The first page: area, bar, bar and line, line, pie, ring, multi pie and radar charts](images/designer-guide/07-02-gallery-1.jpg)

*Screenshot 07-02*

**Step 3.** The second page: waterfall, thermometer, bubble, scatter plot and the XY charts.

![07-03: The second page: waterfall, thermometer, bubble, scatter plot and the XY charts](images/designer-guide/07-03-gallery-2.jpg)

*Screenshot 07-03*

**Tips.** A waterfall chart takes its last category as the total, so give it a total row; here North America plays that part only to show the type. A thermometer needs its ranges set to the size of your number, and it cuts off a number that is wider than its bulb: here the total of 159,359 shows as "59,35". The XY charts need two number fields. [Open the PDF](examples/designer-reports/Chart%20Gallery.pdf).

## More screens

### Other ways to get data

**Step 1.** Edit as MQL shows the query as text, for conditions the builder can't make. The server checks it before saving. Cancel if you only wanted to look.

![08-01: Edit as MQL shows the query as text, for conditions the builder can't make](images/designer-guide/08-01-edit-mql.jpg)

*Screenshot 08-01*

**Step 2.** A table data source holds a small list that you type in, such as targets or labels.

![08-02: A table data source holds a small list that you type in, such as targets or labels](images/designer-guide/08-02-table-source.jpg)

*Screenshot 08-02*

**Step 3.** The SQL data source screen. An administrator first approves the connections that reports may query. The reports in this guide don't need it.

![08-03: The SQL data source screen](images/designer-guide/08-03-sql-source.jpg)

*Screenshot 08-03*

**Step 4.** The OLAP screen queries an analysis (Mondrian) model with MDX. It also needs an administrator's approval.

![08-04: The OLAP screen queries an analysis (Mondrian) model with MDX](images/designer-guide/08-04-olap-source.jpg)

*Screenshot 08-04*

### Messages in the preview

**Step 1.** The preview says when something can't be drawn. Here a barcode type that takes only digits got letters (tried without saving).

![08-05: The preview says when something can't be drawn](images/designer-guide/08-05-barcode-message.jpg)

*Screenshot 08-05*

### Reports made in Report Designer

**Step 1.** A report made in Report Designer can hold a sub-report: a report inside the report. Double-click it to open it. (This is a Steel Wheels sample. The web designer can add sub-reports too: see the [user guide](user-guide.md#sub-reports).)

![09-01: A report made in Report Designer can hold a sub-report: a report inside the report](images/designer-guide/09-01-sub-report.jpg)

*Screenshot 09-01*

**Step 2.** The sub-report has its own bands, data, groups and functions. The path above the toolbar leads back; saving saves the whole report.

![09-02: The sub-report has its own bands, data, groups and functions](images/designer-guide/09-02-sub-report-open.jpg)

*Screenshot 09-02*

**Step 3.** Parts that the web can't edit are listed in a yellow bar, and kept as they are. (When this was taken, the table of contents and the index were such parts; they can be edited now.) "Edit in Report Designer" downloads the file for the desktop program.

![09-03: Parts that the web can't edit yet, here a table of contents and an index, are listed in a yellow bar](images/designer-guide/09-03-read-only.jpg)

*Screenshot 09-03*

### View and schedule in the console

**Step 1.** In the console, Files lists the finished reports. The menu at the end of a row opens a report, runs it in the background, schedules or shares it.

![09-04: In the console, Files lists the finished reports](images/designer-guide/09-04-console-files.jpg)

*Screenshot 09-04*

**Step 2.** Open shows the report in the console. View as switches between web page and PDF; Download saves it.

![09-06: Open shows the report in the console](images/designer-guide/09-06-console-viewer.jpg)

*Screenshot 09-06*

**Step 3.** Schedule runs a report by itself: set how often, the output format and the parameter values. The output goes to a folder you choose.

![09-05: Schedule runs a report by itself: set how often, the output format and the parameter values](images/designer-guide/09-05-schedule.jpg)

*Screenshot 09-05*

## The AI assistant

The designer has an AI assistant that can draft a report, write formulas, propose parameters, write SQL, and add a short
summary to scheduled reports. It only proposes: nothing in your report changes until you choose to use what it wrote,
and **Undo** takes it back.

**Before you can use it**, an administrator must do two things (see [For administrators](user-guide.md#for-administrators)
in the user guide):

1. Set an AI provider for all assistants under **Administration › AI providers** in the console. No provider, no
   assistant: the designer works the same without it.
2. In the designer, choose **More › Report assistant settings** and tick **Turn on the report assistant**.

You need **Create Content** to use it (and **Write Report Queries** for the SQL assistant). Each user may ask 20 times an
hour, all the assistants together. It answers in the language of the designer's screen.

**Check every answer.** The assistant is a language model and can be wrong, even when what it proposes passes the checks
below: a formula can be valid and still work out the wrong thing, and a query can run and still count the wrong rows.
Read the explanation, run the preview, and compare a figure or two with what you know.

For when to use each assistant, how to ask, and how to check its answers, with worked examples on the sample data, see
[Getting the most from the Report assistant](assistant-best-practices.md).

### What is sent to the AI provider

The provider is a service outside the server (for example OpenAI), unless your administrator set up one of your own.
Nothing is sent until you choose **Draft**, **Write**, **Explain**, **Fix it** or **Propose**, or a ticked schedule runs.
Your report's **rows are never sent**. What is sent:

| Assistant | Sent with every request |
|---|---|
| Describe it, and Quick's **Assistant** | Your sentence; the names, descriptions and types of the fields of the data you may use. To change a draft or a Quick report, also its current layout: columns, groups, totals, page, chart, and the **values in its filters** (for example *Region in Northeast, West*) |
| Formula assistant (designer and Quick) | Your sentence; the formula in the editor; the engine's error; the names, labels, types (and in Quick the descriptions) of the report's fields |
| Parameter assistant | Your sentence; the names and types of the report's fields, parameters and system values. Not the query |
| SQL assistant | Your sentence; the query in the editor; for **Fix it**, the error your **Run query** got; the names and types of the connection's tables and columns, and the report's parameter names |
| Scheduled summaries | Real figures: the report's grand totals and the previous run's. With **Group names**, the names and totals of the ten largest groups too |

So a value can still leave the server when you put it there yourself: a filter value, a value written in a formula or
query (`WHERE region = 'West'`), or a database error that quotes one. Scheduled summaries are the one part that sends
figures from the data, and only for schedules an administrator ticked.

Every request is written to the request list in **Report assistant settings** (the user, the report, the first 300
characters of the request, the outcome, calls and tokens). Only administrators see it.

### Draft a report from a description

**Where:** **New › Report**, choose **Describe it**. In a Quick report, **Assistant** in the toolbar changes the open
report the same way.

**What to type:** one or two sentences, for example *monthly paid claims by region, subtotal per region, landscape* or
*lab results by lab category with the number of abnormal results per category and a grand total*. Choose the data, or
leave it to the assistant, which picks from the data you may use.

**What you get:** a summary of the draft (data, columns, groups, filters, totals, page, chart) or a question when it needs
one. **Change the draft** sends another sentence; **Discard** drops it. **Create report** makes it and opens it in Quick.
In Quick, **Apply** changes the report as one step that **Undo** reverts.

**Limits:** it can only use fields of that data; a draft naming anything else is refused. A request has at most 1,000
characters. Quick's **Assistant** isn't offered once the layout was edited by hand in Designer mode.

![The New report dialog with Describe it](images/designer-guide/ai-01-describe-it.jpg)

### Write, explain and fix formulas

**Where:** the formula editor (the **f** beside any property, a function's formula, a condition). The **Formula
assistant** is at the top.

**What to type:** what the formula should work out, for example *margin as a percentage of revenue* or *the facility
name in upper case*, then **Write**. **Explain** says in plain words what the formula in the editor does. **Fix it**
appears when the formula fails.

**What you get:** a formula and a short explanation. **Use this formula** puts it in the editor; nothing is saved until
**Save formula**.

**Limits:** every proposal is checked by the reporting engine first and may use only this report's fields. When the
engine refuses it twice, it is shown with the engine's error and can't be used. A formula has at most 10,000 characters.
The check says a formula is valid, not that it is right: use **Evaluate against the report's first row**.

![The Formula assistant wrote =UPPER([FACILITY_NAME]) and Use this formula put it in the editor](images/designer-guide/ai-02-formula-write.jpg)

### Build parameters from a description

**Where:** **Edit** beside Parameters (the parameter editor). The **Parameter assistant** is at the top. It works on the
saved report: save first if you changed its query.

**What to type:** which parameters the report should ask for, for example *a date range on the order date and a region
filter*, then **Propose**.

**What you get:** each parameter with its type, where its choices come from, its default and the filter it puts on the
query, and a short explanation. **Add to the list** puts them in the editor to review. **Apply** adds them as one step
(**Undo** reverts). When the query is SQL the designer can change, it also adds the filter to the query and a query for
each list of choices.

**Limits:** at most 8 parameters per proposal. Columns must be columns of the report's query, names must be new, and
defaults must fit the type; a proposal that fails is shown with what's wrong and can't be added. For other queries the
parameters are added without filters, and the assistant says so: add them to the query yourself.

![The Parameter assistant proposing a Provider name filter](images/designer-guide/ai-03-parameter-proposal.jpg)

### SQL helper for SQL data sources

**Where:** a saved SQL data source's editor (**Data** tab, the source's pencil). The **SQL assistant** is above the
query. The connection must be approved for reports and saved, and you need **Write Report Queries**.

**What to type:** what the query should return, for example *number of encounters per facility* or *total sales per
region this year, largest first*, then **Write**. **Explain** describes the query in the editor. **Fix it** appears after
**Run query** failed.

**What you get:** a query and an explanation, or a question back. **Use this query** puts it in the editor; nothing runs
until **Run query**, and nothing is saved until **Apply** and **Save**.

**Limits:** a proposal must be a single read-only SELECT that passes the same rules as queries you write, and may name
only the connection's tables. A request to change data (*delete all encounters*) gets a question or a refusal, never a
query. A query has at most 20,000 characters. What a query can read is still decided by the connection's database
account.

![The SQL assistant's query, put in the editor with Use this query](images/designer-guide/ai-04-sql-write.jpg)

### Formula help in Quick's calculated columns

**Where:** in a Quick report, **Add calculated column** (or a calculated column's **Edit calculation…**), with
**Calculation: Formula**. The assistant is above the formula box.

**What to type:** for example *how far the result value is above the reference high*, then **Write**; **Explain** works on
the formula in the box.

**What you get:** a formula over Quick's fields and an explanation. **Use this formula** fills the box only; the column
changes when you choose **Add column** or save it, and **Undo** removes it.

**Limits:** checked by Quick's own formula check, and may name only the report's fields (at most 400 are sent). A quick
report may not be saved yet, so its fields are sent from the dialog.

![The calculated column "Above high" added from the assistant's formula](images/designer-guide/ai-05-quick-calc-added.jpg)

### A summary paragraph in scheduled reports

**Where:** an administrator ticks the schedule under **Scheduled summaries** in **More › Report assistant settings**
(and **Group names** if group names may go to the provider). You don't type anything: the summary is written on every
run.

**What you get:** a short paragraph labelled "Summary written by the AI assistant" with the date, in the schedule's
email. For a Quick report it also goes at the top of the report. For a Report Designer report (`.prpt`), it goes in the
email only and the report file is unchanged; its figures are the numbers printed in the report footer (and with Group
names, in the first group's footer).

**Limits:** the summary is kept only when every number in it is a figure the report shows, a difference from the last
run, or a percentage change. Otherwise, or when the assistant is off, over the server's daily limit (50 by default) or
doesn't answer, the report carries a one-line "Summary skipped" note instead. A `.prpt` with no numbers in its report
footer gets "Summary skipped: the report shows no totals". The report itself is always delivered. A schedule drops off
the list when its owner or report changes. Numbers that pass the check can still be described wrongly (for example a
total called an average): read the summary against the report.

![Report assistant settings: provider, Scheduled summaries and the request list](images/designer-guide/ai-06-assistant-settings.jpg)

### The summary on the Schedules page

**Where:** the console's **Schedules** page. The schedule's owner sees the last run's summary, or its "Summary skipped"
line, under the schedule's name, so a schedule that only saves to a folder still shows it.

**Limits:** only the last run's. The note goes when the schedule is no longer ticked or a run fails.

![Summaries under two schedules on the Schedules page](images/designer-guide/ai-07-schedules-note.jpg)

## Coverage: every feature tried on 2026-12-16

The list comes from the designer's code, its user guide and its merged changes. *Works* means tried here on a Metadata report. A feature with a problem names the Jira issue. "Since #93" means: with that pull request of pentaho-studio-reporting; all of them are in current builds.

**132 features:** 116 work, 2 work with a problem, 11 not possible with Metadata or not in the designer yet, 3 not shown yet.

### Start, open and save

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Start from the console (New menu and card) | all | 00-01 | Works |
| New report | Encounter Summary | 01-01 | Works |
| Open a report | Patient Sheet | 03-31 | Works |
| Several reports in tabs; the address keeps them | Patient Sheet | 03-20 | Works: since #93 (CWBA-428) |
| Save, and Saved or Unsaved changes | all | 03-23 | Works: since #98 (CWBA-425, CWBA-429) |
| Warning when leaving the page with unsaved changes | all | none | Works: the browser asks (no screenshot; a browser dialog can't be captured) |
| Read-only parts banner and Edit in Report Designer | Steel Wheels sample | 09-03 | Works: the download itself was not opened in the desktop program |

### Data sources

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Add a Metadata data source, choose the model | Encounter Summary | 01-03, 01-04 | Works |
| Columns, totals and their order | Encounter Summary | 01-05 | Works |
| Distinct rows | Encounter Summary | 01-11 | Works |
| Filter: a value | Encounter Summary | 01-06 | Works |
| Filter: several values, with search | Lab Results Review | 02-01 | Works |
| Filter with a parameter: text and number fields | Encounter Summary, Lab Results Review | 01-07, 02-02 | Works |
| Filter with a parameter: date fields | Lab Results Review | 02-02 | Works: since #94 (CWBA-426) |
| Prompt option in the filter dialog | Encounter Summary | 01-06 | Works: since #101 (CWBA-430) |
| Filter on a total (count, sum...) | Customer Health | 06-01 | Works |
| Sort | Encounter Summary | 01-07 | Works |
| Several queries in one source; choose the one the report uses | Encounter Summary | 01-08, 01-11 | Works |
| Rename and delete queries and sources | Encounter Summary | 01-08 | Works |
| Test run, and the MQL the server wrote | Encounter Summary | 01-09 | Works |
| Reopen a query in the builder | Encounter Summary | 01-09 | Works: since the fix of CWBA-424 |
| Edit as MQL | Encounter Summary | 08-01 | Works: opened, not changed |
| Preview a query's rows | Encounter Summary | 01-10 | Works |
| SQL data source screen | Encounter Summary | 08-03 | Shown only, because these reports use Metadata: see the SQL and MDX example reports in the [user guide](user-guide.md#data-sources) |
| OLAP (MDX) data source screen | Encounter Summary | 08-04 | Shown only, because these reports use Metadata: see the SQL and MDX example reports in the [user guide](user-guide.md#data-sources) |
| Table (static data) screen | Encounter Summary | 08-02 | Shown only, because these reports use Metadata: see the SQL and MDX example reports in the [user guide](user-guide.md#data-sources) |

### Parameters

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| List from a query | Encounter Summary | 01-13 | Works |
| Plain: text box | Patient Sheet | 03-01 | Works |
| Plain: date picker | Patient Sheet | 02-05, 03-02 | Works: since #95 (CWBA-440) |
| Plain: multi-line text | Patient Sheet | 03-02 | Works |
| Drop-down | Encounter Summary | 01-14 | Works |
| Radio buttons | Lab Results Review | 02-06 | Works |
| Single/multi list | Lab Results Review | 02-04, 02-06 | Works |
| Check boxes | Lab Results Review | 02-06 | Works |
| Toggle buttons | MRR Review, Customer Health | 04-10, 06-07 | Works |
| Cascading lists | Lab Results Review | 02-03, 02-07 | Works |
| Mandatory, hidden, several values | Patient Sheet, Lab Results Review | 03-02, 02-04 | Works |
| Default value and default formula | Patient Sheet | 03-02 | Works |
| Post-processing formula | Patient Sheet | 03-01 | Works |
| Data format and time zone | Lab Results Review | 02-05 | Works |
| Order and delete | Patient Sheet | 03-02 | Works |
| Preview of the questions | Encounter Summary | 01-14, 02-06 | Works |

### Groups, totals and functions

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Add, nest, name and reorder groups; their fields | Encounter Summary | 01-15 | Works |
| Header and footer options: repeat, sticky, page breaks, keep together | Encounter Summary | 01-15, 01-42 | Works |
| Totals by right-click, for a group or the report | Encounter Summary | 01-31, 01-32 | Works |
| Total kinds: sum, count, average, minimum, maximum, percent, running | Encounter Summary, Lab Results Review | 01-32 | Works: sum and average used; the others are in the same list |
| Function editor: add, edit, reorder, delete | Encounter Summary | 01-26 | Works: since #98 (CWBA-425, CWBA-429) |
| Open Formula | Encounter Summary | 01-26 | Works: an unknown function is refused since #97 (CWBA-435) |
| Open Formula (Advanced) | MRR Review | 04-01 | Works |
| Sum Quotient | Encounter Summary | 01-27 | Works |
| Row Banding | Encounter Summary | 01-28 | Works |
| Hide Repeating | Lab Results Review | 02-10 | Works |
| Page of Pages | Encounter Summary | 01-34 | Works |
| Other function types (lookups, message formats, export type...) |  | none | Not shown yet: they are in the same list, but weren't tried one by one |
| Script functions (BSH, BSF) |  | none | Not possible: refused on purpose, because they run code on the server |

### Elements

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Label | Encounter Summary | 01-20, 01-21 | Works |
| Text field | Encounter Summary | 01-23 | Works |
| Number field | Encounter Summary | 01-25 | Works |
| Date field | Encounter Summary | 01-33 | Works |
| Message field | Encounter Summary | 01-22 | Works |
| Image: embedded | Patient Sheet | 03-04 | Works |
| Image: linked to a web address | Patient Sheet | 03-03 | Works: the dialog and its check; no linked image is in a report, to keep the reports self-contained |
| Image field |  | none | Not possible: the sample models have no column with pictures or picture addresses |
| Rectangle, ellipse, horizontal and vertical line | Patient Sheet | 03-07 | Works |
| Band | Patient Sheet | 03-06 | Works |
| Barcode | Patient Sheet | 03-05 | Works |
| Bar sparkline | MRR Review | 04-07 | Works |
| Line sparkline | MRR Review | 04-08 | Works |
| Pie sparkline | MRR Review | 04-09 | Works |
| Survey scale, with a range | Support Tickets, Customer Health | 05-01, 06-03 | Works |
| Chart: add | MRR Review | 04-02 | Works |
| Chart: data for one or two plots | MRR Review | 04-03 | Works |
| Chart: look and colours | MRR Review | 04-04 | Works: boxes show the real default since #103 (CWBA-441) |
| Chart: several series, stacked | MRR Review | 04-05 | Works |
| Chart types: area, bar, bar line, line, pie, ring, multi pie, radar | Chart Gallery | 07-02 | Works |
| Chart types: waterfall, thermometer, bubble, scatter plot, XY line, extended XY line, XY bar, XY area, XY area line | Chart Gallery | 07-01, 07-03 | Works |
| Click or drag from the palette | Encounter Summary | 01-20 | Works |
| Drag a field onto a band | Encounter Summary | 01-23 | Works: with the model's names since #102 (CWBA-432) |

### Properties, formats and formulas

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Style: position, size, font, colours, borders, padding | Encounter Summary, Patient Sheet | 01-19, 01-30, 03-06 | Works |
| Attributes | Encounter Summary | 01-21 | Works |
| Find a property, Expert | Patient Sheet | 03-30 | Works |
| Inherited values | Encounter Summary | 01-36 | Works |
| Edit several elements at once | Encounter Summary | 01-43 | Works |
| Number, date and message formats, with samples | Encounter Summary | 01-25, 01-33, 01-22 | Works |
| Text for empty values | Encounter Summary | 01-25 | Works |
| Formula on a property: check, evaluate, remove | Lab Results Review | 02-11, 02-13, 02-16-remove | Works |
| Formulas tab | Lab Results Review | 02-12 | Works |
| Show or hide by formula | Lab Results Review | 02-19 | Works |
| Conditional formatting: value | Lab Results Review | 02-15 | Works: applied rules are shown again since #104 (CWBA-431) |
| Conditional formatting: top/bottom, colour scale | Lab Results Review | 02-14 | Works |
| Conditional formatting: arrows | Customer Health, Lab Results Review | 06-02, 02-16-remove | Works, but they print as ^ > v in a PDF (its standard fonts have no arrows). Removing the rule removes them since #104 (CWBA-431) |
| System values (locale, server, user...) | Encounter Summary | 01-34 | Works |
| Dynamic height | Patient Sheet | 03-08 | Works |

### Canvas and editing

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Bands: select, height, drag the edge, fold | Encounter Summary, Patient Sheet | 01-19, 03-29, 03-28 | Works: since #102 (CWBA-432) |
| Page header and footer, report header and footer, details header, No Data, watermark | Encounter Summary, Lab Results Review | 01-34, 01-35, 01-42, 02-16-no | Works |
| Zoom, rulers and units, grid | Patient Sheet | 03-10, 03-11 | Works |
| Guide lines | Patient Sheet | 03-12 | Works |
| Snapping and alignment hints | Patient Sheet | 03-18 | Works |
| Overlap highlight | Patient Sheet | 03-10 | Works |
| Select by frame or Shift-click | Patient Sheet, Encounter Summary | 03-13, 01-43 | Works |
| Move, resize, arrow keys | Patient Sheet | 03-18, 03-19 | Works |
| Align, distribute, same size | Patient Sheet | 03-14, 03-15, 03-16, 03-17 | Works |
| Bring to front, send to back | Patient Sheet | 03-14, 03-27 | Works |
| Morph into another element | Encounter Summary | 01-29 | Works |
| Copy, cut, paste, duplicate, delete | Patient Sheet | 03-21, 03-24 | Works |
| Paste format | Patient Sheet | 03-22 | Works |
| Undo and redo | Patient Sheet | 03-23 | Works |
| Structure tree: select, menu, drag | Patient Sheet | 03-25, 03-27 | Works |
| Hide in the designer | Patient Sheet | 03-26 | Works |

### Page, preview and output

| Feature | Report | Screenshots | Result |
|---|---|---|---|
| Report properties: title, author... | Encounter Summary | 01-16 | Works |
| Preferred output and encodings | Encounter Summary | 01-17 | Works |
| Paper, orientation, margins, units | Encounter Summary, Lab Results Review | 01-18 | Works |
| Preview in split and full view, pages, zoom, run again | Encounter Summary | 01-37, 01-38, 01-39 | Works |
| Parameters beside the preview | Encounter Summary | 01-40 | Works |
| Messages in the preview: barcode values | Patient Sheet | 08-05 | Works |
| Messages in the preview: row limit, time limit |  | none | Not shown yet: no report here reaches the limits |
| Export: PDF | all | 01-41 | Works |
| Export: Excel XLSX | all | 01-41 | Works |
| Export: Excel XLS | Encounter Summary | 01-41 | Works |
| Export: CSV, plain text, XML | Encounter Summary | 01-41 | Works |
| Export: HTML and rich text (RTF) | Encounter Summary | 01-41 | Problem: rich text leaves out charts, barcodes and PNG images; HTML has them since #96 (CWBA-442) |
| Link to another report with parameters (drill-down) | Customer Health | 06-04, 06-05, 06-08 | Works |
| Link to a web address | Customer Health | 06-06 | Works |
| Link worked out by a formula |  | none | Not shown yet: the choice is in the same dialog |
| Open, edit and view from the console | Encounter Summary | 09-04, 09-06 | Works |
| Schedule | Encounter Summary | 09-05 | Works: the form opens with the report's parameters; no schedule was created or run |

### Added since these screenshots

These were not in the designer on 2026-12-16 and are now. The [user guide](user-guide.md) describes each one.

| Feature | Where in the user guide |
|---|---|
| Add a sub-report, pass values to it and back | [Sub-reports](user-guide.md#sub-reports) |
| Crosstabs, and the look of their headers and cells | [Crosstabs](user-guide.md#crosstabs) |
| Templates, Save as template, and the report wizard | [Templates and the wizard](user-guide.md#templates-and-the-report-wizard) |
| Chart properties worked out by a formula | [Charts](user-guide.md#charts) |
| Table of contents and index | [Tables of contents and indexes](user-guide.md#tables-of-contents-and-indexes) |
| Styles and style files, texts in other languages, report files | [Styles](user-guide.md#styles), [Texts in other languages](user-guide.md#texts-in-other-languages), [Report files](user-guide.md#report-files) |
| The Checks tab | [Checking a report](user-guide.md#checking-a-report) |
| Quick and Designer modes over one file | [Quick reports](user-guide.md#quick-reports) |
| The AI assistant: drafts, formulas, parameters, SQL, Quick calculated columns, scheduled summaries | [The AI assistant](#the-ai-assistant) in this guide; [The report assistant](user-guide.md#the-report-assistant) |

## Problems found while building, now fixed

Each was filed in Jira while these reports were built, and each is fixed in current builds of the plugin (the numbers
are pull requests of pentaho-studio-reporting, and one of pentaho-platform).

| Issue | What happened | Fixed in |
|---|---|---|
| CWBA-428 | Switching to another report's tab, or closing a tab, dropped unsaved changes without asking | #93 |
| CWBA-425, CWBA-429 | After adding functions and saving, the next save or preview was refused, the canvas could go blank, and new functions were missing from the field list | #98 |
| CWBA-426 | A parameter on a **date** filter was ignored, and a filter whose parameter had no default was left out | #94 |
| CWBA-440 | A date parameter was used one day early in the designer's preview and exports, when the server is west of UTC | #95 |
| CWBA-442 | HTML exports left out every chart, image, barcode and sparkline, without a message | #96 |
| CWBA-435 | A function with a formula function that doesn't exist (such as ROUND) was saved, and then every preview failed without a reason | #97 |
| CWBA-437 | Averages of whole numbers in the sample models were cut off (9.9 showed as 9.0) | pentaho-platform #160 |
| CWBA-430 | "Ask for this value when the report is viewed" in the filter dialog did nothing | #101 |
| CWBA-431 | Conditional formatting didn't show the rules a field has, and old arrows stayed | #104 |
| CWBA-441 | Chart tick boxes were empty for options that are on by default | #103 |
| CWBA-432, CWBA-454 | Fields showed technical names, and band colours weren't drawn on the canvas | #102 and later |
| CWBA-455 | A reopened report showed the default values of a parameter with several values on one line, and changing that line joined them into one wrong value | #105 |

### Repairing a report with joined default values (CWBA-455)

A report can have wrong default values if someone reopened it in a build from before the fix and changed the default
of a parameter with several values. Opening or saving it without touching that field did no harm. The seven reports
of this guide and the Steel Wheels samples are fine.

1. Open the report and choose **Edit** beside Parameters.
2. Look at the default values of each parameter with several values. A damaged one shows several old values, with
   commas between them, on one line. The viewer then says that the value isn't one of the choices.
3. Compare the line with the list's choices, because a real value can contain a comma too, such as "Glucose, fasting".
4. Type the values again, one per line, then apply and save. The fix doesn't repair them by itself.

In the report file itself, look in `datadefinition.xml` at the `default-value` of parameters whose type starts with
`[L`. A run of three quotes (`&quot;&quot;&quot;`) is a strong sign.

## Good to know

- A rich text (RTF) export leaves out charts, barcodes and PNG images. The cause is in the reporting engine. The
  Export menu says so.
- The conditional formatting dialog can't show a top/bottom rule that works per group, or a formula written by hand.
  It says so, keeps the formula, and a new rule for the same style replaces it.
- The preview is a web page. A watermark doesn't show there, but it prints in the PDF.
- Conditional formatting arrows print as ^, > and v in a PDF, because its standard fonts have no arrows.
- A field made by an Open Formula arrives as a text field. Morph it into a number field to give it a number format.
