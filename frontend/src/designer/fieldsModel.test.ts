/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement, ElementTypeInfo } from './designerApi';
import { detailsHeaderFor, elementTypeFor, fieldDropOps } from './fieldsModel';
import { History } from './ops';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (id: string, type: string, children?: DesignerElement[]): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}) });
const t = (name: string, attributes = {}): ElementTypeInfo => ({ name, label: name, hidden: false, container: false, insertable: true, defaults: { attributes, styles: { 'min-width': '100.0', 'min-height': '20.0' } } });
const TYPES = [t('label', { [CORE]: { value: 'Label' } }), t('text-field'), t('number-field'), t('date-field')];
function doc(): DesignerDocument {
  return {
    version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
    report: el('r', 'master-report', [
      el('r.0', 'report-header', []),
      el('r.1', 'relational-group', [el('r.1.0', 'group-header', []), el('r.1.1', 'group-data-body', [el('r.1.1.0', 'details-header', []), el('r.1.1.1', 'itemband', [])])]),
    ]),
  };
}

describe('the field element for a column', () => {
  it('a number column becomes a number field; a date a date field; the rest text fields', () => {
    expect(['java.lang.Integer', 'java.math.BigDecimal', 'java.lang.Double', 'java.lang.Long'].map(elementTypeFor)).toEqual(Array(4).fill('number-field'));
    expect(['java.util.Date', 'java.sql.Timestamp', 'java.sql.Date', 'java.time.LocalDate'].map(elementTypeFor)).toEqual(Array(4).fill('date-field'));
    expect(['java.lang.String', 'java.lang.Boolean', 'java.lang.Object'].map(elementTypeFor)).toEqual(Array(3).fill('text-field'));
  });
});

describe('dropping a field', () => {
  it('onto a band: the matching field with the palette defaults and the field name, where it was dropped', () => {
    const d = doc();
    const r = fieldDropOps({ name: 'AMOUNT', type: 'java.math.BigDecimal', source: 'table' }, d, d.report.children![0], { x: 40, y: 3 }, TYPES)!;
    expect(r.ops).toHaveLength(1);
    expect(r.ops[0]).toMatchObject({ kind: 'insert', parent: 'r.0', element: { id: r.id, type: 'number-field', attributes: { [CORE]: { field: 'AMOUNT' } }, styles: { x: '40', y: '3', 'min-width': '100.0' } } });
  });

  it('onto the details band: also a header label (its label, else its name) above it, in one undo step', () => {
    const d = doc();
    const details = d.report.children![1].children![1].children![1];
    expect(detailsHeaderFor(d.report, details)?.id).toBe('r.1.1.0');
    const r = fieldDropOps({ name: 'ORDERDATE', type: 'java.sql.Timestamp', source: 'table', label: 'Order date' }, d, details, { x: 120, y: 2 }, TYPES)!;
    expect(r.ops.map((o) => (o.kind === 'insert' ? [o.parent, o.element.type] : null))).toEqual([['r.1.1.1', 'date-field'], ['r.1.1.0', 'label']]);
    expect(r.ops[1]).toMatchObject({ element: { attributes: { [CORE]: { value: 'Order date' } }, styles: { x: '120', y: '0' } } });
    const h = new History(d);
    h.do({ kind: 'batch', ops: r.ops });
    expect(h.doc.report.children![1].children![1].children!.map((b) => b.children!.length)).toEqual([1, 1]);
    h.undo();
    expect(h.dirty).toBe(false);
  });

  it('onto another band: no header label', () => {
    const d = doc();
    expect(fieldDropOps({ name: 'NAME', type: 'java.lang.String', source: 'table' }, d, d.report.children![1].children![0], { x: 0, y: 0 }, TYPES)!.ops).toHaveLength(1);
  });
});
