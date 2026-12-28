/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { sendable } from './crosstab';
import { ApiError, send } from '@studio/common/lib/api';
import { quickPart } from './quickState';
import { DESIGNER_API, strip, type DesignerDocument } from './designerApi';
import type { PreviewValues } from './previewApi';
import { designerTexts as t } from '../i18n/designer';

/**
 * RD-7.2 (CWBA-260): exports of the unsaved document. The server makes the .prpt a save would write (as the preview
 * does), runs it in the format and answers the file; nothing is saved. The values are the preview's parameters.
 */
export const EXPORT_FORMATS = [
  ['pdf', 'PDF'],
  ['xlsx', 'Excel (XLSX)'],
  ['xls', 'Excel 97–2003 (XLS)'],
  ['csv', 'CSV'],
  ['rtf', 'Rich text (RTF)'],
  ['html', 'HTML'],
  ['txt', 'Plain text'],
  ['xml', 'XML'],
] as const;
/** What a format leaves out, for the menu (CWBA-442): the engine's rich text writer drops every picture but JPEGs. */
export const FORMAT_HINT: Partial<Record<(typeof EXPORT_FORMATS)[number][0], string>> = { rtf: 'no charts, barcodes or PNG images' };
export type ExportFormat = (typeof EXPORT_FORMATS)[number][0];

/** The parameter values the report preview last used, per report, so an export runs with the same ones. */
const lastValues = new Map<string, PreviewValues>();
export function rememberValues(path: string, values: PreviewValues) {
  lastValues.set(path, values);
}

/** The file name a Content-Disposition header gives, or a default. */
export function fileName(disposition: string | null, fallback: string): string {
  const m = /filename="([^"]+)"/.exec(disposition ?? '');
  return m ? m[1] : fallback;
}

/**
 * Exports and downloads; throws ApiError with the server's message (a parameter without a value, a limit). Answers the
 * file's name, and the row limit when a query was cut at it (the file then holds only those rows).
 */
export async function exportReport(doc: DesignerDocument, format: ExportFormat): Promise<string> {
  const whole = strip(doc.whole ?? doc);
  const res = await send('POST', `${DESIGNER_API}/export`, {
    body: JSON.stringify({ path: whole.path, fileVersion: whole.fileVersion, lastModified: whole.lastModified, document: sendable(whole), ...quickPart(whole.quickState), format, values: lastValues.get(whole.path) ?? {} }),
    headers: { 'Content-Type': 'application/json' },
  });
  if (!res.ok) {
    let msg = `${res.status} ${res.statusText}`;
    try {
      msg = (await res.json()).error ?? msg;
    } catch {
      /* not JSON */
    }
    throw new ApiError(res.status, msg);
  }
  const name = fileName(res.headers.get('Content-Disposition'), `report.${format}`);
  const cut = res.headers.get('X-Studio-Rows-Cut');
  const url = URL.createObjectURL(await res.blob());
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
  return cut ? t('export.cut', { name, rows: Number(cut) }) : name;
}
