/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReportSpec } from '@studio/common/lib/types';
import { sendable } from './crosstab';
import { DESIGNER_API, sendJson } from './designerApi';
import type { QuickAnswer, QuickState } from './quickChanges';
import { quickPart, withExec } from './quickState';
import type { KeptHeading } from './KeptHeadings';

/** Quick in a .prpt (CWBA-384). Nothing is saved here: the Designer's save writes the report. */
export const quickApi = {
  /** Are Quick settings in .prpt files on? */
  enabled: () => sendJson<{ enabled: boolean }>('GET', `${DESIGNER_API}/quick/enabled`),
  /** New › Report, "Quick report": a new .prpt at `path`, made from the settings; nothing else is in it yet. */
  /** A path makes the file there; without one (CWBA-832) the report starts as the author's unsaved draft. */
  create: (path: string | null, settings: ReportSpec) => sendJson<{ path: string; draft?: boolean }>('POST', `${DESIGNER_API}/quick/new`, path ? { path, settings: withExec(settings) } : { settings: withExec(settings) }),
  /** `mayChange` false (CWBA-903): the user may read the report but not change it; Quick shows it read-only. */
  settings: (path: string, signal?: AbortSignal) =>
    sendJson<{ settings: ReportSpec; fileVersion: string | null; lastModified: number; mayChange?: boolean; keptHeadings?: KeptHeading[] }>('GET', `${DESIGNER_API}/quick/settings?path=${encodeURIComponent(path)}`, undefined, signal),
  apply: ({ document: d, settings, rebuilt }: QuickState, change: ReportSpec, signal?: AbortSignal) =>
    sendJson<QuickAnswer>('POST', `${DESIGNER_API}/quick/apply`, {
      path: d.path, fileVersion: d.fileVersion, lastModified: d.lastModified, document: sendable(d), ...quickPart({ settings, rebuilt }), change: withExec(change),
    }, signal),
  /** "Rebuild the layout": Quick's layout again, from its settings; `lost` lists what the author's layout loses. */
  rebuild: ({ document: d, settings, rebuilt }: QuickState, signal?: AbortSignal) =>
    sendJson<QuickAnswer>('POST', `${DESIGNER_API}/quick/rebuild`, {
      path: d.path, fileVersion: d.fileVersion, lastModified: d.lastModified, document: sendable(d), ...quickPart({ settings, rebuilt }),
    }, signal),
};
