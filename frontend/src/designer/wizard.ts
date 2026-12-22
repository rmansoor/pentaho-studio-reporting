import type { ReportField } from './designerApi';

/**
 * The report wizard (RD-12.2, CWBA-272): Report Designer's steps on a saved report. Look (a template, or the
 * report's own), data (one of the report's queries), layout (groups, then the detail fields, in order) and format
 * (labels, formats, totals, alignment, widths). The server makes the report as Report Designer's wizard does
 * (ReportWizard) and saves it.
 */
export type WizardStep = 'look' | 'data' | 'layout' | 'format';
export const STEPS: { id: WizardStep; label: string }[] = [
  { id: 'look', label: 'Look' }, { id: 'data', label: 'Data' }, { id: 'layout', label: 'Layout' }, { id: 'format', label: 'Format' },
];

export interface WizardGroup {
  field: string;
  label?: string;
  totalsLabel?: string;
}

export type Alignment = 'left' | 'center' | 'right' | 'justify';

export interface WizardField {
  field: string;
  label?: string;
  format?: string;
  /** An aggregation function's class, from the server's list. */
  aggregation?: string;
  alignment?: Alignment;
  /** Percent of the page width; missing for automatic. */
  width?: number;
  onlyChanging?: boolean;
  nullText?: string;
}

export interface WizardAnswers {
  /** A template id from the template list; missing to keep the report's look. */
  template?: string;
  query: string;
  groups: WizardGroup[];
  fields: WizardField[];
}

export interface WizardOptions {
  aggregations: { class: string; label: string }[];
}

/** The fields the layout can place: the query's own columns. */
export const placeable = (fields: ReportField[]) => fields.filter((f) => f.source === 'table');

const NUMBER = /^java\.(lang\.(Integer|Long|Short|Byte|Double|Float|Number)|math\.(BigDecimal|BigInteger))$/;
const DATE = /^java\.(util\.Date|sql\.(Date|Timestamp|Time))$/;

/** Formats a field's type can take, as suggestions (Report Designer offers the same kinds of patterns). */
export function formatsFor(type: string | undefined): string[] {
  if (type && NUMBER.test(type)) return ['#,##0', '#,##0.00', '0.00', '0%', '0.0%', '$#,##0.00'];
  if (type && DATE.test(type)) return ['yyyy-MM-dd', 'dd/MM/yyyy', 'MM/dd/yyyy', 'd MMM yyyy', 'MMMM yyyy', 'yyyy-MM-dd HH:mm'];
  return [];
}

export const isNumber = (type: string | undefined) => !!type && NUMBER.test(type);

/** The list with an item moved one place up (-1) or down (1). */
export function moved<T>(list: T[], i: number, by: -1 | 1): T[] {
  const j = i + by;
  if (j < 0 || j >= list.length) return list;
  const next = [...list];
  [next[i], next[j]] = [next[j], next[i]];
  return next;
}

/** Fields not placed yet, in the query's order. */
export function unplaced(fields: ReportField[], a: Pick<WizardAnswers, 'groups' | 'fields'>): ReportField[] {
  const used = new Set([...a.groups.map((g) => g.field), ...a.fields.map((f) => f.field)]);
  return placeable(fields).filter((f) => !used.has(f.name));
}

/** Why the wizard can't go past a step yet, or null. */
export function blocked(step: WizardStep, a: WizardAnswers, fields: ReportField[] | undefined): string | null {
  if (step === 'data' && !a.query) return 'Choose the query the report shows';
  if (step === 'layout' && !a.fields.length) return 'Add at least one field to the details';
  if (step === 'layout' && fields) {
    const names = new Set(placeable(fields).map((f) => f.name));
    const gone = [...a.groups, ...a.fields].find((x) => !names.has(x.field));
    if (gone) return `The query has no field ${gone.field} any more`;
  }
  if (step === 'format') {
    const bad = a.fields.find((f) => f.width !== undefined && !(f.width > 0 && f.width <= 100));
    if (bad) return `The width of ${bad.field} is a percentage from 1 to 100`;
  }
  return null;
}

/** The answers as the server takes them: empty texts left out. */
export function request(a: WizardAnswers): WizardAnswers {
  const clean = <T extends object>(o: T): T => Object.fromEntries(Object.entries(o).filter(([, v]) => v !== '' && v !== undefined && v !== false)) as T;
  return { ...(a.template ? { template: a.template } : {}), query: a.query, groups: a.groups.map(clean), fields: a.fields.map(clean) };
}
