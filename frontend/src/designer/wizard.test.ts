/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { ReportField } from './designerApi';
import { blocked, formatsFor, moved, placeable, request, unplaced, type WizardAnswers } from './wizard';

const fields: ReportField[] = [
  { name: 'REGION', type: 'java.lang.String', source: 'table' },
  { name: 'AMOUNT', type: 'java.math.BigDecimal', source: 'table', label: 'Amount' },
  { name: 'ORDERED', type: 'java.sql.Date', source: 'table' },
  { name: 'pRegion', type: 'java.lang.String', source: 'parameter' },
];
const answers = (over: Partial<WizardAnswers> = {}): WizardAnswers => ({ query: 'sales', groups: [], fields: [], ...over });

describe('report wizard (RD-12.2)', () => {
  it('places only the query columns, each once', () => {
    expect(placeable(fields).map((f) => f.name)).toEqual(['REGION', 'AMOUNT', 'ORDERED']);
    expect(unplaced(fields, answers({ groups: [{ field: 'REGION' }], fields: [{ field: 'ORDERED' }] })).map((f) => f.name)).toEqual(['AMOUNT']);
  });

  it('suggests formats by type', () => {
    expect(formatsFor('java.math.BigDecimal')).toContain('#,##0.00');
    expect(formatsFor('java.sql.Date')).toContain('yyyy-MM-dd');
    expect(formatsFor('java.lang.String')).toEqual([]);
  });

  it('moves groups and fields within their list', () => {
    expect(moved(['a', 'b', 'c'], 2, -1)).toEqual(['a', 'c', 'b']);
    expect(moved(['a', 'b'], 0, -1)).toEqual(['a', 'b']);
  });

  it('says why a step is not finished', () => {
    expect(blocked('data', answers({ query: '' }), fields)).toMatch(/query/);
    expect(blocked('layout', answers(), fields)).toMatch(/at least one field/);
    expect(blocked('layout', answers({ fields: [{ field: 'GONE' }] }), fields)).toMatch(/GONE/);
    expect(blocked('format', answers({ fields: [{ field: 'AMOUNT', width: 150 }] }), fields)).toMatch(/percentage/);
    expect(blocked('format', answers({ fields: [{ field: 'AMOUNT', width: 30 }] }), fields)).toBeNull();
  });

  it('sends the answers without empty texts', () => {
    expect(request(answers({ template: 'shipped:jade', groups: [{ field: 'REGION', label: '' }], fields: [{ field: 'AMOUNT', label: 'Total', onlyChanging: false, width: 30 }] })))
      .toEqual({ template: 'shipped:jade', query: 'sales', groups: [{ field: 'REGION' }], fields: [{ field: 'AMOUNT', label: 'Total', width: 30 }] });
    expect(request(answers({ fields: [{ field: 'AMOUNT' }] }))).not.toHaveProperty('template');
  });
});
