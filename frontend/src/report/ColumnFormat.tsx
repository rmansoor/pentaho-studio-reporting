/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button, Field } from '@studio/common/components/ui';
import { FormatEditor } from '@studio/common/report/FormatEditor';
import type { ReportColumn } from '@studio/common/lib/types';
import { QUICK_PRESETS, formatName, fromPattern, previewAs, toPattern, unusable, type ColumnKind } from './quickFormats';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** A number or date column's format, changed in the format editor that Report Designer uses too (CWBA-382). */
export function ColumnFormat({ col, onChange }: { col: ReportColumn; onChange: (f: ReportColumn['format']) => void }) {
  const [open, setOpen] = useState(false);
  const kind: ColumnKind | null = col.dataType === 'NUMERIC' ? 'number' : col.dataType === 'DATE' ? 'date' : null;
  if (!kind) return null;
  const label = kind === 'number' ? t('format.number') : t('format.date');
  return (
    <>
      <Field label={label}>
        <Button className="w-full justify-between" aria-label={t('format.title', { format: label, column: formatName(kind, col.format) })} onClick={() => setOpen(true)}>
          <span className="truncate">{formatName(kind, col.format)}</span><span className="text-ink-faint">{t('format.change')}</span>
        </Button>
      </Field>
      <FormatEditor open={open} kind={kind} title={t('format.title', { format: label, column: col.caption })} pattern={toPattern(kind, col.format)} presets={QUICK_PRESETS[kind]}
        unusable={unusable(kind)} preview={previewAs(kind)} onCancel={() => setOpen(false)}
        onSave={(pattern) => {
          // an untouched pattern keeps the format as it is
          if (pattern !== toPattern(kind, col.format)) onChange(fromPattern(kind, pattern, col.format) ?? col.format);
          setOpen(false);
        }} />
    </>
  );
}
