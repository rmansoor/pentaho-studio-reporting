/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { reapplySources } from './reapplySources';

/* CWBA-1283: this user's changes are re-applied on the list someone else saved meanwhile. */
const e = (name: string, label = name) => ({ name, label });

describe('reapplySources', () => {
  const opened = { sql: [e('Sales'), e('Hr')], olap: [e('SteelWheels')] };

  it('keeps the other administrator’s changes and puts this user’s on top', () => {
    const edited = { sql: [e('Sales', 'Sales (EU)'), e('Finance')], olap: [e('SteelWheels')] }; // relabelled, unticked Hr, ticked Finance
    const now = { sql: [e('Sales'), e('Hr'), e('Crm')], olap: [] }; // the other added Crm, removed SteelWheels
    const { list, dropped } = reapplySources(opened, edited, now, { sql: ['Sales', 'Hr', 'Finance', 'Crm'], olap: ['SteelWheels'] });
    expect(list.sql).toEqual([e('Sales', 'Sales (EU)'), e('Crm'), e('Finance')]);
    expect(list.olap).toEqual([]); // untouched here: their removal stands
    expect(dropped).toEqual([]);
  });

  it('leaves out and names what this user ticked that the server no longer has', () => {
    const edited = { sql: [e('Sales'), e('Hr'), e('Gone')], olap: [e('SteelWheels')] };
    const { list, dropped } = reapplySources(opened, edited, opened, { sql: ['Sales', 'Hr'], olap: ['SteelWheels'] });
    expect(list.sql.map((x) => x.name)).toEqual(['Sales', 'Hr']);
    expect(dropped).toEqual(['Gone']);
  });

  it('takes this user’s JDBC setting only if they changed it', () => {
    const was = { ...opened, jdbc: { mode: 'ALLOW_LIST', schemes: ['postgresql'] } };
    const theirs = { ...opened, jdbc: { mode: 'JNDI_ONLY', schemes: [] } };
    expect(reapplySources(was, was, theirs).list.jdbc).toEqual(theirs.jdbc);
    const mine = { ...opened, jdbc: { mode: 'ALLOW_LIST', schemes: ['mysql'] } };
    expect(reapplySources(was, mine, theirs).list.jdbc).toEqual(mine.jdbc);
  });
});
