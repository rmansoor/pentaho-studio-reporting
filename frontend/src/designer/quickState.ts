/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { reportExec } from '@studio/common/report/reportModel';
import type { ReportSpec } from '@studio/common/lib/types';

/**
 * The Quick settings a document's ids belong to (CWBA-384). They are part of the document, so that a step of the undo
 * history always has the settings that go with it. Missing until the first Quick change.
 */
export interface QuickSettingsState {
  settings: ReportSpec;
  /** The report's data the settings fit (dataKey), and what the server said about that report. */
  data: string;
  quick?: import('./quickMode').QuickMode;
  /** "Rebuild the layout" was used. */
  rebuilt?: boolean;
}

/** Settings as the server takes them. What a run needs (`exec`) is made from them each time, and never stored. */
export const withExec = (s: ReportSpec): ReportSpec => ({ ...s, exec: reportExec(s) });

/** What every request with a document sends beside it. */
export const quickPart = (s: Pick<QuickSettingsState, 'settings' | 'rebuilt'> | undefined): { settings?: ReportSpec; rebuilt?: boolean } =>
  s ? { settings: withExec(s.settings), ...(s.rebuilt ? { rebuilt: true } : {}) } : {};

const open = new Map<string, QuickSettingsState>();

/** The settings of the open report, for the requests that only name the report: its fields, formulas and queries. */
export function setOpenQuick(path: string, s: QuickSettingsState | undefined) {
  if (s) open.set(path, s);
  else open.delete(path);
}
export const openQuick = (path: string) => quickPart(open.get(path));
