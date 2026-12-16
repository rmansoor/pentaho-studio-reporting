import { Download } from 'lucide-react';
import { useState } from 'react';
import { Button, PointMenu, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import { EXPORT_FORMATS, FORMAT_HINT, exportReport } from './exportApi';

/** RD-7.2 (CWBA-260): Export the unsaved document as PDF, Excel, CSV, RTF, HTML, text or XML. */
export function ExportMenu({ doc }: { doc: DesignerDocument }) {
  const [at, setAt] = useState<{ x: number; y: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (format: (typeof EXPORT_FORMATS)[number][0]) => {
    setBusy(true);
    try {
      toast(`Exported ${await exportReport(doc, format)}`);
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };
  return (
    <>
      <Button size="sm" variant="ghost" disabled={busy} aria-haspopup="menu"
        onClick={(e) => { const r = (e.currentTarget as HTMLElement).getBoundingClientRect(); setAt({ x: r.left, y: r.bottom }); }}>
        <Download size={15} /> {busy ? 'Exporting…' : 'Export'}
      </Button>
      <PointMenu at={at} onClose={() => setAt(null)} items={EXPORT_FORMATS.map(([f, label]) => ({ label, hint: FORMAT_HINT[f], onSelect: () => void run(f) }))} />
    </>
  );
}
