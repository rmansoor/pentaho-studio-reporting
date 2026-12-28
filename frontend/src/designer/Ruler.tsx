/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState, type PointerEvent as ReactPointerEvent } from 'react';
import { cx } from '@studio/common/components/ui';
import { UNITS, ticks, type Guide, type Unit } from './snap';
import { designerTexts as t } from '../i18n/designer';

export const RULER = 16;

/**
 * A ruler along the page (horizontal) or down a band (vertical), in the chosen unit (RD-1.5). Clicking it adds a guide
 * line there; a guide's marker drags along the ruler, and double-clicking it or dragging it off the ruler removes it.
 */
export function Ruler({ orientation, lengthPt, scale, unit, guides, onChange, label }: {
  orientation: 'h' | 'v';
  lengthPt: number;
  scale: number;
  unit: Unit;
  guides: Guide[];
  onChange: (guides: Guide[]) => void;
  label: string;
}) {
  const h = orientation === 'h';
  const px = Math.max(0, lengthPt * scale);
  const [drag, setDrag] = useState<{ i: number; at: number; off: boolean } | null>(null);
  const pos = (e: { clientX: number; clientY: number }, el: Element) => {
    const r = el.getBoundingClientRect();
    return Math.max(0, Math.min(lengthPt, Math.round(((h ? e.clientX - r.left : e.clientY - r.top) / scale) * 10) / 10));
  };
  const away = (e: { clientX: number; clientY: number }, el: Element) => {
    const r = el.getBoundingClientRect();
    return h ? e.clientY > r.bottom + 24 || e.clientY < r.top - 24 : e.clientX > r.right + 24 || e.clientX < r.left - 24;
  };
  const startGuide = (i: number, e: ReactPointerEvent<HTMLElement>) => {
    e.stopPropagation();
    e.preventDefault();
    const ruler = e.currentTarget.parentElement!;
    (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId);
    setDrag({ i, at: guides[i].position, off: false });
    const el = e.currentTarget as HTMLElement;
    const move = (ev: PointerEvent) => setDrag({ i, at: pos(ev, ruler), off: away(ev, ruler) });
    const up = (ev: PointerEvent) => {
      el.removeEventListener('pointermove', move);
      el.removeEventListener('pointerup', up);
      setDrag(null);
      const at = pos(ev, ruler);
      if (away(ev, ruler)) onChange(guides.filter((_, k) => k !== i));
      else if (at !== guides[i].position) onChange(guides.map((g, k) => (k === i ? { ...g, position: at } : g)));
    };
    el.addEventListener('pointermove', move);
    el.addEventListener('pointerup', up);
  };
  const u = UNITS[unit];
  return (
    <div role="group" aria-label={label} title={t('ruler.title', { label, unit: t(`ruler.unitInText.${unit}`) })}
      className={cx('relative shrink-0 cursor-copy overflow-visible bg-sunken text-[9px] text-ink-faint', h ? 'border-b border-line' : 'border-r border-line')}
      style={h ? { width: px, height: RULER } : { width: RULER, height: '100%' }}
      onClick={(e) => { if (e.target === e.currentTarget || (e.target as Element).tagName === 'svg' || (e.target as Element).tagName === 'line') onChange([...guides, { position: pos(e, e.currentTarget), active: true }]); }}>
      <svg aria-hidden="true" className="pointer-events-none absolute inset-0" width={h ? px : RULER} height={h ? RULER : '100%'}>
        {ticks(lengthPt, unit, scale).map((k) => (h
          ? <line key={k.at} x1={k.at * scale} x2={k.at * scale} y1={k.major ? 4 : 11} y2={RULER} stroke="currentColor" />
          : <line key={k.at} y1={k.at * scale} y2={k.at * scale} x1={k.major ? 4 : 11} x2={RULER} stroke="currentColor" />))}
      </svg>
      {ticks(lengthPt, unit, scale).filter((k) => k.label && k.at > 0).map((k) => (
        <span key={`l${k.at}`} aria-hidden="true" className="pointer-events-none absolute leading-none" style={h ? { left: k.at * scale + 2, top: 1 } : { top: k.at * scale + 2, left: 1 }}>{k.label}</span>
      ))}
      {guides.map((g, i) => {
        const at = drag?.i === i ? drag.at : g.position;
        return (
          <span key={i} role="slider" tabIndex={0} aria-label={t('ruler.guide', { position: (g.position / u.perUnit).toFixed(2), unit })} aria-valuenow={g.position}
            title={t('ruler.guideTitle')}
            className={cx('absolute z-10 cursor-grab bg-[#0a84ff]', !g.active && 'opacity-40', drag?.i === i && drag.off && 'opacity-20', h ? 'top-0 h-full w-[5px] -translate-x-1/2' : 'left-0 h-[5px] w-full -translate-y-1/2')}
            style={h ? { left: at * scale } : { top: at * scale }}
            onPointerDown={(e) => startGuide(i, e)}
            onDoubleClick={(e) => { e.stopPropagation(); onChange(guides.filter((_, k) => k !== i)); }}
            onKeyDown={(e) => { if (e.key === 'Delete' || e.key === 'Backspace') { e.preventDefault(); onChange(guides.filter((_, k) => k !== i)); } }} />
        );
      })}
    </div>
  );
}
