/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { SourcesInfo } from '@studio/common/lib/api';

type Entry = { name: string; label: string };
export type SourceList = SourcesInfo['approved'] & { jdbc?: unknown };

/**
 * CWBA-1283: someone else saved the approved data sources while this user edited them. Re-applies this user's own
 * changes (what they ticked, unticked or relabelled since `opened`, and the JDBC setting if they changed it) on the
 * list as it is `now`. A connection or catalog they ticked that the server no longer has is left out and named.
 */
export function reapplySources(
  opened: SourceList,
  edited: SourceList,
  now: SourceList,
  candidates?: { sql: string[]; olap: string[] },
): { list: SourceList; dropped: string[] } {
  const dropped: string[] = [];
  const out: SourceList = { ...now };
  for (const type of ['sql', 'olap'] as const) {
    const was = new Map<string, Entry>(opened[type].map((e) => [e.name, e]));
    const is = new Map<string, Entry>(edited[type].map((e) => [e.name, e]));
    let list: Entry[] = [...now[type]];
    for (const [name, e] of is) {
      const before = was.get(name);
      if (!before) {
        if (candidates && !candidates[type].includes(name)) dropped.push(name);
        else if (!list.some((x) => x.name === name)) list.push(e);
      } else if (before.label !== e.label) {
        list = list.map((x) => (x.name === name ? { ...x, label: e.label } : x));
      }
    }
    for (const name of was.keys()) if (!is.has(name)) list = list.filter((x) => x.name !== name);
    out[type] = list;
  }
  if (JSON.stringify(edited.jdbc ?? null) !== JSON.stringify(opened.jdbc ?? null)) out.jdbc = edited.jdbc;
  return { list: out, dropped };
}
