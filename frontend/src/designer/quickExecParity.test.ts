import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { reportExec } from '@studio/common/report/reportModel';
import type { ReportSpec } from '@studio/common/lib/types';

/**
 * CWBA-706: the server works out a .prpt's exec (QuickExec.java) as reportExec does here, since a .prpt keeps no
 * stored queries. Both sides check the same cases; QUICK_EXEC_WRITE=1 rewrites the expected execs from reportExec.
 */
const FILE = resolve(__dirname, '../../../backend/src/test/resources/org/pentaho/studio/reporting/designer/quick-exec.json');
type Case = { name: string; spec: ReportSpec; exec?: unknown };

describe('Quick exec on the server', () => {
  it('matches what the editor saves', () => {
    const cases = JSON.parse(readFileSync(FILE, 'utf8')) as Case[];
    const made = cases.map((c) => ({ ...c, exec: JSON.parse(JSON.stringify(reportExec(c.spec))) }));
    if (process.env.QUICK_EXEC_WRITE) writeFileSync(FILE, JSON.stringify(made, null, 1) + '\n');
    for (const [i, c] of cases.entries()) expect(made[i].exec, c.name).toEqual(c.exec);
  });
});
