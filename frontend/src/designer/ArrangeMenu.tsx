import { AlignCenterHorizontal, AlignCenterVertical, AlignEndHorizontal, AlignEndVertical, AlignStartHorizontal, AlignStartVertical, ArrowDown, ArrowDownToLine, ArrowUp, ArrowUpToLine, LayoutGrid, Repeat } from 'lucide-react';
import { Button, Menu, type MenuItem } from '@studio/common/components/ui';
import { align, distribute, layerOps, sameSize, type Align, type Distribute, type Layer } from './arrange';
import type { CanvasApi } from './BandCanvas';
import type { DesignerElement, DesignerMetadata } from './designerApi';
import { morphOps, morphTargets } from './morph';
import type { Op } from './ops';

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
  edit: (op: Op) => boolean | void;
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
    { label: 'Align', children: [
      a('Left', 'left', <AlignStartVertical size={14} />), a('Center', 'center', <AlignCenterVertical size={14} />), a('Right', 'right', <AlignEndVertical size={14} />),
      { separator: true },
      a('Top', 'top', <AlignStartHorizontal size={14} />), a('Middle', 'middle', <AlignCenterHorizontal size={14} />), a('Bottom', 'bottom', <AlignEndHorizontal size={14} />),
    ] },
    { label: 'Distribute', children: [
      d('Left edges', 'left'), d('Centers', 'center'), d('Right edges', 'right'), d('Horizontal gaps', 'horizontal'),
      { separator: true },
      d('Top edges', 'top'), d('Middles', 'middle'), d('Bottom edges', 'bottom'), d('Vertical gaps', 'vertical'),
    ] },
    { label: 'Same size as the last selected', children: [
      { label: 'Width', disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'width'), true) },
      { label: 'Height', disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'height'), true) },
      { label: 'Width and height', disabled: n < 2, onSelect: () => run((p, ids, ref) => sameSize(p, ids, ref, 'both'), true) },
    ] },
    { separator: true },
    l('Bring to front', 'top', <ArrowUpToLine size={14} />), l('Bring forward', 'up', <ArrowUp size={14} />),
    l('Send backward', 'down', <ArrowDown size={14} />), l('Send to back', 'bottom', <ArrowDownToLine size={14} />),
    { separator: true },
    targets.length
      ? { label: 'Morph into', icon: <Repeat size={14} />, children: targets.map((t) => ({
        label: t.label.charAt(0).toUpperCase() + t.label.slice(1).replace(/-/g, ' '),
        onSelect: () => { const ops = morphable.flatMap((e) => morphOps(e, t.name, md!)); if (ops.length) edit({ kind: 'batch', ops }); },
      })) }
      : { label: 'Morph into', icon: <Repeat size={14} />, disabled: true },
  ];
  return <Menu trigger={<Button size="sm" variant="ghost" aria-label="Arrange"><LayoutGrid size={15} /> Arrange</Button>} items={items} />;
}
