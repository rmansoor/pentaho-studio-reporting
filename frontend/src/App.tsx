import { lazy, Suspense, useEffect, useState, type ReactNode } from 'react';
import { HelixBar } from '@studio/common/components/HelixBar';
import { Spinner, Toaster } from '@studio/common/components/ui';
import { parseRoute } from '@studio/common/lib/route';
import { convertedAddress, wantsOriginal } from './report/conversion';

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
      <Suspense fallback={<div className="flex h-full items-center justify-center"><Spinner label="Loading…" /></div>}>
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
 * say, the Quick report opens as before.
 */
function Converted({ path, children }: { path: string | null; children: ReactNode }) {
  const check = !!path && /\.xtable$/i.test(path) && !wantsOriginal(window.location.search);
  const [open, setOpen] = useState(!check);
  useEffect(() => {
    if (!check) return;
    let live = true;
    convertedAddress(path, window.location.search, window.location.hash).then((to) => {
      if (!live) return;
      if (to) window.location.replace(to);
      else setOpen(true);
    });
    return () => { live = false; };
  }, [check, path]);
  return open ? <>{children}</> : <div className="flex h-full items-center justify-center"><Spinner label="Opening…" /></div>;
}
