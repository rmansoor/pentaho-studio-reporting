import { useState } from 'react';
import { Button, Field } from '@studio/common/components/ui';
import { FormatEditor } from '@studio/common/report/FormatEditor';
import type { ReportColumn } from '@studio/common/lib/types';
import { QUICK_PRESETS, formatName, fromPattern, previewAs, toPattern, unusable, type ColumnKind } from './quickFormats';

/** A number or date column's format, changed in the format editor that Report Designer uses too (CWBA-382). */
export function ColumnFormat({ col, onChange }: { col: ReportColumn; onChange: (f: ReportColumn['format']) => void }) {
  const [open, setOpen] = useState(false);
  const kind: ColumnKind | null = col.dataType === 'NUMERIC' ? 'number' : col.dataType === 'DATE' ? 'date' : null;
  if (!kind) return null;
  const label = kind === 'number' ? 'Number format' : 'Date format';
  return (
    <>
      <Field label={label}>
        <Button className="w-full justify-between" aria-label={`${label}: ${formatName(kind, col.format)}`} onClick={() => setOpen(true)}>
          <span className="truncate">{formatName(kind, col.format)}</span><span className="text-ink-faint">Change…</span>
        </Button>
      </Field>
      <FormatEditor open={open} kind={kind} title={`${label}: ${col.caption}`} pattern={toPattern(kind, col.format)} presets={QUICK_PRESETS[kind]}
        unusable={unusable(kind)} preview={previewAs(kind)} onCancel={() => setOpen(false)}
        onSave={(pattern) => {
          // an untouched pattern keeps the format as it is
          if (pattern !== toPattern(kind, col.format)) onChange(fromPattern(kind, pattern, col.format) ?? col.format);
          setOpen(false);
        }} />
    </>
  );
}
