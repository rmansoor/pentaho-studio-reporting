/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement } from './designerApi';
import { newElement } from './ops';
import { elementsTexts as t } from '../i18n/elements';

/**
 * RD-5.1 (CWBA-254): a report's relational groups as the group editor shows them, outermost first, and the root group
 * that a list of them makes. Each group keeps its header and footer (and what is in them); a new group gets empty
 * ones; the report's details stay inside the innermost group.
 */
export interface GroupSpec {
  /** An existing group's id; a new group has a new: id. */
  id: string;
  name: string;
  fields: string[];
  /** Header: repeat on each page, sticky, page break before. */
  repeatHeader: boolean;
  stickyHeader: boolean;
  breakBefore: boolean;
  /** Footer: repeat on each page, sticky, page break after. */
  repeatFooter: boolean;
  stickyFooter: boolean;
  breakAfter: boolean;
  /** The group: keep it on one page when it fits. */
  keepTogether: boolean;
}

const ROOT = 2; // a report's children: page header, report header, the root group, report footer, page footer, watermark

/** The report's groups outermost first and its details; null when they aren't plain relational groups (a crosstab). */
export function groupChain(report: DesignerElement): { groups: DesignerElement[]; details: DesignerElement } | null {
  const kids = report.children ?? [];
  if (kids.length !== 6) return null;
  const groups: DesignerElement[] = [];
  let g: DesignerElement | undefined = kids[ROOT];
  while (g && g.type === 'relational-group' && g.children?.length === 3) {
    groups.push(g);
    const body: DesignerElement = g.children[1];
    if (body.type === 'group-data-body') return { groups, details: body };
    if (body.type !== 'sub-group-body') return null;
    g = body.children?.[0];
  }
  return null;
}

const on = (e: DesignerElement | undefined, key: string) => String(e?.styles?.[key] ?? '') === 'true';

export function specsOf(report: DesignerElement): GroupSpec[] {
  return (groupChain(report)?.groups ?? []).map((g) => {
    const [h, , f] = g.children!;
    return {
      id: g.id, name: g.name ?? '', fields: [...(g.fields ?? [])],
      repeatHeader: on(h, 'repeat-header'), stickyHeader: on(h, 'sticky'), breakBefore: on(h, 'pagebreak-before'),
      repeatFooter: on(f, 'repeat-header'), stickyFooter: on(f, 'sticky'), breakAfter: on(f, 'pagebreak-after'),
      keepTogether: on(g, 'avoid-page-break'),
    };
  });
}

export function newGroup(taken: string[]): GroupSpec {
  let n = taken.length + 1;
  while (taken.includes(`Group ${n}`)) n++;
  return { id: newElement('relational-group').id, name: `Group ${n}`, fields: [], repeatHeader: false, stickyHeader: false, breakBefore: false, repeatFooter: false, stickyFooter: false, breakAfter: false, keepTogether: false };
}

/** What's wrong with a list of groups, or null. */
export function groupsReason(specs: GroupSpec[]): string | null {
  if (specs.length === 0) return t('groups.reasons.none');
  for (const s of specs) {
    const seen = new Set<string>();
    for (const f of s.fields) {
      if (!f.trim()) return t('groups.reasons.empty', { group: s.name || t('groups.reasons.aGroup') });
      if (seen.has(f)) return t('groups.reasons.twice', { group: s.name || t('groups.reasons.aGroup'), field: f });
      seen.add(f);
    }
  }
  return null;
}

function flag(e: DesignerElement, key: string, value: boolean) {
  if (value) e.styles[key] = 'true';
  else delete e.styles[key];
}

/** The root group the specs make, from the report's current groups (kept by id) and new ones. */
export function regroup(report: DesignerElement, specs: GroupSpec[]): DesignerElement {
  const chain = groupChain(report);
  if (!chain) throw new Error(t('groups.reasons.web'));
  const old = new Map(chain.groups.map((g) => [g.id, g]));
  let body: DesignerElement = structuredClone(chain.details);
  let g: DesignerElement | null = null;
  for (let i = specs.length - 1; i >= 0; i--) {
    const s = specs[i];
    const was = old.get(s.id);
    const header = was ? structuredClone(was.children![0]) : newElement('group-header', { children: [] });
    const footer = was ? structuredClone(was.children![2]) : newElement('group-footer', { children: [] });
    g = was ? structuredClone(was) : newElement('relational-group', { id: s.id });
    if (s.name.trim()) g.name = s.name.trim();
    else delete g.name;
    g.fields = s.fields.map((f) => f.trim());
    flag(header, 'repeat-header', s.repeatHeader);
    flag(header, 'sticky', s.stickyHeader);
    flag(header, 'pagebreak-before', s.breakBefore);
    flag(footer, 'repeat-header', s.repeatFooter);
    flag(footer, 'sticky', s.stickyFooter);
    flag(footer, 'pagebreak-after', s.breakAfter);
    flag(g, 'avoid-page-break', s.keepTogether);
    g.children = [header, body, footer];
    if (i > 0) body = newElement('sub-group-body', { children: [g] });
  }
  return g!;
}
