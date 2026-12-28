/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useEffect, useState, type ReactNode } from 'react';
import { HelixBar } from '@studio/common/components/HelixBar';
import { Spinner, Toaster } from '@studio/common/components/ui';
import { parseRoute } from '@studio/common/lib/route';
import { changedSinceNote, newReportAddress, opening, wantsOriginal } from './report/conversion';
import { reportTexts as t } from './i18n/report';

const ReportApp = lazy(() => import('./report/ReportApp').then((m) => ({ default: m.ReportApp })));
const DesignerApp = lazy(() => import('./designer/DesignerApp').then((m) => ({ default: m.DesignerApp })));

/**
 * Studio Reporting: every perspective (reporting.new, xtable.view, xtable.edit) serves this app. The web Report
 * Designer (RD-0.4) opens through the launcher with type=designer, so the reporting plugin keeps owning .prpt files.
 */
export function App() {
  const route = parseRoute();
  return (
    <div className="flex h-full flex-col bg-canvas text-ink">
      <HelixBar />
      <Suspense fallback={<div className="flex h-full items-center justify-center"><Spinner label={t('app.loading')} /></div>}>
        {new URLSearchParams(window.location.search).get('type') === 'designer'
          ? <DesignerApp />
          : <Converted path={route.kind === 'report' ? route.path : null}>
            <ReportApp path={route.kind === 'report' ? route.path : null} mode={route.mode} />
          </Converted>}
      </Suspense>
      <Toaster />
    </div>
  );
}

/**
 * RD-14.5 (CWBA-385): a Quick report that was converted opens as its .prpt, wherever it is opened from (a link, a
 * favourite, a recent file). The address may ask for the Quick report itself with original=true. If the server can't
 * say, the Quick report opens as before. A new report goes to the one editor when the setting is on (CWBA-386).
 */
function Converted({ path, children }: { path: string | null; children: ReactNode }) {
  const check = !!path && /\.xtable$/i.test(path) && !wantsOriginal(window.location.search);
  const fresh = !path;
  const [open, setOpen] = useState(!check && !fresh);
  const [changed, setChanged] = useState<string | null>(null);
  // CWBA-386: a new report starts in the one editor when Quick reports are .prpt files, so no new .xtable is made
  useEffect(() => {
    if (!fresh) return;
    let live = true;
    newReportAddress(window.location.search, window.location.hash).then((to) => {
      if (!live) return;
      if (to) window.location.replace(to);
      else setOpen(true);
    });
    return () => { live = false; };
  }, [fresh]);
  useEffect(() => {
    if (!check) return;
    let live = true;
    opening(path, window.location.search, window.location.hash).then(({ to, changedSince }) => {
      if (!live) return;
      if (to) window.location.replace(to);
      else {
        setChanged(changedSince);
        setOpen(true);
      }
    });
    return () => { live = false; };
  }, [check, path]);
  if (!open) return <div className="flex h-full items-center justify-center"><Spinner label={t('app.opening')} /></div>;
  return (
    <>
      {changed && <p role="status" className="bg-[#fdf3d8] px-3 py-1 text-xs text-[#7a5300]">{changedSinceNote(changed)}</p>}
      {children}
    </>
  );
}
