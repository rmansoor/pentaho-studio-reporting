/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument } from './designerApi';
import { sendable } from './crosstab';
import { hasQuick, reasonText, startMode, type QuickMode, type QuickReason } from './quickMode';

const q = (mode: QuickMode['mode'], hasSettings: boolean, ...codes: string[]): QuickMode => ({ mode, hasSettings, reasons: codes.map((code) => ({ code, text: code })) });

describe('how a report opens (CWBA-383)', () => {
  it('as the server says, and always in Designer without usable Quick settings', () => {
    expect(startMode(q('quick', true))).toBe('quick');
    expect(startMode(q('designer', true, 'moved'))).toBe('designer');
    expect(hasQuick(q('designer', true, 'moved'))).toBe(true);
    for (const none of [undefined, q('designer', false, 'no-settings'), q('quick', false), q('designer', true, 'moved', 'data')]) {
      expect(hasQuick(none)).toBe(false);
      expect(startMode(none)).toBe('designer');
    }
  });

  it('says why in both languages', () => {
    const r: QuickReason = { code: 'moved', kind: 'column', name: 'Paid %', text: 'x' };
    expect(reasonText(r, 'en')).toBe('Moved or resized: the column “Paid %”');
    expect(reasonText(r, 'de')).toBe('Verschoben oder in der Größe geändert: die Spalte „Paid %“');
    expect(reasonText({ code: 'order', kind: 'details', name: null, text: 'x' }, 'en')).toBe('The order was changed: the detail row');
    expect(reasonText({ ...r, name: '$& {}' }, 'en')).toBe('Moved or resized: the column “$& {}”');
  });

  it('uses the server’s text for what it doesn’t know, and before the server sends the kind', () => {
    expect(reasonText({ code: 'turned', kind: 'column', text: 'A column was turned' }, 'de')).toBe('A column was turned');
    expect(reasonText({ code: 'moved', text: 'Paid was moved or resized' }, 'en')).toBe('Paid was moved or resized');
  });

  it('isn’t sent back with the report', () => {
    const doc = { path: '/a.prpt', report: { id: 'r', type: 'master-report' }, quick: q('quick', true) } as unknown as DesignerDocument;
    expect(sendable(doc)).toEqual({ path: '/a.prpt', report: { id: 'r', type: 'master-report' } });
  });
});
