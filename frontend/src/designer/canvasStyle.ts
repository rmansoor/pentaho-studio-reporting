/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { CSSProperties } from 'react';
import type { MetaModel } from '@studio/common/lib/types';
import type { DataSource, DesignerElement, DocValue, ReportField } from './designerApi';

/**
 * How the band canvas draws an element (RD-1.2): its own styles over the ones it inherits from its bands and the
 * report (font, size, weight, colour), as Report Designer's design view does, and what it shows in design mode
 * (a label's text, a field's name, a message's pattern), never data.
 */

export const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
/** The engine's wizard attributes (a label that names a field's metadata, CWBA-518/1413). */
export const WIZARD = 'http://reporting.pentaho.org/namespaces/engine/attributes/wizard';
/** The engine's inheritable text styles the canvas follows. */
export const INHERITED = ['font', 'font-size', 'font-bold', 'font-italic', 'font-underline', 'font-strikethrough', 'paint', 'alignment', 'vertical-alignment'];

export type StyleMap = Record<string, string>;

const str = (v: DocValue | undefined) => (typeof v === 'string' ? v : undefined);

/** Styles an element passes to its children: what it inherited, with its own inheritable styles on top. */
export function inherit(parent: StyleMap, el: DesignerElement): StyleMap {
  const out = { ...parent };
  for (const k of INHERITED) {
    const v = str(el.styles[k]);
    if (v !== undefined) out[k] = v;
  }
  return out;
}

/**
 * RD-10.1: the element with the styles the stylesheet's rules give it under its own (the engine puts a rule's value over
 * what the bands pass down, and the element's own over both).
 */
export function withRules(el: DesignerElement, ruled: Record<string, Record<string, { value: DocValue }>> | undefined): DesignerElement {
  const got = ruled?.[el.id];
  if (!got) return el;
  const styles: Record<string, DocValue> = {};
  for (const [k, v] of Object.entries(got)) if (typeof v.value === 'string') styles[k] = v.value;
  return { ...el, styles: { ...styles, ...el.styles } };
}

/** The engine's colour strings are #rrggbb or a name; anything else is left to the browser. */
const color = (v: string | undefined) => v;

/** The font the engine uses where no element, band or report sets one (ElementDefaultStyleSheet). */
export const ENGINE_FONT = 'Serif';

/** CSS for an element at a zoom, from its own styles and what it inherits. */
export function cssFor(el: DesignerElement, inherited: StyleMap, scale: number): CSSProperties {
  const own = (k: string) => str(el.styles[k]);
  const s = (k: string) => own(k) ?? inherited[k];
  const size = Number(s('font-size') ?? 10);
  const css: CSSProperties = {
    // CWBA-824: with no font set anywhere, the engine prints its default (ElementDefaultStyleSheet: Serif, 10 pt)
    fontFamily: fontFamily(s('font') ?? ENGINE_FONT),
    fontSize: `${(Number.isFinite(size) ? size : 10) * scale}px`,
    fontWeight: s('font-bold') === 'true' ? 700 : 400,
    fontStyle: s('font-italic') === 'true' ? 'italic' : 'normal',
    textDecoration: [s('font-underline') === 'true' && 'underline', s('font-strikethrough') === 'true' && 'line-through'].filter(Boolean).join(' ') || undefined,
    color: color(s('paint')) ?? '#000000',
    textAlign: (({ left: 'left', center: 'center', right: 'right', justify: 'justify' }) as Record<string, CSSProperties['textAlign']>)[s('alignment') ?? 'left'] ?? 'left',
    lineHeight: 1.15,
  };
  const bg = own('background-color');
  if (bg) css.backgroundColor = bg;
  for (const side of ['top', 'right', 'bottom', 'left'] as const) {
    const w = Number(own(`border-${side}-width`) ?? 0);
    if (w > 0 && own(`border-${side}-style`) !== 'none') {
      const cap = side[0].toUpperCase() + side.slice(1);
      (css as Record<string, unknown>)[`border${cap}`] = `${Math.max(1, w * scale)}px ${borderStyle(own(`border-${side}-style`))} ${own(`border-${side}-color`) ?? '#000000'}`;
    }
    const p = Number(own(`padding-${side}`) ?? 0);
    if (p > 0) (css as Record<string, unknown>)[`padding${side[0].toUpperCase() + side.slice(1)}`] = `${p * scale}px`;
  }
  if (own('visible') === 'false') css.opacity = 0.35;
  return css;
}

function borderStyle(v: string | undefined): string {
  return ({ dashed: 'dashed', dotted: 'dotted', double: 'double' } as Record<string, string>)[v ?? ''] ?? 'solid';
}

/** Java logical fonts as their usual browser stacks. */
export function fontFamily(f: string): string {
  const map: Record<string, string> = { SansSerif: 'Arial, Helvetica, sans-serif', Serif: '"Times New Roman", Times, serif', Monospaced: '"Courier New", Courier, monospace', Dialog: 'Arial, sans-serif' };
  return map[f] ?? `"${f}", Arial, sans-serif`;
}

/** RD-8.1: a chart's type from its expression: PieChartExpression is "Pie chart", XYLineChartExpression "XY Line chart". */
export function chartLabel(el: DesignerElement): string {
  const cls = (el.attributeExpressions[CORE]?.value as { class?: string } | undefined)?.class ?? '';
  const type = cls.slice(cls.lastIndexOf('.') + 1).replace(/ChartExpressions?$/, '').replace(/([a-z])([A-Z])|([A-Z])([A-Z][a-z])/g, '$1$3 $2$4').trim();
  return type ? `${type} chart` : 'chart';
}

const drawn = (el: DesignerElement, what: string, from: string | undefined) => {
  const value = el.attributeExpressions[CORE]?.value ? 'formula' : from;
  return value ? `${what}: ${value}` : what;
};

/** CWBA-454: element types that show a field: on the canvas, its name from the field list, with its id in the tooltip. */
export const FIELD_TYPES = new Set(['text-field', 'number-field', 'date-field', 'resource-field', 'content-field']);

/** Field ids to their names, for those the field list names (a name that is only the id again isn't one). */
export function fieldLabels(fields: ReportField[] | undefined): ReadonlyMap<string, string> {
  const out = new Map<string, string>();
  for (const f of fields ?? []) if (f.label && f.label.trim() && f.label !== f.name) out.set(f.name, f.label);
  return out;
}

/**
 * The models a report's Metadata queries read ({domain, model}), from the query builder's form or the MQL itself, so
 * the canvas can name their fields without running a query (CWBA-785 R2).
 */
export function mqlModels(sources: DataSource[] | undefined): { domain: string; model: string }[] {
  const out = new Map<string, { domain: string; model: string }>();
  for (const s of sources ?? []) {
    if (!s.mql) continue;
    for (const b of Object.values(s.mql.builder ?? {})) if (b?.model) out.set(`${s.mql.domain}/${b.model}`, { domain: s.mql.domain, model: b.model });
    for (const text of Object.values(s.mql.texts ?? {})) {
      const m = /<model_id>\s*([^<\s]+)\s*<\/model_id>/.exec(text ?? '');
      const d = /<domain_id>\s*([^<]+?)\s*<\/domain_id>/.exec(text ?? '')?.[1] ?? s.mql.domain;
      if (m && d) out.set(`${d}/${m[1]}`, { domain: d, model: m[1] });
    }
  }
  return [...out.values()];
}

/** Column ids to their names in the models (a column whose name is its id adds nothing). */
export function modelLabels(models: (MetaModel | undefined)[]): Map<string, string> {
  const out = new Map<string, string>();
  for (const m of models) for (const c of m?.categories ?? []) for (const col of c.columns) if (col.name && col.name !== col.id) out.set(col.id, col.name);
  return out;
}

/** The field an element shows, or undefined. */
export function fieldOf(el: DesignerElement): string | undefined {
  return FIELD_TYPES.has(el.type) ? str(el.attributes[CORE]?.field) : undefined;
}

/**
 * What an element shows in design mode. A field shows its name ("Total Charges") when `names` knows one (the field
 * list's labels, CWBA-454), else its id, as before.
 */
export function designText(el: DesignerElement, names?: ReadonlyMap<string, string>): string {
  const core = el.attributes[CORE] ?? {};
  const field = str(core.field);
  switch (el.type) {
    case 'label': {
      // CWBA-1413: a heading that follows the model shows the field's name in the reader's language, as when it runs
      const followed = modelHeading(el);
      if (followed && names?.has(followed)) return names.get(followed)!;
      return str(core.value) ?? '';
    }
    case 'resource-label':
      return str(core.value) ?? str(core['resource-identifier']) ?? '';
    case 'text-field':
    case 'number-field':
    case 'date-field':
    case 'resource-field':
    case 'content-field':
      return field === undefined ? '(no field)' : names?.get(field) ?? field;
    case 'message':
      // "$(BC_PRODUCTS_PRODUCTLINE)" reads as "$(Product Line)"; the message itself is unchanged (CWBA-785 R2)
      return (str(core.value) ?? '').replace(/\$\(([^)]+)\)/g, (all, id: string) => (names?.has(id) ? `$(${names.get(id)})` : all));
    case 'resource-message':
      return str(core.value) ?? '';
    case 'content':
      return 'image';
    case 'legacy-chart':
      return chartLabel(el);
    // RD-8.3: what it is, and where its value comes from
    case 'simple-barcodes':
      return drawn(el, 'barcode', field ?? str(core.value));
    case 'bar-sparkline':
    case 'line-sparkline':
    case 'pie-sparkline':
    case 'survey-scale':
      return drawn(el, el.type.replace('-', ' '), field);
    default:
      return field ?? str(core.value) ?? '';
  }
}

/**
 * The field whose name from the model a label shows when the report runs (the engine's metadata attributes, which
 * Quick sets on headings that follow the model), or undefined.
 */
export function modelHeading(el: DesignerElement): string | undefined {
  const wizard = el.attributes[WIZARD];
  // booleans come as the engine writes them: "true"
  return wizard?.['allow-metadata-attributes'] === 'true' ? str(wizard['label-for']) : undefined;
}

/** Shapes drawn without text. */
export const SHAPES = new Set(['rectangle', 'ellipse', 'horizontal-line', 'vertical-line', 'band']);

/** The page's printable width in points (from its page definition), or Letter with 1-inch margins. */
export function pageWidth(report: DesignerElement): number {
  const pd = report.attributes[CORE]?.['page-definition'];
  const pages = typeof pd === 'object' && pd && '$page' in pd ? (pd.$page as { pages?: { imageableWidth?: number }[] }).pages : undefined;
  const w = pages?.[0]?.imageableWidth;
  return typeof w === 'number' && w > 0 ? w : 468;
}
