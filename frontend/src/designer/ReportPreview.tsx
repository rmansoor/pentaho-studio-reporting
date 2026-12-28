/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ChevronFirst, ChevronLast, ChevronLeft, ChevronRight, Maximize2, Minimize2, RefreshCw, X } from 'lucide-react';
import { useEffect, useState } from 'react';
import { ErrorBox, IconButton, Spinner, cx } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import { ParameterFields } from './ParameterPreview';
import { framed, newView, useReportPreview, type PreviewValues } from './previewApi';
import { rememberValues } from './exportApi';
import { languageName, languages } from './texts';
import { designerTexts as t } from '../i18n/designer';

const ZOOMS = [0.5, 0.75, 1, 1.25, 1.5, 2];

/**
 * The preview panel (RD-7.1, CWBA-259): the report as it is being edited, page by page, with its parameters. It runs
 * on the server shortly after each edit; nothing is saved. Without `onFull` and `onClose` (read-only Quick, CWBA-903)
 * it fills its place and can't be split or closed.
 */
export function ReportPreview({ doc, full, onFull, onClose }: { doc: DesignerDocument; full: boolean; onFull?: (full: boolean) => void; onClose?: () => void }) {
  const [view] = useState(() => newView('main'));
  const [values, setValues] = useState<PreviewValues>({});
  // RD-7.2: exports use the parameter values shown here
  useEffect(() => rememberValues(doc.path, values), [doc.path, values]);
  const [page, setPage] = useState(0);
  const [goTo, setGoTo] = useState('1');
  const [zoom, setZoom] = useState(1);
  const [run, setRun] = useState(0);
  /** RD-10.3: the language of the report's texts; '' is the server's. */
  const [locale, setLocale] = useState('');
  const langs = languages(doc.whole?.resources ?? doc.resources ?? []);
  const shownLocale = langs.includes(locale) ? locale : '';
  const q = useReportPreview({ doc, values, page, view, run, locale: shownLocale });
  const data = q.data;
  const shown = data?.page ?? page;
  const pages = data?.pages ?? 0;
  useEffect(() => setGoTo(String(shown + 1)), [shown]);
  const go = (p: number) => setPage(Math.min(Math.max(0, p), Math.max(0, pages - 1)));
  const asks = !!data?.parameters.some((p) => !p.hidden);
  const waiting = !!data && data.html === undefined;

  return (
    <section aria-label={t('preview.region')} aria-busy={q.isFetching} className={cx('flex min-h-0 flex-col border-t border-line bg-surface', full ? 'flex-1' : 'h-1/2 shrink-0')}>
      <header className="flex flex-wrap items-center gap-1 border-b border-line px-3 py-1 text-xs text-ink-soft">
        <span className="mr-2 font-semibold text-ink">{t('preview.title')}</span>
        <IconButton label={t('preview.first')} disabled={shown <= 0} onClick={() => go(0)}><ChevronFirst size={15} /></IconButton>
        <IconButton label={t('preview.previous')} disabled={shown <= 0} onClick={() => go(shown - 1)}><ChevronLeft size={15} /></IconButton>
        <form className="flex items-center gap-1" onSubmit={(e) => {
          e.preventDefault();
          if (goTo) go(Number(goTo) - 1);
        }}>
          {t('preview.page')}
          <input aria-label={t('preview.goTo')} inputMode="numeric" value={goTo} onChange={(e) => setGoTo(e.target.value.replace(/\D/g, ''))} onBlur={() => setGoTo(String(shown + 1))}
            className="w-12 rounded border border-line bg-canvas px-1.5 py-0.5 text-center text-ink" />
          {t('preview.of', { pages })}
        </form>
        <IconButton label={t('preview.next')} disabled={shown >= pages - 1} onClick={() => go(shown + 1)}><ChevronRight size={15} /></IconButton>
        <IconButton label={t('preview.last')} disabled={shown >= pages - 1} onClick={() => go(pages - 1)}><ChevronLast size={15} /></IconButton>
        <label className="ml-2 flex items-center gap-1">{t('preview.zoom')}
          <select aria-label={t('preview.previewZoom')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink" value={zoom} onChange={(e) => setZoom(Number(e.target.value))}>
            {ZOOMS.map((z) => <option key={z} value={z}>{Math.round(z * 100)}%</option>)}
          </select>
        </label>
        {langs.length > 0 && (
          <label className="ml-2 flex items-center gap-1">{t('preview.language')}
            <select aria-label={t('preview.previewLanguage')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink" value={shownLocale} onChange={(e) => setLocale(e.target.value)}>
              <option value="">{t('preview.serverLanguage')}</option>
              {langs.map((l) => <option key={l} value={l}>{languageName(l)}</option>)}
            </select>
          </label>
        )}
        {q.isFetching && <Spinner label={t('preview.running')} />}
        <span className="ml-auto flex items-center gap-1">
          <IconButton label={t('preview.runAgain')} onClick={() => setRun((n) => n + 1)}><RefreshCw size={14} /></IconButton>
          {onFull && <IconButton label={full ? t('preview.split') : t('preview.full')} onClick={() => onFull(!full)}>{full ? <Minimize2 size={14} /> : <Maximize2 size={14} />}</IconButton>}
          {onClose && <IconButton label={t('preview.close')} onClick={onClose}><X size={15} /></IconButton>}
        </span>
      </header>
      {data && data.notes.length > 0 && (
        <div role="status" className="max-h-24 overflow-auto border-b border-[#f0dfaa] bg-[#fdf3d8] px-3 py-1 text-xs text-[#7a5300]">
          {data.notes.map((n) => <p key={n}>{n}</p>)}
        </div>
      )}
      <div className="flex min-h-0 flex-1">
        {asks && (
          <div className="w-64 shrink-0 overflow-auto border-r border-line p-3">
            <ParameterFields panel={data!} onChange={(name, v) => { setPage(0); setValues((old) => ({ ...old, [name]: v })); }} />
          </div>
        )}
        <div className="relative min-w-0 flex-1 bg-[#e9ecf2]">
          {q.error ? <div className="p-4"><ErrorBox error={q.error as Error} /></div>
            : waiting ? <p className="p-4 text-sm text-ink-soft">{t('preview.needValues')}</p>
              : !data ? <div className="flex h-full items-center justify-center"><Spinner label={t('preview.running')} /></div>
                : pages === 0 ? <p className="p-4 text-sm text-ink-soft">{t('preview.noPages')}</p>
                  : <iframe title={t('preview.frame', { page: shown + 1, pages })} sandbox="" srcDoc={framed(data.html!, zoom)} className={cx('h-full w-full border-0', q.isFetching && 'opacity-60')} />}
        </div>
      </div>
    </section>
  );
}
