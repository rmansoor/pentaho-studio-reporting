/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { texts } from '@studio/common/lib/i18n';
import { quick as de } from './de/quick';
import { quick as es } from './es/quick';
import { quick as fr } from './fr/quick';
import { quick as zhCN } from './zh-CN/quick';

/**
 * The texts of Quick inside the one report editor (CWBA-383/384, CWBA-54): the mode switch, the banners and dialogs about
 * edits made by hand, and why a report doesn't open in Quick. `reason` is keyed by the server's codes and kinds.
 */
export const en = {
  modes: 'Editing mode',
  quick: 'Quick',
  designer: 'Designer',
  editedTitle: 'The layout was edited by hand.',
  edited: 'Quick can still change its filters, parameters, sorting and formats.',
  why: 'What was changed',
  more: 'and {count} more',
  dismiss: 'Dismiss',
  gone: 'Quick isn’t available for this report.',
  inQuick: 'You see Quick’s own layout here; Preview shows the report as it is. For new fields or groups, use Designer.',
  limited: 'This layout was edited by hand. Here you can change fields, filters, parameters, sorting and formats. For everything else, use Designer.',
  readOnly: 'You can read this report but not change it. It is shown as it is saved.',
  keptHeadings: "This report was saved before headings followed the reader's language. These headings stay as saved for every reader: {names}.",
  keptUseModel: "Use the model's names",
  keptKeep: "Keep them",
  openDesigner: 'Open Designer',
  rebuild: 'Rebuild the layout…',
  nowEdited: 'The layout is now edited by hand.',
  nowText: 'In Quick, you can still change fields, filters, parameters, sorting and formats. Change groups, totals and the layout here in Designer.',
  did: { added: 'You added “{name}”.', deleted: 'You deleted “{name}”.', moved: 'You moved “{name}”.' },
  undoIt: { added: 'Undo adding it', deleted: 'Undo deleting it', moved: 'Undo the move' },
  keepIt: 'Keep it',
  rebuildTitle: 'Rebuild the layout?',
  rebuildText: 'Quick makes the layout again from its own settings. All Quick options are available again.',
  youLose: 'You lose these changes',
  youKeep: 'You keep',
  keepList: { fields: 'Fields, groups, filters, totals and conditional formatting', look: 'Fonts, colors, column widths and alignment' },
  nothingLost: 'Nothing that was done by hand is lost.',
  rebuildUndo: 'Undo brings your layout back until you close the report.',
  cancel: 'Cancel',
  rebuildGo: 'Rebuild',
  rebuilding: 'Comparing the layouts…',
  updating: 'Updating the report…',
  loading: 'Reading the Quick settings…',
  loadingModel: 'Loading data model…',
  refused: 'Not changed: {message}',
  lostTitle: 'This change loses edits made in Designer',
  lostText: 'They have no place in the report any more:',
  keep: 'Don’t change',
  goOn: 'Change anyway',
  dataTitle: 'Quick can’t be used after this change',
  dataText: 'The Quick settings are for the present data sources, queries and sub-reports. The next save removes them from the report. Until you close the report, undo brings Quick back.',
  dataFailed: 'Undo won’t bring back Quick for this report.',
  both: '{count, plural, one {One edit made in Designer stays, although Quick changed the same thing: {list}} other {# edits made in Designer stay, although Quick changed the same things: {list}}}',
  reason: {
    /** a kind without a name, and with one */
    kind: {
      column: { some: 'a column', named: 'the column “{name}”' },
      group: { some: 'a group', named: 'the group “{name}”' },
      chart: { some: 'a chart', named: 'the chart “{name}”' },
      'sub-report': { some: 'a sub-report', named: 'the sub-report “{name}”' },
      details: { some: 'the detail row', named: 'the detail row' },
      band: { some: 'a band', named: 'a band' },
      report: { some: 'the report', named: 'the report' },
      function: { some: 'a function', named: 'the function “{name}”' },
      parameter: { some: 'a parameter', named: 'the parameter “{name}”' },
    },
    what: {
      added: 'Something was added: {what}',
      deleted: 'Deleted: {what}',
      moved: 'Moved or resized: {what}',
      order: 'The order was changed: {what}',
      type: 'The type was changed: {what}',
      content: 'What it shows was changed: {what}',
      function: 'Changed: {what}',
      parameter: 'Changed: {what}',
      style: 'Look: {what}',
      rule: 'Conditional formatting: {what}',
      format: 'Number or date format: {what}',
      chart: 'Chart settings: {what}',
      property: 'Setting: {what}',
    },
    whole: {
      data: 'The data source or query was changed',
      'no-settings': 'This report wasn’t made in Quick',
      'unreadable-settings': 'The Quick settings in this report can’t be read',
      'newer-version': 'The Quick settings were written by a newer version',
    },
  },
} as const;

export const quickTexts = texts(en, { de, es, fr, 'zh-CN': zhCN });
