/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Download } from 'lucide-react';
import { useState } from 'react';
import { Button, PointMenu, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import { EXPORT_FORMATS, FORMAT_HINT, exportReport, type ExportFormat } from './exportApi';
import { designerTexts as t } from '../i18n/designer';

/** A format's menu label: product and file type names stay as they are (CWBA-54). */
const formatLabel = (f: ExportFormat, label: string) => (f === 'rtf' ? t('export.rtf') : f === 'txt' ? t('export.txt') : label);

/** RD-7.2 (CWBA-260): Export the unsaved document as PDF, Excel, CSV, RTF, HTML, text or XML. */
export function ExportMenu({ doc }: { doc: DesignerDocument }) {
  const [at, setAt] = useState<{ x: number; y: number } | null>(null);
  const [busy, setBusy] = useState(false);
  const run = async (format: (typeof EXPORT_FORMATS)[number][0]) => {
    setBusy(true);
    try {
      toast(t('export.exported', { name: await exportReport(doc, format) }));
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
        <Download size={15} /> {busy ? t('export.exporting') : t('export.menu')}
      </Button>
      <PointMenu at={at} onClose={() => setAt(null)} items={EXPORT_FORMATS.map(([f, label]) => ({ label: formatLabel(f, label), hint: FORMAT_HINT[f] && t('export.rtfHint'), onSelect: () => void run(f) }))} />
    </>
  );
}
