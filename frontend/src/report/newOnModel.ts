/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ModelRef } from '@studio/common/lib/types';

/**
 * A new report on a given metadata model, from the address (for Studio Models' query tester):
 *   {ctx}/api/repos/studio-reporting/reporting.new?domain=<domain>&model=<model>
 * or the same in the hash, #/new?domain=<domain>&model=<model>. Both are only a request: the report opens on the
 * model only when it is one of the models the signed-in user may read (the models list, which the server filters by
 * the user's access); otherwise the model picker shows, with a note.
 */
export function modelFromAddress(search: string, hash: string): { domain: string; model: string } | null {
  const fromHash = /^#\/?new\?(.*)$/.exec(hash);
  for (const qs of [search.replace(/^\?/, ''), fromHash?.[1] ?? '']) {
    const p = new URLSearchParams(qs);
    const domain = p.get('domain');
    const model = p.get('model');
    if (domain && model && domain.length <= 400 && model.length <= 400) return { domain, model };
  }
  return null;
}

/** The readable model the address asks for, or null. */
export function readableModel(wanted: { domain: string; model: string } | null, models: ModelRef[] | undefined): ModelRef | null {
  if (!wanted || !models) return null;
  return models.find((m) => m.domain === wanted.domain && m.model === wanted.model) ?? null;
}
