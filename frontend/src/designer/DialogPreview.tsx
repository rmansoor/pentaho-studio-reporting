import { ChevronLeft, ChevronRight } from 'lucide-react';
import { useState } from 'react';
import { ErrorBox, IconButton, Spinner, cx } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import { ParameterFields } from './ParameterPreview';
import { framed, newView, useReportPreview, type PreviewValues } from './previewApi';

/** The report as a dialog's changes would make it, beside the dialog's fields. It doesn't stop the main preview. */
export function DialogPreview({ doc, title, kind }: { doc: DesignerDocument; title: string; kind: string }) {
  const [view] = useState(() => newView(kind));
  const [values, setValues] = useState<PreviewValues>({});
  const [page, setPage] = useState(0);
  const q = useReportPreview({ doc, values, page, view });
  const data = q.data;
  const pages = data?.pages ?? 0;
  const shown = data?.page ?? page;
  return (
    <section aria-label={title} aria-busy={q.isFetching} className="flex min-h-0 flex-col rounded-lg border border-line">
      <header className="flex items-center gap-1 border-b border-line px-2 py-1 text-xs text-ink-soft">
        <span className="font-semibold text-ink">Preview</span>
        <IconButton label="Previous page" disabled={shown <= 0} onClick={() => setPage(shown - 1)}><ChevronLeft size={14} /></IconButton>
        Page {pages ? shown + 1 : 0} of {pages}
        <IconButton label="Next page" disabled={shown >= pages - 1} onClick={() => setPage(shown + 1)}><ChevronRight size={14} /></IconButton>
        {q.isFetching && <Spinner label="Running the report…" />}
      </header>
      {data && data.notes.length > 0 && <div role="status" className="max-h-16 overflow-auto bg-[#fdf3d8] px-2 py-1 text-xs text-[#7a5300]">{data.notes.map((n) => <p key={n}>{n}</p>)}</div>}
      {data?.parameters.some((p) => !p.hidden) && (
        <details open={data.html === undefined || undefined} className="max-h-48 overflow-auto border-b border-line px-2 py-1 text-xs">
          <summary className="cursor-pointer text-ink-soft">Parameters</summary>
          <ParameterFields panel={data} onChange={(name, v) => setValues((old) => ({ ...old, [name]: v }))} />
        </details>
      )}
      <div className="relative min-h-0 flex-1 bg-[#e9ecf2]">
        {q.error ? <div className="p-3"><ErrorBox error={q.error as Error} /></div>
          : !data ? <div className="flex h-full items-center justify-center"><Spinner label="Running the report…" /></div>
            : data.html === undefined ? <p className="p-3 text-sm text-ink-soft">Give the marked parameters a valid value to run the report.</p>
              : <iframe title={title} sandbox="" srcDoc={framed(data.html, 0.75)} className={cx('h-full w-full border-0', q.isFetching && 'opacity-60')} />}
      </div>
    </section>
  );
}
