/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { pluginApi, send } from '@studio/common/lib/api';
import type { ReportSpec } from '@studio/common/lib/types';
import { reportTexts as t } from '../i18n/report';

/** Formats the Pentaho Reporting engine renders (CWBA-88): every export goes through the same compiled report. */
export type RenderFormat = 'pdf' | 'xlsx' | 'rtf' | 'csv' | 'html' | 'prpt';

type Shown = Exclude<RenderFormat, 'prpt'>;
/** A format's label in the user's language, read when shown (CWBA-54); PDF and CSV are names. */
const labelOf = (format: Shown): string => (format === 'xlsx' || format === 'rtf' || format === 'html' ? t(`formats.${format}`) : format.toUpperCase());
const SHOWN: Shown[] = ['pdf', 'xlsx', 'rtf', 'csv', 'html'];

export const RENDER_FORMATS: { readonly format: RenderFormat; readonly label: string }[] = SHOWN.map((format) => ({ format, get label() { return labelOf(format); } }));

/** Formats a scheduled report can be delivered in (rendered by the same engine, CWBA-90). */
export const SCHEDULE_FORMATS: { readonly value: Shown; readonly label: string }[] = SHOWN.map((value) => ({ value, get label() { return labelOf(value); } }));

/**
 * Renders a report through the engine: POST {plugin}/report/render/{format} with the report (including its
 * exec snapshot, so unsaved edits are exported as shown) and this run's prompt values.
 * `page` (0-based, html only) returns one page of the paginated layout plus its page count.
 */
/** The open file's repository path: a report on a query source runs its saved query for viewers (CWBA-104). */
let sourcePath: string | null = null;
export const setSourcePath = (p: string | null) => { sourcePath = p; };

export async function renderReport(format: RenderFormat, file: ReportSpec, params: Record<string, string[]>, page?: number) {
  const url = `${pluginApi('report')}/report/render/${format}${page === undefined ? '' : `?page=${page}`}`;
  const res = await send('POST', url, {
    body: JSON.stringify({ file, params, sourcePath }),
    headers: { 'Content-Type': 'application/json' },
  });
  if (!res.ok) {
    let msg = await res.text();
    try {
      msg = JSON.parse(msg).error ?? msg;
    } catch {
      /* text */
    }
    throw new Error(msg || t('render.failed', { status: String(res.status) }));
  }
  const pages = Number(res.headers.get('X-Page-Count') ?? '') || undefined;
  // CWBA-1273: the columns don't fit the page even at the smallest font; exported anyway
  const tooWide = res.headers.get('X-Studio-Too-Wide') === '1';
  return { blob: await res.blob(), pages, tooWide };
}

/** Downloads the rendered file, or opens HTML in a new tab (where it can also be printed). */
export async function exportReport(format: RenderFormat, file: ReportSpec, params: Record<string, string[]>, fileName: string) {
  const { blob, tooWide } = await renderReport(format, file, params);
  const href = URL.createObjectURL(blob);
  if (format === 'html') {
    if (!window.open(href, '_blank')) throw new Error(t('render.popups'));
  } else {
    const a = document.createElement('a');
    a.href = href;
    a.download = `${fileName}.${format}`;
    document.body.appendChild(a);
    a.click();
    a.remove();
  }
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
  return { tooWide };
}
