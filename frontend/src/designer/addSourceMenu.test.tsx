/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import type { MenuItem } from '@studio/common/components/ui';
import { addSourceItems, type AddSourceFlags, type SourceKind } from './addSourceMenu';

/** The menu as labels, with '|' for each separator. */
const shown = (items: MenuItem[]) => items.map((i) => (i.separator ? '|' : i.label));
const flags = (more: Partial<AddSourceFlags> = {}): AddSourceFlags => ({ admin: false, scripting: false, cda: false, ...more });

/* CWBA-1279: one Add data source menu in place of ten buttons, grouped by separators. */
describe('the Add data source menu (CWBA-1279)', () => {
  it('a report author sees the server, file and in-report kinds, in groups', () => {
    expect(shown(addSourceItems(flags(), () => {}))).toEqual(['SQL', 'Metadata', 'OLAP (Mondrian)', '|', 'XML', '|', 'Table', 'Sequence', 'External']);
  });

  it('offers CDA only where the CDA plugin is installed', () => {
    expect(shown(addSourceItems(flags({ cda: true }), () => {}))).toEqual(['SQL', 'Metadata', 'OLAP (Mondrian)', '|', 'XML', 'CDA', '|', 'Table', 'Sequence', 'External']);
    expect(shown(addSourceItems(flags({ cda: false, admin: true }), () => {}))).not.toContain('CDA');
  });

  it('administrators also add PDI, and scriptable sources while scripting is allowed', () => {
    expect(shown(addSourceItems(flags({ admin: true }), () => {})).slice(-2)).toEqual(['|', 'PDI transformation']);
    expect(shown(addSourceItems(flags({ admin: true, scripting: true }), () => {})).slice(-3)).toEqual(['|', 'Scriptable', 'PDI transformation']);
    // scripting allowed is never enough without being an administrator
    expect(shown(addSourceItems(flags({ scripting: true }), () => {}))).not.toContain('Scriptable');
  });

  it('each item says what it is and picks its kind', () => {
    const pick = vi.fn<(k: SourceKind) => void>();
    const items = addSourceItems(flags({ admin: true, scripting: true, cda: true }), pick).filter((i) => !i.separator);
    expect(items).toHaveLength(10);
    for (const i of items) {
      expect(i.hint, i.label).toBeTruthy();
      i.onSelect!();
    }
    expect(pick.mock.calls.map((c) => c[0])).toEqual(['sql', 'metadata', 'olap', 'xml', 'cda', 'table', 'sequence', 'external', 'script', 'pdi']);
  });
});
