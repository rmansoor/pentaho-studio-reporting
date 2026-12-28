/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { groupChain, groupsReason, newGroup, regroup, specsOf } from './groups';
import { History, apply } from './ops';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement =>
  ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra });
const label = (id: string) => el(id, 'label', undefined, { attributes: { core: { value: id } } });

/** Customer > Order, the details inside Order. */
function doc(): DesignerDocument {
  const details = el('r.2.1.0.1', 'group-data-body', [el('dh', 'details-header', []), el('ib', 'itemband', [label('detail')]), el('df', 'details-footer', []), el('nd', 'no-data-band', [])]);
  const order = el('r.2.1.0', 'relational-group', [el('oh', 'group-header', [label('order-label')]), details, el('of', 'group-footer', [])], { name: 'Order', fields: ['ORDERNUMBER'] });
  const customer = el('r.2', 'relational-group', [el('ch', 'group-header', [label('customer-label')], { styles: { 'repeat-header': 'true' } }), el('r.2.1', 'sub-group-body', [order]), el('cf', 'group-footer', [])], { name: 'Customer', fields: ['CUSTOMERNAME'] });
  return {
    version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
    report: el('r', 'master-report', [el('ph', 'page-header', []), el('rh', 'report-header', []), customer, el('rf', 'report-footer', []), el('pf', 'page-footer', []), el('wm', 'watermark', [])]),
  };
}

const names = (report: DesignerElement) => (groupChain(report)?.groups ?? []).map((g) => `${g.name}:${(g.fields ?? []).join('+')}:${g.children![0].children?.[0]?.id ?? ''}`);

describe('the group editor (RD-5.1)', () => {
  it('reads the groups outermost first, with their options', () => {
    const s = specsOf(doc().report);
    expect(s.map((x) => x.name)).toEqual(['Customer', 'Order']);
    expect(s[0]).toMatchObject({ fields: ['CUSTOMERNAME'], repeatHeader: true, breakBefore: false });
  });

  it('reorders, adds and removes groups; each keeps its bands and the details stay innermost', () => {
    const d = doc();
    const s = specsOf(d.report);
    const added = { ...newGroup(s.map((x) => x.name)), fields: ['PRODUCTLINE'], breakAfter: true };
    const root = regroup(d.report, [s[1], s[0], added]);
    const next = apply(d, { kind: 'groups', report: 'r', rootGroup: root }).doc;
    expect(names(next.report)).toEqual(['Order:ORDERNUMBER:order-label', 'Customer:CUSTOMERNAME:customer-label', 'Group 3:PRODUCTLINE:']);
    const chain = groupChain(next.report)!;
    expect(chain.details.id).toBe('r.2.1.0.1');
    expect(chain.details.children![1].children![0].id).toBe('detail');
    expect(chain.groups[2].id.startsWith('new:')).toBe(true);
    expect(chain.groups[2].children!.map((c) => c.type)).toEqual(['group-header', 'group-data-body', 'group-footer']);
    expect(chain.groups[2].children![2].styles['pagebreak-after']).toBe('true');
    expect(chain.groups[1].children![0].styles['repeat-header'], 'the options go with the group').toBe('true');

    // removing Order takes its header with it
    const fewer = apply(next, { kind: 'groups', report: 'r', rootGroup: regroup(next.report, specsOf(next.report).filter((x) => x.name !== 'Order')) }).doc;
    expect(names(fewer.report)).toEqual(['Customer:CUSTOMERNAME:customer-label', 'Group 3:PRODUCTLINE:']);
    expect(JSON.stringify(fewer.report)).not.toContain('order-label');
  });

  it('is one undo step', () => {
    const h = new History(doc());
    const before = JSON.stringify(h.doc);
    const s = specsOf(h.doc.report);
    h.do({ kind: 'groups', report: 'r', rootGroup: regroup(h.doc.report, [s[1], s[0]]) });
    expect(names(h.doc.report)[0]).toMatch(/^Order/);
    h.undo();
    expect(JSON.stringify(h.doc)).toBe(before);
  });

  it('keeps at least one group and no field twice; a crosstab is left alone', () => {
    expect(groupsReason([])).toMatch(/at least one group/);
    expect(groupsReason([{ ...newGroup([]), fields: ['A', 'A'] }])).toMatch(/A twice/);
    expect(groupsReason(specsOf(doc().report))).toBeNull();
    const d = doc();
    d.report.children![2] = el('x', 'crosstab-group', []);
    expect(groupChain(d.report)).toBeNull();
    expect(() => apply(d, { kind: 'groups', report: 'r', rootGroup: el('g', 'relational-group', []) })).toThrow(/can't be changed/);
  });
});
