/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { missingTexts, placeholderMismatches, pseudo, resetLanguage, type Catalog } from '@studio/common/lib/i18n';
import { reasonText } from '../designer/quickMode';
import { designerTexts } from './designer';
import { elementsTexts } from './elements';
import { propertiesTexts } from './properties';
import { quickTexts } from './quick';
import { reportTexts } from './report';
import { reportEditorsTexts } from './reportEditors';
import { sourcesTexts } from './sources';
import { styleNamesTexts } from './styleNames';
import { assistantTexts } from './assistant';

/* CWBA-54: every Studio Reporting text in every language, with the English one's placeholders. */

const AREAS = {
  report: reportTexts,
  reportEditors: reportEditorsTexts,
  designer: designerTexts,
  properties: propertiesTexts,
  sources: sourcesTexts,
  elements: elementsTexts,
  quick: quickTexts,
  styleNames: styleNamesTexts,
  assistant: assistantTexts,
};
const LANGUAGES = ['de', 'es', 'fr', 'zh-CN'];
// every language file, to check its review mark
const FILES = import.meta.glob<{ reviewed: boolean }>('./*/*.ts', { eager: true });

const leaves = (c: Catalog): string[] => Object.values(c).flatMap((v) => (typeof v === 'string' ? [v] : leaves(v)));

/** The first text's key, "a.b.c". */
const firstKey = (c: Catalog): string => {
  const [k, v] = Object.entries(c)[0]!;
  return typeof v === 'string' ? k : `${k}.${firstKey(v)}`;
};

afterEach(() => resetLanguage('en'));

describe('Studio Reporting texts (CWBA-54)', () => {
  for (const [area, t] of Object.entries(AREAS)) {
    for (const language of LANGUAGES) {
      it(`${area} has every text in ${language}, with the same placeholders`, () => {
        const other = t.others[language] as Catalog | undefined;
        expect(other).toBeDefined();
        expect(missingTexts(t.en, other!)).toEqual([]);
        expect(placeholderMismatches(t.en, other!)).toEqual([]);
      });
    }
  }

  it('never shows a story id to people (CWBA-1277)', () => {
    for (const [area, t] of Object.entries(AREAS)) {
      for (const c of [t.en, ...LANGUAGES.map((l) => t.others[l] as Catalog | undefined)]) {
        if (!c) continue;
        const shown = leaves(c).filter((v) => /\b(RD|CWBA|CWDI)-\d+/.test(v));
        expect([area, shown]).toEqual([area, []]);
      }
    }
  });

  it('has one file per area and language, each marked as a machine translation not yet reviewed', () => {
    const expected = LANGUAGES.flatMap((l) => Object.keys(AREAS).map((a) => `./${l}/${a}.ts`)).sort();
    expect(Object.keys(FILES).sort()).toEqual(expected);
    for (const [file, m] of Object.entries(FILES)) expect([file, m.reviewed]).toEqual([file, false]);
  });

  it('uses typographic apostrophes in translations', () => {
    for (const t of Object.values(AREAS)) {
      for (const language of LANGUAGES) expect(leaves(t.others[language]!).filter((s) => s.includes("'"))).toEqual([]);
    }
  });

  it('shows the pseudo-locale made from English', () => {
    resetLanguage('qps');
    expect(quickTexts('rebuildGo')).toBe(pseudo('Rebuild'));
    expect(quickTexts('more', { count: 2 })).toBe(pseudo('and {count} more').replace('{count}', '2'));
    expect(reasonText({ code: 'data', text: 'x' })).toBe(pseudo('The data source or query was changed'));
    for (const t of Object.values(AREAS)) {
      const path = firstKey(t.en);
      expect(t(path as never)).toMatch(/^⟦.*⟧$/);
    }
  });

  it('switches language at once, and falls back to English for languages without texts', () => {
    resetLanguage('fr-FR');
    expect(quickTexts('rebuildGo')).toBe('Refaire');
    resetLanguage('de-DE');
    expect(quickTexts('both', { count: 2, list: 'x' })).toBe('2 Bearbeitungen aus dem Entwurfsmodus bleiben, obwohl der Schnellmodus dasselbe geändert hat: x');
    expect(reasonText({ code: 'moved', kind: 'column', name: 'Paid %', text: 'x' })).toBe('Verschoben oder in der Größe geändert: die Spalte „Paid %“');
    resetLanguage('zh-CN');
    expect(quickTexts('cancel')).toBe('取消');
    resetLanguage('ja');
    expect(quickTexts('rebuildGo')).toBe('Rebuild');
  });

  it('counts with plurals in English', () => {
    expect(quickTexts('both', { count: 1, list: 'a' })).toBe('One edit made in Designer stays, although Quick changed the same thing: a');
    expect(quickTexts('both', { count: 3, list: 'a' })).toBe('3 edits made in Designer stay, although Quick changed the same things: a');
  });
});
