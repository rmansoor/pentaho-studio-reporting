/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, it } from 'vitest';
import type { ReportSpec } from '@studio/common/lib/types';
import type { ReportLine } from '@studio/common/report/reportModel';
import { columnSample } from './ColumnRules';

it('previews a quick report’s rules on the first group, with the column’s format (CWBA-382)', () => {
  const spec = { groups: [{ caption: 'Region', showSummary: true }], columns: [{ id: 'n', dataType: 'STRING' }, { id: 'p', dataType: 'NUMERIC', format: { category: 'percent', decimals: 1 } }], options: {} } as unknown as ReportSpec;
  const lines: ReportLine[] = [
    { kind: 'group-head', depth: 0, label: 'South', values: [] }, { kind: 'data', depth: 1, values: ['A', 0.2] }, { kind: 'data', depth: 1, values: ['B', null] },
    { kind: 'group-head', depth: 0, label: 'West', values: [] }, { kind: 'data', depth: 1, values: ['C', 0.4] },
  ];
  const s = columnSample(spec, lines, spec.columns[1])!;
  expect(s.rows.map((r) => [r.label, r.value])).toEqual([['A', 0.2], ['B', null]]);
  expect(s.rows[0].text).toBe('20.0%');
  expect(s.note).toBe('The first of 2 groups');
  expect(columnSample(spec, [], spec.columns[1])).toBeNull();
});
