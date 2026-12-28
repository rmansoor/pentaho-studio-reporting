/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerElement } from './designerApi';
import { CONTAINERS, lockedBy, type Op } from './ops';
import { isSubReport } from './subreports';
import { designerTexts as t } from '../i18n/designer';

/**
 * The structure tree (RD-1.8, CWBA-237): what can be dragged where, and hiding bands or elements in the designer as
 * Report Designer does (its hideInLayoutGUI attribute: kept in the report, so both designers hide the same parts;
 * the report still prints them).
 */
export const DESIGNER_NS = 'http://reporting.pentaho.org/namespaces/report-designer/2.0';
export const HIDE = 'hideInLayoutGUI';

export const isHiddenInDesigner = (e: DesignerElement) => e.attributes[DESIGNER_NS]?.[HIDE] === 'true';

export function hideOp(e: DesignerElement, hide: boolean): Op {
  return { kind: 'attribute', id: e.id, ns: DESIGNER_NS, name: HIDE, value: hide ? 'true' : undefined };
}

/** The elements from the report down to an element (to open the tree to it). */
export function pathTo(root: DesignerElement, id: string): DesignerElement[] {
  if (root.id === id) return [root];
  for (const c of [...(root.children ?? []), ...(root.subreports ?? [])]) {
    const p = pathTo(c, id);
    if (p.length) return [root, ...p];
  }
  return [];
}

export function parentOf(root: DesignerElement, id: string): DesignerElement | null {
  const p = pathTo(root, id);
  return p.length > 1 ? p[p.length - 2] : null;
}

export type Where = 'before' | 'after' | 'inside';

/** Where a drop on a tree row lands: inside a band (its middle), or before or after the row. */
export function whereOnRow(target: DesignerElement, fraction: number): Where {
  if (CONTAINERS.has(target.type)) return fraction < 0.25 ? 'before' : fraction > 0.75 ? 'after' : 'inside';
  return fraction < 0.5 ? 'before' : 'after';
}

/**
 * The operations that drop elements on a tree row: into a band (last, drawn on top), or before or after an element
 * in its band (reordering changes which is drawn on top). Elements keep their order. Null, with the reason, when the
 * drop isn't allowed: the report's fixed structure, into itself, into a read-only part, a sub-report to another band.
 */
export function treeDrop(report: DesignerElement, ids: string[], targetId: string, where: Where): { ops: Op[] } | { error: string } {
  const target = pathTo(report, targetId).at(-1);
  if (!target) return { error: t('drop.nothing') };
  const band = where === 'inside' ? target : parentOf(report, targetId);
  if (!band || !CONTAINERS.has(band.type)) return { error: where === 'inside' ? t('drop.cantHold', { type: target.type }) : t('drop.onlyBands') };
  if (lockedBy(report, band.id)) return { error: t('drop.locked', { type: band.type }) };
  // the moving elements, outermost only, in document order
  const order: string[] = [];
  const walk = (e: DesignerElement) => [...(e.children ?? []), ...(e.subreports ?? [])].forEach((c) => { order.push(c.id); walk(c); });
  walk(report);
  const moving = order.filter((id) => ids.includes(id) && !ids.some((o) => o !== id && pathTo(report, o).length && pathTo(pathTo(report, o).at(-1)!, id).length > 1));
  if (!moving.length) return { error: t('drop.nothingToMove') };
  for (const id of moving) {
    const p = parentOf(report, id);
    const el = pathTo(report, id).at(-1)!;
    if (!p || !CONTAINERS.has(p.type)) return { error: t('drop.fixed', { type: BAND_NAME(el) }) };
    if (id === band.id || pathTo(el, band.id).length) return { error: t('drop.intoItself') };
    if (isSubReport(el) && p.id !== band.id) return { error: t('drop.subReportBand') };
    const lock = lockedBy(report, id);
    if (lock && lock.id !== id) return { error: t('drop.insideReadOnly', { type: lock.type }) };
  }
  if (where !== 'inside' && moving.includes(targetId)) return { ops: [] };
  // the band's children without the moving ones, the moving ones placed, then the moves that make that order
  const current = (band.children ?? []).map((c) => c.id);
  const rest = current.filter((id) => !moving.includes(id));
  const at = where === 'inside' ? rest.length : rest.indexOf(targetId) + (where === 'after' ? 1 : 0);
  const wanted = [...rest.slice(0, at), ...moving, ...rest.slice(at)];
  const ops: Op[] = [];
  const sim = [...current];
  wanted.forEach((id, i) => {
    if (sim[i] === id) return;
    const from = sim.indexOf(id);
    if (from >= 0) sim.splice(from, 1);
    sim.splice(i, 0, id);
    ops.push({ kind: 'move', id, parent: band.id, index: i });
  });
  return { ops };
}

const BAND_NAME = (e: DesignerElement) => e.type.replace(/-/g, ' ');
