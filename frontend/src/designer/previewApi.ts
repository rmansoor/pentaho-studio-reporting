/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { sendable } from './crosstab';
import { quickPart } from './quickState';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { DESIGNER_API, sendJson, type DesignerDocument, type ParameterPanel } from './designerApi';

/**
 * The preview of the unsaved document (RD-7.1, CWBA-259): the server makes the .prpt a save would write, with a
 * save's refusals, runs it and returns one page. Nothing is saved.
 */
export interface ReportPage extends ParameterPanel {
  /** The page as a complete HTML document; missing while a parameter has no valid value. */
  html?: string;
  /** 0-based; the last page when the report got shorter. */
  page?: number;
  pages?: number;
}

export type PreviewValues = Record<string, string | string[]>;

let seq = 0;

export const previewApi = {
  /** view: whose preview this is; a newer request of the same view stops the older one on the server. */
  /** locale (RD-10.3): the language the report's texts are shown in (de, de_AT); missing for the server's. */
  page: (req: { doc: DesignerDocument; values: PreviewValues; page: number; view: string; locale?: string }, signal?: AbortSignal) =>
    sendJson<ReportPage>('POST', `${DESIGNER_API}/preview`, {
      path: req.doc.path, fileVersion: req.doc.fileVersion, lastModified: req.doc.lastModified, document: sendable(req.doc), ...quickPart(req.doc.quickState),
      values: req.values, page: req.page, view: req.view, seq: ++seq, ...(req.locale ? { locale: req.locale } : {}),
    }, signal),
};

/** A name for one preview, so two of them (another browser tab, a dialog's own) don't stop each other. */
export const newView = (kind: string) => `${kind}-${Math.random().toString(36).slice(2, 12)}`;

const revisions = new WeakMap<object, number>();
let lastRevision = 0;
/** Each edit makes a new document object; its number stands for its content in a query key. */
export function revision(doc: object): number {
  let n = revisions.get(doc);
  if (n === undefined) {
    n = ++lastRevision;
    revisions.set(doc, n);
  }
  return n;
}

/** How long after the last edit the preview runs again. */
export const EDIT_PAUSE_MS = 700;

function useSettled<T>(value: T, ms: number): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    if (value === settled) return;
    const t = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(t);
  }, [value, settled, ms]);
  return settled;
}

/**
 * One page of a document as it is being edited. The preview panel uses it for the report; the chart editor (RD-8.1)
 * can use it with its own `view` and the document its dialog would produce. A new `run` number reads the data again
 * for every page.
 */
export function useReportPreview({ doc, values, page, view, run = 0, locale = '' }: { doc: DesignerDocument; values: PreviewValues; page: number; view: string; run?: number; locale?: string }) {
  const settled = useSettled(doc, EDIT_PAUSE_MS);
  return useQuery({
    queryKey: ['reportPreview', view, settled.path, settled.fileVersion, revision(settled), JSON.stringify(values), run, page, locale],
    queryFn: ({ signal }) => previewApi.page({ doc: settled, values, page, view, locale }, signal),
    placeholderData: keepPreviousData, retry: false, refetchOnWindowFocus: false, staleTime: Infinity, gcTime: 60_000,
  });
}

/**
 * The page for a frame without scripts: the paper look, the zoom, and a policy that lets the page load nothing (its
 * images are inside it). Links don't open: the frame may not open windows.
 */
export function framed(html: string, zoom: number): string {
  const head = '<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; img-src data:; style-src \'unsafe-inline\'">' +
    '<base target="_blank">' +
    `<style>html{background:#e9ecf2;zoom:${zoom}}body{background:#fff;margin:16px auto;padding:24px;width:fit-content;min-width:min(100%,400pt);` +
    'box-shadow:0 1px 3px rgba(16,24,40,.12),0 8px 24px rgba(16,24,40,.08);border-radius:2px}</style>';
  const plain = html.replace(/<script[\s\S]*?<\/script>/gi, '');
  const at = /<head[^>]*>/i.exec(plain);
  return at ? plain.slice(0, at.index + at[0].length) + head + plain.slice(at.index + at[0].length) : head + plain;
}
