import { pluginApi, send } from '@studio/common/lib/api';
import type { ReportSpec } from '@studio/common/lib/types';

/** Formats the Pentaho Reporting engine renders (CWBA-88): every export goes through the same compiled report. */
export type RenderFormat = 'pdf' | 'xlsx' | 'rtf' | 'csv' | 'html' | 'prpt';

export const RENDER_FORMATS: { format: RenderFormat; label: string }[] = [
  { format: 'pdf', label: 'PDF' },
  { format: 'xlsx', label: 'Excel (.xlsx)' },
  { format: 'rtf', label: 'Word (.rtf)' },
  { format: 'csv', label: 'CSV' },
  { format: 'html', label: 'Web page (HTML)' },
];

/** Formats a scheduled report can be delivered in (rendered by the same engine, CWBA-90). */
export const SCHEDULE_FORMATS = RENDER_FORMATS.map(({ format, label }) => ({ value: format as Exclude<RenderFormat, 'prpt'>, label }));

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
    throw new Error(msg || `Rendering failed (${res.status})`);
  }
  const pages = Number(res.headers.get('X-Page-Count') ?? '') || undefined;
  return { blob: await res.blob(), pages };
}

/** Downloads the rendered file, or opens HTML in a new tab (where it can also be printed). */
export async function exportReport(format: RenderFormat, file: ReportSpec, params: Record<string, string[]>, fileName: string) {
  const { blob } = await renderReport(format, file, params);
  const href = URL.createObjectURL(blob);
  if (format === 'html') {
    if (!window.open(href, '_blank')) throw new Error('Allow pop-ups to open the report');
  } else {
    const a = document.createElement('a');
    a.href = href;
    a.download = `${fileName}.${format}`;
    document.body.appendChild(a);
    a.click();
    a.remove();
  }
  setTimeout(() => URL.revokeObjectURL(href), 60_000);
}
