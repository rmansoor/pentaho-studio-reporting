/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { CONTEXT, send } from '@studio/common/lib/api';
import type { Unit } from './snap';

/**
 * The canvas's view settings (RD-1.5, CWBA-234), with Report Designer's defaults (WorkspaceSettings): rulers in inches,
 * a 5 pt grid shown with a darker line every 10, snap to elements on, snap to grid and to guides off, overlaps
 * highlighted, alignment hints off, a 5 pt snap distance. They're remembered per user in the platform's user
 * settings, with a copy in this browser for when the server can't be reached.
 */
export interface CanvasSettings {
  rulers: boolean;
  unit: Unit;
  showGrid: boolean;
  gridSize: number;
  gridDivisions: number;
  snapToGrid: boolean;
  snapToElements: boolean;
  snapToGuides: boolean;
  showGuides: boolean;
  alignmentHints: boolean;
  showOverlaps: boolean;
  /** How close (points) an edge must come to snap. */
  snapThreshold: number;
}

export const DEFAULT_SETTINGS: CanvasSettings = {
  rulers: true,
  unit: 'in',
  showGrid: true,
  gridSize: 5,
  gridDivisions: 10,
  snapToGrid: false,
  snapToElements: true,
  snapToGuides: false,
  showGuides: true,
  alignmentHints: false,
  showOverlaps: true,
  snapThreshold: 5,
};

export const SETTINGS_KEY = 'studio-reporting.designer.canvas';
const URL = `${CONTEXT}/api/user-settings/${SETTINGS_KEY}`;

/** Settings from what was stored: known keys of the right type only, sizes kept sensible, the rest defaults. */
export function parseSettings(text: string | null | undefined): CanvasSettings {
  let raw: unknown;
  try {
    raw = text ? JSON.parse(text) : {};
  } catch {
    raw = {};
  }
  const out: CanvasSettings = { ...DEFAULT_SETTINGS };
  if (!raw || typeof raw !== 'object') return out;
  const r = raw as Record<string, unknown>;
  for (const k of Object.keys(DEFAULT_SETTINGS) as (keyof CanvasSettings)[]) {
    if (typeof r[k] === typeof DEFAULT_SETTINGS[k]) (out as unknown as Record<string, unknown>)[k] = r[k];
  }
  if (!['in', 'mm', 'cm', 'pt'].includes(out.unit)) out.unit = DEFAULT_SETTINGS.unit;
  out.gridSize = clamp(out.gridSize, 1, 200, DEFAULT_SETTINGS.gridSize);
  out.gridDivisions = Math.round(clamp(out.gridDivisions, 1, 100, DEFAULT_SETTINGS.gridDivisions));
  out.snapThreshold = clamp(out.snapThreshold, 0, 50, DEFAULT_SETTINGS.snapThreshold);
  return out;
}

const clamp = (v: number, lo: number, hi: number, dflt: number) => (Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : dflt);

function local(): string | null {
  try {
    return window.localStorage.getItem(SETTINGS_KEY);
  } catch {
    return null;
  }
}

async function load(): Promise<CanvasSettings> {
  try {
    const res = await fetch(URL, { credentials: 'same-origin', headers: { Accept: 'application/json' } });
    if (res.status === 204) return parseSettings(local());
    if (res.ok) return parseSettings(await res.text());
  } catch {
    /* offline: this browser's copy */
  }
  return parseSettings(local());
}

async function store(s: CanvasSettings): Promise<CanvasSettings> {
  const text = JSON.stringify(s);
  try {
    window.localStorage.setItem(SETTINGS_KEY, text);
  } catch {
    /* private window */
  }
  await send('POST', URL, { body: text, headers: { 'Content-Type': 'text/plain' } });
  return s;
}

/** The settings and a setter that remembers them. */
export function useCanvasSettings(): [CanvasSettings, (patch: Partial<CanvasSettings>) => void] {
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['designerCanvasSettings'], queryFn: load, staleTime: Infinity });
  const m = useMutation({ mutationFn: store });
  // the change shows at once (the query cache tells its readers a moment later, which a checkbox shows as a flicker)
  const [changed, setChanged] = useState<CanvasSettings | null>(null);
  const settings = changed ?? q.data ?? DEFAULT_SETTINGS;
  const set = (patch: Partial<CanvasSettings>) => {
    const next = parseSettings(JSON.stringify({ ...settings, ...patch }));
    setChanged(next);
    qc.setQueryData(['designerCanvasSettings'], next);
    m.mutate(next);
  };
  return [settings, set];
}
