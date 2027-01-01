/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, useContext } from 'react';
import { Button } from '@studio/common/components/ui';
import { assistantTexts as t } from '../i18n/assistant';

/** The open report's save state, for the parts that read the saved file instead of the editor's document (CWBA-1448). */
export interface SaveState {
  /** The editor has changes that aren't saved. */
  dirty: boolean;
  saving: boolean;
  /** Saves the report, as the toolbar's Save does. */
  save?: () => void;
}

/** Outside the designer (and in tests that don't set it): nothing unsaved. */
export const SaveStateContext = createContext<SaveState>({ dirty: false, saving: false });

export const useSaveState = () => useContext(SaveStateContext);

/**
 * CWBA-1448/1449: the assistants read the saved report (its query, its columns), not the editor's unsaved changes. While
 * there are some, say so and offer to save.
 */
export function SavedReportNotice() {
  const s = useSaveState();
  if (!s.dirty) return null;
  return (
    <p role="note" className="mb-2 flex flex-wrap items-center gap-2 rounded-md border border-line bg-surface px-2 py-1.5 text-xs text-ink-soft">
      <span className="min-w-0 flex-1">{t('readsSaved')}</span>
      {s.save && <Button size="sm" variant="ghost" disabled={s.saving} onClick={() => s.save?.()}>{s.saving ? t('savingNow') : t('saveNow')}</Button>}
    </p>
  );
}
