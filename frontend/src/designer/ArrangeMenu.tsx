/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { AlignCenterHorizontal, AlignCenterVertical, AlignEndHorizontal, AlignEndVertical, AlignStartHorizontal, AlignStartVertical, ArrowDown, ArrowDownToLine, ArrowUp, ArrowUpToLine, LayoutGrid, Repeat } from 'lucide-react';
import { Button, Menu, type MenuItem } from '@studio/common/components/ui';
import { align, distribute, layerOps, sameSize, type Align, type Distribute, type Layer } from './arrange';
import type { CanvasApi } from './BandCanvas';
import type { DesignerElement, DesignerMetadata } from './designerApi';
import { morphOps, morphTargets } from './morph';
import type { Op, Edited } from './ops';
import { designerTexts as t } from '../i18n/designer';
import { typeName } from './Palette';

/**
 * The Arrange menu (RD-1.6, CWBA-235): Report Designer's 6 align, 8 distribute and 4 layer actions, same size, and
 * morph. Each is one undo step. `movable` are the selected elements that can change; `primary` the one selected last.
 */
export function ArrangeMenu({ api, selected, report, md, edit }: {
  api: { current: CanvasApi | null };
  /** Selected elements that may change (not read-only, not the report or a fixed band). */
  selected: DesignerElement[];
  report: DesignerElement;
  md?: DesignerMetadata;
  edit: (op: Op) => Edited;
}) {
  const n = selected.length;
  const run = (make: Parameters<CanvasApi['arrange']>[0], sized = false) => api.current?.arrange(make, sized);
  const a = (label: string, how: Align, icon: React.ReactNode): MenuItem => ({ label, icon, disabled: n < 2, onSelect: () => run((p, ids) => align(p, ids, how)) });
  const d = (label: string, how: Distribute): MenuItem => ({ label, disabled: n < 3, onSelect: () => run((p, ids) => distribute(p, ids, how)) });
  const l = (label: string, how: Layer, icon: React.ReactNode): MenuItem => ({
    label, icon, disabled: n < 1,
    onSelect: () => { const ops = layerOps(report, selected.map((e) => e.id), how); if (ops.length) edit({ kind: 'batch', ops }); },
  });
  const morphable = selected.filter((e) => morphTargets(e, md).length);
  const targets = morphTargets(morphable[0] ?? null, md);
  const items: MenuItem[] = [
    { label: t('arrange.align'), children: [
      a(t('arrange.left'), 'left', <AlignStartVertical size={14} />), a(t('arrange.center'), 'center', <AlignCenterVertical size={14} />), a(t('arrange.right'), 'right', <AlignEndVertical size={14} />),
      { separator: true },
      a(t('arrange.top'), 'top', <AlignStartHorizontal size={14} />), a(t('arrange.middle'), 'middle', <AlignCenterHorizontal size={14} />), a(t('arrange.bottom'), 'bottom', <AlignEndHorizontal size={14} />),
    ] },
    { label: t('arrange.distribute'), children: [
      d(t('arrange.leftEdges'), 'left'), d(t('arrange.centers'), 'center'), d(t('arrange.rightEdges'), 'right'), d(t('arrange.horizontalGaps'), 'horizontal'),
      { separator: true },
      d(t('arrange.topEdges'), 'top'), d(t('arrange.middles'), 'middle'), d(t('arrange.bottomEdges'), 'bottom'), d(t('arrange.verticalGaps'), 'vertical'),
    ] },
    { label: t('arrange.sameSize'), children: [
      { label: t('arrange.width'), disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'width'), true) },
      { label: t('arrange.height'), disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'height'), true) },
      { label: t('arrange.both'), disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'both'), true) },
    ] },
    { separator: true },
    l(t('arrange.bringToFront'), 'top', <ArrowUpToLine size={14} />), l(t('arrange.bringForward'), 'up', <ArrowUp size={14} />),
    l(t('arrange.sendBackward'), 'down', <ArrowDown size={14} />), l(t('arrange.sendToBack'), 'bottom', <ArrowDownToLine size={14} />),
    { separator: true },
    targets.length
      ? { label: t('arrange.morph'), icon: <Repeat size={14} />, children: targets.map((target) => ({
        label: typeName(target.name) ?? target.label.charAt(0).toUpperCase() + target.label.slice(1).replace(/-/g, ' '),
        onSelect: () => { const ops = morphable.flatMap((e) => morphOps(e, target.name, md!)); if (ops.length) edit({ kind: 'batch', ops }); },
      })) }
      : { label: t('arrange.morph'), icon: <Repeat size={14} />, disabled: true },
  ];
  return <Menu trigger={<Button size="sm" variant="ghost" aria-label={t('arrange.menu')}><LayoutGrid size={15} /> {t('arrange.menu')}</Button>} items={items} />;
}
