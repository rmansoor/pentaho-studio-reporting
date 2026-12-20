import { useEffect, useState } from 'react';
import { CONTEXT } from '@studio/common/lib/api';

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
export type Language = 'en' | 'de';

/** With another data source or query the Quick settings are for the old one: Quick can't be used at all. */
export const dataChanged = (q: QuickMode) => q.reasons.some((r) => r.code === 'data');
/** Is there a Quick side to switch to? */
export const hasQuick = (q: QuickMode | undefined): q is QuickMode => !!q?.hasSettings && !dataChanged(q);
export const startMode = (q: QuickMode | undefined): EditorMode => (hasQuick(q) ? q.mode : 'designer');

const KINDS: Record<Language, Record<string, [string, string]>> = {
  // without a name, with a name
  en: {
    column: ['a column', 'the column “{}”'], group: ['a group', 'the group “{}”'], chart: ['a chart', 'the chart “{}”'], 'sub-report': ['a sub-report', 'the sub-report “{}”'],
    details: ['the detail row', 'the detail row'], band: ['a band', 'a band'], report: ['the report', 'the report'], function: ['a function', 'the function “{}”'], parameter: ['a parameter', 'the parameter “{}”'],
  },
  de: {
    column: ['eine Spalte', 'die Spalte „{}“'], group: ['eine Gruppe', 'die Gruppe „{}“'], chart: ['ein Diagramm', 'das Diagramm „{}“'], 'sub-report': ['ein Unterbericht', 'der Unterbericht „{}“'],
    details: ['die Detailzeile', 'die Detailzeile'], band: ['ein Bereich', 'ein Bereich'], report: ['der Bericht', 'der Bericht'], function: ['eine Funktion', 'die Funktion „{}“'], parameter: ['ein Parameter', 'der Parameter „{}“'],
  },
};

const WHAT: Record<Language, Record<string, string>> = {
  en: {
    added: 'Something was added: {}', deleted: 'Deleted: {}', moved: 'Moved or resized: {}', order: 'The order was changed: {}', type: 'The type was changed: {}',
    content: 'What it shows was changed: {}', function: 'Changed: {}', parameter: 'Changed: {}',
  },
  de: {
    added: 'Etwas wurde hinzugefügt: {}', deleted: 'Gelöscht: {}', moved: 'Verschoben oder in der Größe geändert: {}', order: 'Die Reihenfolge wurde geändert: {}', type: 'Der Typ wurde geändert: {}',
    content: 'Der Inhalt wurde geändert: {}', function: 'Geändert: {}', parameter: 'Geändert: {}',
  },
};

const WHOLE: Record<Language, Record<string, string>> = {
  en: {
    data: 'The data source or query was changed', 'no-settings': 'This report wasn’t made in Quick', 'unreadable-settings': 'The Quick settings in this report can’t be read',
    'newer-version': 'The Quick settings were written by a newer version',
  },
  de: {
    data: 'Die Datenquelle oder Abfrage wurde geändert', 'no-settings': 'Dieser Bericht wurde nicht in Quick erstellt', 'unreadable-settings': 'Die Quick-Einstellungen in diesem Bericht sind nicht lesbar',
    'newer-version': 'Die Quick-Einstellungen stammen aus einer neueren Version',
  },
};

/** A reason in the user's language; the server's own text for a code or kind this version doesn't know. */
export function reasonText(r: QuickReason, lang: Language): string {
  const whole = WHOLE[lang][r.code];
  if (whole) return whole;
  const kind = r.kind ? KINDS[lang][r.kind] : undefined;
  const what = WHAT[lang][r.code];
  // a function: the name may hold anything, also what a replacement pattern would read
  return what && kind ? what.replace('{}', () => kind[r.name ? 1 : 0].replace('{}', () => r.name ?? '')) : r.text;
}

export const TEXTS = {
  en: {
    modes: 'Editing mode', quick: 'Quick', designer: 'Designer',
    editedTitle: 'The layout was edited by hand.', edited: 'Change it here in Designer.',
    why: 'What was changed', more: (n: number) => `and ${n} more`, dismiss: 'Dismiss',
    gone: 'Quick isn’t available for this report.',
    preview: 'This is how the report looks now. To change it, use Designer.', toDesigner: 'Open in Designer',
  },
  de: {
    modes: 'Bearbeitungsmodus', quick: 'Quick', designer: 'Designer',
    editedTitle: 'Das Layout wurde von Hand bearbeitet.', edited: 'Ändern Sie es hier im Designer.',
    why: 'Was geändert wurde', more: (n: number) => `und ${n} weitere`, dismiss: 'Schließen',
    gone: 'Quick ist für diesen Bericht nicht verfügbar.',
    preview: 'So sieht der Bericht jetzt aus. Zum Ändern verwenden Sie den Designer.', toDesigner: 'Im Designer öffnen',
  },
} satisfies Record<Language, unknown>;

const languageOf = (locale: string): Language => (/^de\b/i.test(locale.replace('_', '-')) ? 'de' : 'en');

/** The user's language on the server, as the Helix bar reads it; the browser's if it can't be read. */
export function useLanguage(wanted: boolean): Language {
  const [language, setLanguage] = useState<Language>(() => languageOf(navigator.language));
  useEffect(() => {
    if (!wanted) return;
    let on = true;
    fetch(`${CONTEXT}/api/system/locale`, { credentials: 'same-origin' })
      .then((r) => (r.ok ? r.text() : ''))
      .then((s) => s.trim())
      .then((locale) => { if (on && /^[a-z]{2}([_-]\w+)*$/i.test(locale)) setLanguage(languageOf(locale)); }, () => {});
    return () => { on = false; };
  }, [wanted]);
  return language;
}
