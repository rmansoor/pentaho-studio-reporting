/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { reportExec } from '@studio/common/report/reportModel';
import type { ReportSpec } from '@studio/common/lib/types';
import cases from '../../../backend/src/test/resources/com/crosswalkdata/studio/reporting/designer/quick-exec.json';

/**
 * CWBA-706: the server works out a .prpt's exec (QuickExec.java) as reportExec does here, since a .prpt keeps no
 * stored queries. Both sides check the same cases; when reportExec changes, put its new output in quick-exec.json
 * (this test's diff shows it) and make QuickExec match.
 */
describe('Quick exec on the server', () => {
  it('matches what the editor saves', () => {
    for (const c of cases as unknown as { name: string; spec: ReportSpec; exec: unknown }[]) {
      expect(JSON.parse(JSON.stringify(reportExec(c.spec))), c.name).toEqual(c.exec);
    }
  });
});
