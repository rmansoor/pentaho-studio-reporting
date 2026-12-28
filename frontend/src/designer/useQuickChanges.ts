/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useReducer, useRef } from 'react';
import type { DesignerDocument } from './designerApi';
import { quickApi } from './quickApi';
import { QuickChanges, type QuickAnswer, type QuickEdit, type QuickState } from './quickChanges';

/**
 * The Quick side of an open .prpt (CWBA-383): its settings, read when Quick is first shown, and the changes on their
 * way to the server. An undo, or an edit in Designer, starts it again from the report as it then is.
 */
export function useQuickChanges({ doc, wanted, onApplied, onRefused, confirm }: {
  doc: DesignerDocument;
  /** Is Quick shown, or was it? */
  wanted: boolean;
  /** Takes the answer into the undo history and returns the report as it is then. */
  onApplied: (a: QuickAnswer) => DesignerDocument;
  onRefused: (e: Error) => void;
  confirm: (lost: QuickEdit[]) => Promise<boolean>;
}) {
  const changes = useRef<QuickChanges | null>(null);
  const [, show] = useReducer((n: number) => n + 1, 0);
  // Designer never changes the settings in the file, so they are read once for as long as the report is open
  const read = useQuery({ queryKey: ['quickSettings', doc.path], queryFn: ({ signal }) => quickApi.settings(doc.path, signal), enabled: wanted && !doc.quickState, staleTime: Infinity, gcTime: 0, retry: false, refetchOnWindowFocus: false });
  const opened = useRef(read.data?.settings);
  opened.current ??= read.data?.settings;
  const on = useRef({ onApplied, onRefused, confirm });
  on.current = { onApplied, onRefused, confirm };

  const stateOf = (d: DesignerDocument): QuickState | null => {
    const s = d.quickState ?? (opened.current ? { settings: opened.current } : null);
    return s ? { document: d, settings: s.settings, ...('rebuilt' in s && s.rebuilt ? { rebuilt: true } : {}) } : null;
  };
  useEffect(() => {
    const now = stateOf(doc);
    if (!now) return;
    const c = changes.current;
    if (!c) {
      changes.current = new QuickChanges(now, {
        apply: quickApi.apply,
        applied: (a) => stateOf(on.current.onApplied(a))!,
        refused: (e) => on.current.onRefused(e),
        confirm: (lost) => on.current.confirm(lost),
        changed: show,
      });
      show();
    } else if (!c.saving && c.state.document !== doc) c.reset(now); // during a save, release() takes the saved state
  }, [doc, read.data]); // eslint-disable-line react-hooks/exhaustive-deps

  // CWBA-903: a user who may read the report but not change it sees it read-only (a report already holding Quick
  // changes was changed by this user, who may)
  // CWBA-518: the author's saved headings that don't follow the reader's language (until the author chooses)
  return { changes: changes.current, error: read.error, stateOf, mayChange: doc.quickState ? true : read.data?.mayChange !== false, keptHeadings: read.data?.keptHeadings ?? [] };
}
