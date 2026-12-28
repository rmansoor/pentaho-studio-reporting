/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { PSEUDO, currentLanguage, format, pseudo, type Catalog, type Language } from '@studio/common/lib/i18n';
import { en, quickTexts } from '../i18n/quick';

/** Why a report doesn't open in Quick (CWBA-384). `kind` and `name` say what it is about; `text` is the server's English. */
export interface QuickReason {
  code: string;
  kind?: string | null;
  name?: string | null;
  text: string;
}

/** How a report opens (CWBA-383). The server leaves it out while Quick settings in a .prpt are off. */
export interface QuickMode {
  mode: 'quick' | 'designer';
  hasSettings: boolean;
  reasons: QuickReason[];
}

export type EditorMode = 'quick' | 'designer';

/** With another data source or query the Quick settings are for the old one: Quick can't be used at all. */
export const dataChanged = (q: QuickMode) => q.reasons.some((r) => r.code === 'data');
/** Is there a Quick side to switch to? */
export const hasQuick = (q: QuickMode | undefined): q is QuickMode => !!q?.hasSettings && !dataChanged(q);
export const startMode = (q: QuickMode | undefined): EditorMode => (hasQuick(q) ? q.mode : 'designer');

/** A text of `reason` in a language, English where it has none; undefined for a code or kind this version doesn't know. */
function reasonPart(lang: Language, path: string[], values: Record<string, string>): string | undefined {
  const find = (c: Catalog | undefined) => {
    let node: Catalog | string | undefined = c;
    for (const p of path) node = node === undefined || typeof node === 'string' || !Object.hasOwn(node, p) ? undefined : node[p];
    return typeof node === 'string' && node ? node : undefined;
  };
  const english = find(en.reason as Catalog);
  if (english === undefined) return undefined;
  return format(lang === PSEUDO ? pseudo(english) : find(quickTexts.others[lang]?.reason as Catalog | undefined) ?? english, values);
}

/** A reason in the user's language (or `lang`); the server's own text for a code or kind this version doesn't know. */
export function reasonText(r: QuickReason, lang: Language = currentLanguage()): string {
  const whole = reasonPart(lang, ['whole', r.code], {});
  if (whole) return whole;
  const kind = r.kind ? reasonPart(lang, ['kind', r.kind, r.name ? 'named' : 'some'], { name: r.name ?? '' }) : undefined;
  const what = kind === undefined ? undefined : reasonPart(lang, ['what', r.code], { what: kind });
  return what ?? r.text;
}
