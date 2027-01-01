/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { CONTEXT } from '@studio/common/lib/api';

/**
 * CWBA-1493 (BR-15): the name of the server's published brand (GET {CONTEXT}/api/helix/brand, public; brand-v1 in
 * pentaho-platform), for the title band's "Company logo" choice. Null for the Helix default, a failed call or a wrong
 * answer: then the choice isn't offered. The logo itself is the server's to pick (the pack's reports.companyLogo) and
 * is read when the report runs, so a report stores only that it uses the company logo.
 */
export async function companyBrandName(): Promise<string | null> {
  try {
    const r = await fetch(`${CONTEXT}/api/helix/brand`, { credentials: 'same-origin', headers: { Accept: 'application/json' } });
    if (!r.ok) return null;
    const b = (await r.json()) as { isDefault?: unknown; name?: unknown } | null;
    if (!b || b.isDefault !== false || typeof b.name !== 'string') return null;
    return b.name.trim() || null;
  } catch {
    return null;
  }
}

/** The published brand's name, read once per page; null until read and when there is none. */
export function useCompanyBrandName(): string | null {
  return useQuery({ queryKey: ['helix-brand-name'], queryFn: companyBrandName, staleTime: 60_000 }).data ?? null;
}
