/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { ChevronFirst, ChevronLast, ChevronLeft, ChevronRight } from 'lucide-react';
import { useEffect, useState } from 'react';
import { ErrorBox, IconButton, Spinner } from '@studio/common/components/ui';
import type { ReportSpec } from '@studio/common/lib/types';
import { renderReport } from './render';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/**
 * Paper look for the engine's page HTML: a grey desk with the page centred on a white sheet. The HTML is shown
 * in a sandboxed iframe (no scripts), so the style is injected into the document itself.
 */
const PAPER_CSS =
  '<style>html{background:#e9ecf2}body{background:#fff;margin:24px auto;padding:36px 40px;width:fit-content;min-width:min(100%,595pt);' +
  'box-shadow:0 1px 3px rgba(16,24,40,.12),0 8px 24px rgba(16,24,40,.08);border-radius:2px}</style>';

/** How long the report must stay unchanged before it is laid out again. */
export const SETTLE_MS = 400;

function useSettled(value: string, ms: number): string {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    if (value === settled) return;
    const timer = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(timer);
  }, [value, settled, ms]);
  return settled;
}

/**
 * CWBA-89 print layout: one page of the report as the Pentaho Reporting engine paginates it
 * (POST report/render/html?page=N), with first / previous / go to / next / last navigation. Since CWBA-827 it is
 * also what Preview shows, so the editor previews the same pages the saved report's viewer shows.
 */
export function PrintPreview({ run, params }: { run: ReportSpec; params: Record<string, string[]> }) {
  const [page, setPage] = useState(0);
  const [goTo, setGoTo] = useState('1');
  // Laid out again once the report stops changing (CWBA-827): the server paginates it once per version, then
  // turning pages reads what it kept.
  const key = useSettled(JSON.stringify([run, params]), SETTLE_MS);
  const q = useQuery({
    queryKey: ['print-layout', key, page],
    queryFn: async () => {
      const t0 = performance.now();
      const [settledRun, settledParams] = JSON.parse(key) as [ReportSpec, Record<string, string[]>];
      const { blob, pages } = await renderReport('html', settledRun, settledParams, page);
      const html = await blob.text();
      return { html, pages: pages ?? 1, ms: Math.round(performance.now() - t0) };
    },
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 60_000,
  });
  const pages = q.data?.pages ?? 1;

  // A different report (or prompt values) starts again at page 1.
  useEffect(() => setPage(0), [key]);
  useEffect(() => setGoTo(String(page + 1)), [page]);
  // If the report got shorter, stay on its last page.
  useEffect(() => {
    if (q.data && page > q.data.pages - 1) setPage(Math.max(0, q.data.pages - 1));
  }, [q.data, page]);

  const go = (p: number) => setPage(Math.min(Math.max(0, p), pages - 1));
  // The frame is sandboxed without scripts; drop the engine's script tags so they don't log blocked-script errors.
  const html = q.data ? q.data.html.replace(/<script[\s\S]*?<\/script>/gi, '').replace(/<head>/i, `<head>${PAPER_CSS}`) : '';

  return (
    <div className="absolute inset-0 z-10 flex flex-col bg-[#e9ecf2]" data-testid="print-layout">
      <div className="relative min-h-0 flex-1">
        {q.error && !q.data ? (
          <div className="p-6"><ErrorBox error={q.error as Error} /></div>
        ) : q.data ? (
          <iframe title={t('print.frame', { page: page + 1, pages })} sandbox="" srcDoc={html} className="h-full w-full border-0" />
        ) : (
          <div className="flex h-full items-center justify-center"><Spinner label={t('print.layingOut')} /></div>
        )}
        {q.isFetching && q.data && <div className="absolute right-3 top-3 rounded-full bg-surface px-2 py-1 shadow"><Spinner /></div>}
      </div>
      <footer className="no-print flex items-center justify-between border-t border-line bg-surface px-4 py-1.5 text-xs text-ink-soft">
        <span>{t('print.footer')}{q.data ? ` · ${t('print.ms', { ms: q.data.ms })}` : ''}</span>
        <span className="flex items-center gap-1">
          <IconButton label={t('print.first')} disabled={page === 0} onClick={() => go(0)}><ChevronFirst size={15} /></IconButton>
          <IconButton label={t('print.previous')} disabled={page === 0} onClick={() => go(page - 1)}><ChevronLeft size={15} /></IconButton>
          <form
            className="flex items-center gap-1"
            onSubmit={(e) => {
              e.preventDefault();
              const n = Number(goTo);
              if (Number.isFinite(n)) go(n - 1);
              else setGoTo(String(page + 1));
            }}
          >
            {t('print.page')}
            <input aria-label={t('print.goTo')} inputMode="numeric" value={goTo} onChange={(e) => setGoTo(e.target.value.replace(/\D/g, ''))} onBlur={() => setGoTo(String(page + 1))} className="w-12 rounded border border-line bg-canvas px-1.5 py-0.5 text-center text-ink" />
            {t('print.of', { pages })}
          </form>
          <IconButton label={t('print.next')} disabled={page >= pages - 1} onClick={() => go(page + 1)}><ChevronRight size={15} /></IconButton>
          <IconButton label={t('print.last')} disabled={page >= pages - 1} onClick={() => go(pages - 1)}><ChevronLast size={15} /></IconButton>
        </span>
      </footer>
    </div>
  );
}
