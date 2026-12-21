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
    style: 'Look: {}', rule: 'Conditional formatting: {}', format: 'Number or date format: {}', chart: 'Chart settings: {}', property: 'Setting: {}',
  },
  de: {
    added: 'Etwas wurde hinzugefügt: {}', deleted: 'Gelöscht: {}', moved: 'Verschoben oder in der Größe geändert: {}', order: 'Die Reihenfolge wurde geändert: {}', type: 'Der Typ wurde geändert: {}',
    content: 'Der Inhalt wurde geändert: {}', function: 'Geändert: {}', parameter: 'Geändert: {}',
    style: 'Aussehen: {}', rule: 'Bedingte Formatierung: {}', format: 'Zahlen- oder Datumsformat: {}', chart: 'Diagrammeinstellungen: {}', property: 'Einstellung: {}',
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
    editedTitle: 'The layout was edited by hand.', edited: 'Quick can still change its filters, parameters, sorting and formats.',
    why: 'What was changed', more: (n: number) => `and ${n} more`, dismiss: 'Dismiss',
    gone: 'Quick isn’t available for this report.',
    inQuick: 'You see Quick’s own layout here; Preview shows the report as it is. For new fields or groups, use Designer.',
    limited: 'This layout was edited by hand. Here you can change fields, filters, parameters, sorting and formats. For everything else, use Designer.',
    openDesigner: 'Open Designer', rebuild: 'Rebuild the layout…',
    nowEdited: 'The layout is now edited by hand.', nowText: 'In Quick, you can still change fields, filters, parameters, sorting and formats. Change groups, totals and the layout here in Designer.',
    did: { added: 'You added {}.', deleted: 'You deleted {}.', moved: 'You moved {}.' }, undoIt: { added: 'Undo adding it', deleted: 'Undo deleting it', moved: 'Undo the move' }, keepIt: 'Keep it',
    rebuildTitle: 'Rebuild the layout?', rebuildText: 'Quick makes the layout again from its own settings. All Quick options are available again.',
    youLose: 'You lose these changes', youKeep: 'You keep', keepList: ['Fields, groups, filters, totals and conditional formatting', 'Fonts, colors, column widths and alignment'],
    nothingLost: 'Nothing that was done by hand is lost.', rebuildUndo: 'Undo brings your layout back until you close the report.', cancel: 'Cancel', rebuildGo: 'Rebuild', rebuilding: 'Comparing the layouts…',
    updating: 'Updating the report…', loading: 'Reading the Quick settings…', refused: 'Not changed: ',
    lostTitle: 'This change loses edits made in Designer', lostText: 'They have no place in the report any more:', keep: 'Don’t change', goOn: 'Change anyway',
    dataTitle: 'Quick can’t be used after this change', dataText: 'The Quick settings are for the present data sources, queries and sub-reports. The next save removes them from the report. Until you close the report, undo brings Quick back.',
    dataFailed: 'Undo won’t bring back Quick for this report.',
    both: (n: number) => (n === 1 ? 'One edit made in Designer stays, although Quick changed the same thing: ' : `${n} edits made in Designer stay, although Quick changed the same things: `),
  },
  de: {
    modes: 'Bearbeitungsmodus', quick: 'Quick', designer: 'Designer',
    editedTitle: 'Das Layout wurde von Hand bearbeitet.', edited: 'In Quick können Sie weiterhin Filter, Parameter, Sortierung und Formate ändern.',
    why: 'Was geändert wurde', more: (n: number) => `und ${n} weitere`, dismiss: 'Schließen',
    gone: 'Quick ist für diesen Bericht nicht verfügbar.',
    inQuick: 'Hier sehen Sie das Layout von Quick; die Vorschau zeigt den Bericht, wie er ist. Neue Felder oder Gruppen fügen Sie im Designer hinzu.',
    limited: 'Dieses Layout wurde von Hand bearbeitet. Hier können Sie Felder, Filter, Parameter, Sortierung und Formate ändern. Für alles andere verwenden Sie den Designer.',
    openDesigner: 'Im Designer öffnen', rebuild: 'Layout neu erstellen…',
    nowEdited: 'Das Layout ist jetzt von Hand bearbeitet.', nowText: 'In Quick können Sie weiterhin Felder, Filter, Parameter, Sortierung und Formate ändern. Gruppen, Summen und das Layout ändern Sie hier im Designer.',
    did: { added: 'Sie haben {} hinzugefügt.', deleted: 'Sie haben {} gelöscht.', moved: 'Sie haben {} verschoben.' }, undoIt: { added: 'Hinzufügen rückgängig machen', deleted: 'Löschen rückgängig machen', moved: 'Verschieben rückgängig machen' }, keepIt: 'Beibehalten',
    rebuildTitle: 'Layout neu erstellen?', rebuildText: 'Quick erstellt das Layout aus seinen eigenen Einstellungen neu. Danach sind alle Quick-Möglichkeiten wieder verfügbar.',
    youLose: 'Diese Änderungen gehen verloren', youKeep: 'Sie behalten', keepList: ['Felder, Gruppen, Filter, Summen und bedingte Formatierung', 'Schriften, Farben, Spaltenbreiten und Ausrichtung'],
    nothingLost: 'Es geht nichts verloren, was von Hand gemacht wurde.', rebuildUndo: 'Bis Sie den Bericht schließen, bringt Rückgängig Ihr Layout zurück.', cancel: 'Abbrechen', rebuildGo: 'Neu erstellen', rebuilding: 'Die Layouts werden verglichen…',
    updating: 'Der Bericht wird aktualisiert…', loading: 'Die Quick-Einstellungen werden gelesen…', refused: 'Nicht geändert: ',
    lostTitle: 'Bei dieser Änderung gehen Bearbeitungen aus dem Designer verloren', lostText: 'Sie haben im Bericht keinen Platz mehr:', keep: 'Nicht ändern', goOn: 'Trotzdem ändern',
    dataTitle: 'Nach dieser Änderung ist Quick nicht mehr verfügbar', dataText: 'Die Quick-Einstellungen gehören zu den jetzigen Datenquellen, Abfragen und Unterberichten. Beim nächsten Speichern werden sie aus dem Bericht entfernt. Bis Sie den Bericht schließen, bringt Rückgängig Quick zurück.',
    dataFailed: 'Rückgängig bringt Quick für diesen Bericht nicht zurück.',
    both: (n: number) => (n === 1 ? 'Eine Bearbeitung aus dem Designer bleibt, obwohl Quick dasselbe geändert hat: ' : `${n} Bearbeitungen aus dem Designer bleiben, obwohl Quick dasselbe geändert hat: `),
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
