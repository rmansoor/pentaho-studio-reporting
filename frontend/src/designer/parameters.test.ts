/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, ReportParameter } from './designerApi';
import { apply } from './ops';
import { CORE, LIST, PLAIN, arrayType, attr, defaultFrom, defaultText, defaultsFrom, elementType, newParameter, parametersReason, withAttr } from './parameters';

const line: ReportParameter = { name: 'line', class: LIST, valueType: '[Ljava.lang.String;', mandatory: false, defaultValue: 'Classic Cars,Planes', query: 'productlines', keyColumn: 'PRODUCTLINE', textColumn: 'PRODUCTLINE', multiSelect: true, strict: true, attributes: { [CORE]: { label: 'Line', 'parameter-render-type': 'togglebutton' } } };
const start: ReportParameter = { name: 'startDate', class: PLAIN, valueType: 'java.util.Date', mandatory: false, defaultValue: '2003-01-01T00:00:00.000-0500', attributes: { [CORE]: { label: 'Start Date' } } };

describe('parameter editor model', () => {
  it('reads value types and default values', () => {
    expect(elementType('[Ljava.lang.String;')).toEqual({ type: 'java.lang.String', multi: true });
    expect(elementType('java.util.Date')).toEqual({ type: 'java.util.Date', multi: false });
    expect(arrayType('java.lang.Integer')).toBe('[Ljava.lang.Integer;');
    expect(defaultText({ ...line, defaultValue: { $array: ['A', 'B'] } })).toBe('A\nB');
    expect(defaultFrom('a, b')).toBe('a, b');
    expect(defaultFrom('')).toBeNull();
  });

  it('changes only the default values whose lines change', () => {
    const before = ['Glucose, fasting', 'Hemoglobin A1c', ' two\nlines ', null, 'a "quoted" one'];
    const text = defaultText({ ...line, defaultValue: { $array: before } });
    expect(text.split('\n')).toEqual(['Glucose, fasting', 'Hemoglobin A1c', ' two\u23celines ', '(empty)', 'a "quoted" one']);
    expect(defaultsFrom(text, before)).toEqual({ $array: before });
    expect(defaultsFrom(`${text}\n Bilirubin, total \n\n`, before)).toEqual({ $array: [...before, 'Bilirubin, total'] });
    expect(defaultsFrom(text.replace('Hemoglobin A1c\n', ''), before)).toEqual({ $array: before.filter((v) => v !== 'Hemoglobin A1c') });
    expect(defaultsFrom('', before)).toBeNull();
  });

  it('sets and clears core attributes', () => {
    const p = withAttr(line, 'hidden', 'true');
    expect(attr(p, 'hidden')).toBe('true');
    expect(attr(withAttr(p, 'hidden', null), 'hidden')).toBeNull();
    expect(attr(p, 'label')).toBe('Line');
  });

  it('checks the list as the server does', () => {
    const qs = ['productlines', 'Query 1'];
    expect(parametersReason([line, start], qs)).toBeNull();
    expect(parametersReason([line, { ...start, name: 'line' }], qs)).toContain('Two parameters');
    expect(parametersReason([{ ...line, query: 'nope' }], qs)).toContain('query');
    expect(parametersReason([{ ...line, multiSelect: false }], qs)).toContain('several values');
    expect(parametersReason([{ ...start, valueType: 'java.lang.Runtime' }], qs)).toContain('value type');
    expect(parametersReason([withAttr(start, 'parameter-visible-items', '0')], qs)).toContain('visible items');
    expect(parametersReason([{ ...start, name: '' }], qs)).toContain('needs a name');
    expect(parametersReason([withAttr(start, 'default-value-formula', '=SINGLEVALUEQUERY("q";"x")')], qs)).toContain('data source queries');
    expect(parametersReason([{ ...start, class: 'org.example.Other', valueType: 'x' }], qs)).toBeNull();
  });

  it('adds parameters with free names, and the edit is one undo step', () => {
    expect(newParameter('plain', ['Parameter1']).name).toBe('Parameter2');
    expect(newParameter('list', [], 'q').query).toBe('q');
    const doc = { version: 1, report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [] }, parameters: [line], bundle: [], opaqueValues: 0, path: '/a.prpt', fileVersion: null, lastModified: 0 } as DesignerDocument;
    const { doc: d, inverse } = apply(doc, { kind: 'parameters', parameters: [line, start] });
    expect(d.parameters.map((p) => p.name)).toEqual(['line', 'startDate']);
    expect(apply(d, inverse).doc.parameters.map((p) => p.name)).toEqual(['line']);
  });
});
