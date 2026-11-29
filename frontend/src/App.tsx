import { lazy, Suspense } from 'react';
import { Spinner, Toaster } from '@studio/common/components/ui';
import { parseRoute } from '@studio/common/lib/route';

const ReportApp = lazy(() => import('./report/ReportApp').then((m) => ({ default: m.ReportApp })));

/** Studio Reporting: every perspective (reporting.new, xtable.view, xtable.edit) serves this app. */
export function App() {
  const route = parseRoute();
  return (
    <div className="flex h-full flex-col bg-canvas text-ink">
      <Suspense fallback={<div className="flex h-full items-center justify-center"><Spinner label="Loading…" /></div>}>
        <ReportApp path={route.kind === 'report' ? route.path : null} mode={route.mode} />
      </Suspense>
      <Toaster />
    </div>
  );
}
