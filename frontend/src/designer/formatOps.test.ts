/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerElement } from './designerApi';
import { apply } from './ops';
import { formatOps } from './PropertySheet';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const field = (id: string, core: Record<string, string>): DesignerElement => ({ id, type: 'number-field', attributes: { [CORE]: core }, styles: {}, attributeExpressions: {}, styleExpressions: {} });

describe('the number format dialog’s answer (CWBA-382, found in the server check)', () => {
  it('confirmed without a change: the document stays as it is, an empty null-value included', () => {
    const f = field('r.0.0', { 'format-string': '#,##0', 'null-value': '' });
    expect(formatOps([f], 'format-string', '#,##0', '')).toEqual([]);
  });

  it('a new pattern changes only the pattern; the empty text stays', () => {
    const f = field('r.0.0', { 'format-string': '#,##0', 'null-value': '' });
    const doc = { path: '/a.prpt', report: { ...field('r', {}), type: 'master-report', children: [f] } } as never;
    const ops = formatOps([f], 'format-string', '#,##0.00', '');
    expect(ops).toEqual([{ kind: 'attribute', id: 'r.0.0', ns: CORE, name: 'format-string', value: '#,##0.00' }]);
    const after = apply(doc, { kind: 'batch', ops }).doc as unknown as { report: DesignerElement };
    expect(after.report.children![0].attributes[CORE]).toEqual({ 'format-string': '#,##0.00', 'null-value': '' });
  });

  it('a text that wasn’t set stays not set; a typed text is set, and cleared only when it had one', () => {
    const none = field('a', { 'format-string': '0' });
    const typed = field('b', { 'format-string': '0', 'null-value': 'n/a' });
    expect(formatOps([none], 'format-string', '0', '')).toEqual([]);
    expect(formatOps([none], 'format-string', '0', '-')).toEqual([{ kind: 'attribute', id: 'a', ns: CORE, name: 'null-value', value: '-' }]);
    expect(formatOps([typed], 'format-string', '0', '')).toEqual([{ kind: 'attribute', id: 'b', ns: CORE, name: 'null-value', value: undefined }]);
  });
});
