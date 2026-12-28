/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerElement } from './designerApi';
import type { Op } from './ops';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * The report's own settings (RD-2.6, CWBA-244): its properties (title, author, description, subject, keywords), its
 * HTML and CSV encodings, its preferred output and the page setup, as Report Designer's Report Properties and Page
 * Setup dialogs keep them. The bounds and lists are the server's (ReportSettings), which checks them again.
 */

export const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

export interface ReportProperties {
  title?: string;
  author?: string;
  description?: string;
  subject?: string;
  keywords?: string;
  htmlEncoding?: string;
  csvEncoding?: string;
}

export const PROPERTY_KEYS = ['title', 'author', 'description', 'subject', 'keywords', 'htmlEncoding', 'csvEncoding'] as const;
export type PropertyKey = (typeof PROPERTY_KEYS)[number];

export const MAX_SHORT = 500;
export const MAX_LONG = 10_000;
export const ENCODINGS = ['UTF-8', 'UTF-16', 'ISO-8859-1', 'ISO-8859-15', 'windows-1250', 'windows-1251', 'windows-1252', 'US-ASCII', 'Shift_JIS', 'EUC-JP', 'GB2312', 'GBK', 'Big5', 'EUC-KR'];

/** Output types Report Designer offers for a report's preferred output (the engine's export types). */
export const OUTPUT_TYPES: [string, string][] = [
  ['', '(Ask when run)'],
  ['pageable/pdf', 'PDF'],
  ['table/html;page-mode=page', 'HTML (paged)'],
  ['table/html;page-mode=stream', 'HTML (single page)'],
  ['table/excel;page-mode=flow', 'Excel (xls)'],
  ['table/xlsx;page-mode=flow', 'Excel (xlsx)'],
  ['table/csv;page-mode=stream', 'CSV'],
  ['table/rtf;page-mode=flow', 'Rich text (rtf)'],
  ['pageable/text', 'Text'],
];

/** Page bounds in points (the server's): 1 to 200 inches a side; at least half an inch to print on. */
export const MIN_SIDE = 72;
export const MAX_SIDE = 14_400;
export const MIN_AREA = 36;

export type Orientation = 'portrait' | 'landscape' | 'reverse-landscape';
export interface PageSetup {
  width: number;
  height: number;
  top: number;
  left: number;
  bottom: number;
  right: number;
  orientation: Orientation;
}
export type Unit = 'pt' | 'in' | 'mm';
export const PER_POINT: Record<Unit, number> = { pt: 1, in: 1 / 72, mm: 25.4 / 72 };

/** Paper sizes in points, portrait. */
export const PAPERS: { name: string; width: number; height: number }[] = [
  { name: 'Letter', width: 612, height: 792 },
  { name: 'Legal', width: 612, height: 1008 },
  { name: 'Tabloid', width: 792, height: 1224 },
  { name: 'Executive', width: 522, height: 756 },
  { name: 'A3', width: 842, height: 1191 },
  { name: 'A4', width: 595, height: 842 },
  { name: 'A5', width: 420, height: 595 },
  { name: 'B5', width: 499, height: 709 },
];

export function paperName(p: { width: number; height: number }): string {
  return PAPERS.find((x) => Math.abs(x.width - p.width) < 1 && Math.abs(x.height - p.height) < 1)?.name ?? 'Custom';
}

interface PageJson {
  width: number; height: number; imageableX: number; imageableY: number; imageableWidth: number; imageableHeight: number; orientation: Orientation;
}
type PageValue = { $page: { class?: string; pages: PageJson[] } };

const pageValue = (report: DesignerElement): PageValue | undefined => {
  const v = report.attributes[CORE]?.['page-definition'];
  return v && typeof v === 'object' && '$page' in v ? (v as unknown as PageValue) : undefined;
};

/** The report's page setup; null when it has several page formats (edited in Report Designer). */
export function pageOf(report: DesignerElement): PageSetup | null {
  const v = pageValue(report);
  if (!v) return { width: 612, height: 792, top: 72, left: 72, bottom: 72, right: 72, orientation: 'portrait' };
  if (v.$page.pages.length !== 1) return null;
  const p = v.$page.pages[0];
  const r = (n: number) => Math.round(n * 100) / 100;
  return {
    width: r(p.width), height: r(p.height), left: r(p.imageableX), top: r(p.imageableY),
    right: r(p.width - p.imageableX - p.imageableWidth), bottom: r(p.height - p.imageableY - p.imageableHeight),
    orientation: p.orientation ?? 'portrait',
  };
}

/** Why a page setup can't be used, as the server would refuse it; null when it can. */
export function pageReason(p: PageSetup): string | null {
  const nums = [p.width, p.height, p.top, p.left, p.bottom, p.right];
  if (nums.some((n) => !Number.isFinite(n))) return t('report.enterNumbers');
  if (p.width < MIN_SIDE || p.height < MIN_SIDE || p.width > MAX_SIDE || p.height > MAX_SIDE) return t('report.paperSide');
  if ([p.top, p.left, p.bottom, p.right].some((n) => n < 0)) return t('report.negative');
  if (p.width - p.left - p.right < MIN_AREA || p.height - p.top - p.bottom < MIN_AREA) return t('report.printArea');
  return null;
}

/** The edit that sets the page setup on the report (one attribute; undoable). */
export function pageOp(report: DesignerElement, p: PageSetup): Op {
  const old = pageValue(report);
  const value: PageValue = {
    $page: {
      ...(old?.$page.class ? { class: old.$page.class } : {}),
      pages: [{
        width: p.width, height: p.height, imageableX: p.left, imageableY: p.top,
        imageableWidth: p.width - p.left - p.right, imageableHeight: p.height - p.top - p.bottom, orientation: p.orientation,
      }],
    },
  };
  return { kind: 'attribute', id: report.id, ns: CORE, name: 'page-definition', value: value as unknown as { [k: string]: unknown } };
}

/** Why a property's text can't be used; null when it can. */
export function propertyReason(key: PropertyKey, v: string): string | null {
  if (key === 'htmlEncoding' || key === 'csvEncoding') return v === '' || ENCODINGS.includes(v) ? null : t('report.chooseEncoding', { list: ENCODINGS.join(', ') });
  const max = key === 'description' ? MAX_LONG : MAX_SHORT;
  return v.length > max ? t('report.atMost', { max }) : null;
}

/** The edits that change the properties to the draft's (empty text clears one). */
export function propertyOps(doc: DesignerDocument, draft: ReportProperties): Op[] {
  const now = doc.properties ?? {};
  return PROPERTY_KEYS.flatMap((k): Op[] => {
    const v = draft[k] === '' ? undefined : draft[k];
    return (now[k] ?? undefined) === v ? [] : [{ kind: 'property', name: k, value: v }];
  });
}

/** The pane shows a length in a unit; edits come back in points. */
export const toUnit = (pt: number, u: Unit) => Math.round(pt * PER_POINT[u] * 100) / 100;
export const fromUnit = (v: number, u: Unit) => v / PER_POINT[u];
