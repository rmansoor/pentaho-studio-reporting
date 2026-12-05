# CWBA-86 spike: importing Interactive Reporting (.prpti) reports into Studio (.xtable)

**Recommendation: GO**, as a Phase 5 "Migration" story (after Phases 2–4, which supply the features PIR reports need).
Estimate: **5 pts** import (server endpoint + batch + per-file report) **+ 2 pts** filters on aggregated values
(HAVING) **+ 1 pt** field placeholders in the title band.

## How it was measured

1. **Feature map**: every field of PIR's own report model (`com.pentaho.iadhoc.model.ThinSpecification` and its parts,
   in `pentaho-platform-plugin-interactive-reporting`) classified against Studio's report spec.
2. **Corpus**: all distinct `.prpti` files available locally (4: the Steel Wheels samples *Vendor Sales Report* and
   *Product Line Sales*, PIR's test fixtures *small_prpti* and *params*), converted by the prototype
   (`scripts/pir/convert.py`), saved and rendered by Studio on 11.1; each **original** rendered by Report Designer
   11.0 (XMI embedded as Studio's .prpt export does); outputs compared cell by cell (`scripts/pir/compare.py`).

A `.prpti` is an ordinary report bundle: a wizard specification (columns, groups, formats), a PMD data source with
the MQL query (selections, aggregations, constraints with `[param:x]`, orders), parameter definitions and the
layout. Everything Studio needs is in it; nothing depends on the PIR plugin being installed.

## Feature map (PIR model → Studio)

| PIR feature | Studio | |
|---|---|---|
| Data model (domain / model id; ids vary: `steel-wheels`, `steel-wheels/metadata.xmi`, empty) | `domain`, `model` (matched by model id on the server) | ✅ |
| Detail fields: field, display name | columns: `column`, `caption` | ✅ |
| Field aggregation (MQL selection) | `aggregation` | ✅ |
| Summary function (Item Sum / Avg / Count / Count distinct / Min / Max) | `summary` | ✅ |
| Data format: number / currency / percent masks | `format` (category, decimals) | ✅ |
| Data format: date masks (`MM-dd-yyyy` …) | `format.date` iso / short / long | ◐ nearest style |
| Width, alignment, bold, italic, font colour, background | `width`, `style` | ✅ |
| Underline, strikethrough, font face | — (template font) | ✗ cosmetic |
| Only show changing values | `hideRepeated` (CWBA-97) | ✅ |
| Null string | empty cell | ◐ |
| Groups: field, display name, sort | `groups` | ✅ |
| Group totals label | `footerLabel` (CWBA-97) | ✅ |
| Group header label override / header & footer formats | caption; template styling | ◐ |
| Per-group summary formats | column format | ◐ |
| Field and group sorts | `sort` | ✅ |
| Filters: 14 operators (=, ≠, >, ≥, <, ≤, exactly matches, contains, does not contain, begins / ends with, is null, is not null, in) + Excludes (`NOT(IN)`, `NOT(EQUALS)`) | `filters` (all have a Studio operator) | ✅ |
| Filters on an **aggregated value** (`[col.AVERAGE] >= x`) | — | ✗ needs filter aggregation (MQL already supports it) |
| Parameters → prompts: label, multi-select, mandatory, date type, defaults | `prompt` (label, multi, `validation.required`, date control) (CWBA-103) | ✅ |
| Parameter render types (dropdown, list, radio, checkbox, toggle, text, date) | prompt `control` (CWBA-103) | ✅ |
| Distinct rows, query limit, query timeout | `options.distinct`, `rowLimit` | ✅ |
| Page format, orientation, margins | `options.page` (CWBA-93) | ✅ |
| Report title, report footer, page header / footer labels | bands (CWBA-94) | ◐ free text vs tokens |
| Title with field placeholders (`$(Product Line)`) | plain title | ✗ small addition |
| Templates (PIR's template set) | 4 Studio templates | ◐ look approximated |
| Calculated fields (PIR expressions, OpenFormula) | calculated columns (CWBA-96, same libformula) | ◐ map formula + refs |
| Watermark | — | ✗ (not seen in the corpus) |
| Sticky header | column header on every page | ✅ |

**Score**: of 30 PIR features, **19 map cleanly (63%)**, **8 map with an approximation (27%)** — 90% in total —
and **3 do not map** (aggregate filters, title placeholders, watermark), plus cosmetic underline / font face.
The two that change data or text (aggregate filters, title placeholders) are small, well-defined additions.

## Corpus results

| Report | Converted | Data vs. the original (Report Designer 11.0) | Not mapped |
|---|---|---|---|
| small_prpti (inventory list) | ✅ | 99.5% of cells identical; every number | — (template look) |
| Product Line Sales (group, IN prompt, count distinct) | ✅ | every number identical; labels differ ("Total" vs "Trains total"; column headers) | title placeholder |
| Vendor Sales Report (2 groups, 2 prompts) | ✅ | every number identical; labels differ (PIR page header date / page) | title placeholder |
| params (BEGINSWITH, ≥ number and date, IN prompts) | ✅ | **inconclusive**: Report Designer ignores the original's own State filter (its multi-select default is stored as one string `"BC,CA,CT"`); Studio applies the saved values | filter on AVERAGE of customer number |

All four convert, save and render; three reproduce every number of the original. The corpus is small — the main
risk — so the import should report per file what was mapped, approximated and left out, and be validated on real
customer exports before PIR is retired.

## Proposed story (Phase 5 — Migration)

- `POST /studio-reporting/api/import/prpti {path | folder}` → `.xtable` next to each `.prpti` (never overwriting),
  plus a per-file report (mapped / approximated / not mapped) shown in the UI and downloadable.
- Java port of `scripts/pir/convert.py`; reuse the platform's MQL `FormulaParser` (pentaho-mql-editor) for
  conditions rather than regexes.
- Studio additions: filters on aggregated values (HAVING), field placeholders in the title band.
- Acceptance: the Steel Wheels PIR samples import with identical data; a folder import reports every file.
