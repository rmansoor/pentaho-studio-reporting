import { lazy, Suspense } from 'react';
import { HelixBar } from '@studio/common/components/HelixBar';
import { Spinner, Toaster } from '@studio/common/components/ui';
import { parseRoute } from '@studio/common/lib/route';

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
          : <ReportApp path={route.kind === 'report' ? route.path : null} mode={route.mode} />}
      </Suspense>
      <Toaster />
    </div>
  );
}
