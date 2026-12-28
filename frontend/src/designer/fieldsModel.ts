/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerElement, ElementTypeInfo, ReportField } from './designerApi';
import { CORE, paletteElement } from './paletteModel';
import type { Op } from './ops';

/**
 * The field selector (RD-1.9, CWBA-238): dragging a field onto a band makes the matching field element, as Report
 * Designer's field drop does: a number column a number field, a date a date field, anything else a text field, with
 * the palette's defaults (RD-1.3) and the field's name. Dropped on the details band, a header label with the field's
 * label (or name) goes into the details header above it.
 */
export const FIELD_MIME = 'application/x-pentaho-field';

const NUMBERS = new Set(['java.lang.Number', 'java.lang.Integer', 'java.lang.Long', 'java.lang.Short', 'java.lang.Byte', 'java.lang.Double',
  'java.lang.Float', 'java.math.BigDecimal', 'java.math.BigInteger', 'java.util.concurrent.atomic.AtomicInteger', 'java.util.concurrent.atomic.AtomicLong']);
const DATES = new Set(['java.util.Date', 'java.sql.Date', 'java.sql.Timestamp', 'java.sql.Time', 'java.time.LocalDate', 'java.time.LocalDateTime',
  'java.time.LocalTime', 'java.time.Instant', 'java.time.OffsetDateTime', 'java.time.ZonedDateTime']);

export function elementTypeFor(javaType: string): 'number-field' | 'date-field' | 'text-field' {
  return NUMBERS.has(javaType) ? 'number-field' : DATES.has(javaType) ? 'date-field' : 'text-field';
}

/** The details header that shows the column titles for a details band (its sibling in the group body). */
export function detailsHeaderFor(report: DesignerElement, itemband: DesignerElement): DesignerElement | null {
  const walk = (e: DesignerElement): DesignerElement | null | undefined => {
    const kids = e.children ?? [];
    if (kids.some((c) => c.id === itemband.id)) return kids.find((c) => c.type === 'details-header') ?? null;
    for (const c of [...kids, ...(e.subreports ?? [])]) {
      const r = walk(c);
      if (r !== undefined) return r;
    }
    return undefined;
  };
  return walk(report) ?? null;
}

/** The operations for a field dropped on a band at a point (points), and the new field element's id. */
export function fieldDropOps(field: ReportField, doc: DesignerDocument, band: DesignerElement, at: { x: number; y: number }, types: ElementTypeInfo[]): { ops: Op[]; id: string } | null {
  const type = types.find((t) => t.name === elementTypeFor(field.type));
  if (!type) return null;
  const el = paletteElement(type, at);
  (el.attributes[CORE] ??= {}).field = field.name;
  const ops: Op[] = [{ kind: 'insert', parent: band.id, index: band.children?.length ?? 0, element: el }];
  const header = band.type === 'itemband' ? detailsHeaderFor(doc.report, band) : null;
  const labelType = types.find((t) => t.name === 'label');
  if (header && labelType && !header.readOnly) {
    const label = paletteElement(labelType, { x: at.x, y: 0 }, field.label ?? field.name);
    ops.push({ kind: 'insert', parent: header.id, index: header.children?.length ?? 0, element: label });
  }
  return { ops, id: el.id };
}
