/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { importCsv } from './ImportDialog';

describe('PIR import report (CWBA-174)', () => {
  it('writes one CSV row per finding, quoted', () => {
    const csv = importCsv({
      imported: 1, failed: 1,
      files: [
        { file: '/a/Sales.prpti', status: 'imported', target: '/a/Sales.xtable', mapped: ['2 groups'], approximated: ['template "x"'], notMapped: [] },
        { file: '/a/b.prpti', status: 'failed', mapped: [], approximated: [], notMapped: ['not a PIR report'] },
      ],
    });
    const lines = csv.trim().split('\r\n');
    expect(lines[0]).toBe('"file","status","saved as","kind","detail"');
    expect(lines[1]).toBe('"/a/Sales.prpti","imported","/a/Sales.xtable","mapped","2 groups"');
    expect(lines[2]).toBe('"/a/Sales.prpti","imported","/a/Sales.xtable","approximated","template ""x"""');
    expect(lines[3]).toBe('"/a/b.prpti","failed","","not mapped","not a PIR report"');
  });
});
