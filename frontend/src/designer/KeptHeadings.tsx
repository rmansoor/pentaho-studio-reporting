/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Languages } from 'lucide-react';
import { Button } from '@studio/common/components/ui';
import type { MetaModel, ReportSpec } from '@studio/common/lib/types';
import { quickTexts as t } from '../i18n/quick';

/**
 * CWBA-518: a heading of a report saved before headings followed the reader's language, kept as stored because it
 * isn't one of the model's names for its field (the server lists them for the author).
 */
export interface KeptHeading {
  part: 'columns' | 'groups';
  id: string;
  column: string;
  caption: string;
}

/** Marked {@code modelLabel}: true, the heading follows the reader's language; false, it stays as the author typed it. */
type Marked = { id: string; caption: string; modelLabel?: boolean };

/** The kept headings the author hasn't decided on yet. */
export function undecided(spec: ReportSpec, kept: KeptHeading[]): KeptHeading[] {
  return kept.filter((k) => {
    const item = (spec[k.part] as Marked[]).find((c) => c.id === k.id);
    return !!item && item.modelLabel === undefined;
  });
}

/**
 * The author's choice for those headings: the model's names (in the author's language here; each reader's own in the
 * report), or the headings as they are.
 */
export function decide(spec: ReportSpec, kept: KeptHeading[], useModel: boolean, model?: MetaModel): ReportSpec {
  const names = new Map((model?.categories ?? []).flatMap((c) => c.columns.map((col) => [col.id, col.name] as const)));
  const ids = new Set(kept.map((k) => k.id));
  const mark = <T extends Marked & { column: string }>(items: T[]): T[] =>
    items.map((c) => (!ids.has(c.id) ? c : { ...c, modelLabel: useModel, ...(useModel && names.has(c.column) ? { caption: names.get(c.column)! } : {}) }));
  return { ...spec, columns: mark(spec.columns), groups: mark(spec.groups) };
}

/** The notice above Quick's editor; nothing when every heading follows the model or was chosen. */
export function KeptHeadingsNotice({ spec, kept, model, set }: { spec: ReportSpec; kept: KeptHeading[]; model?: MetaModel; set: (s: ReportSpec) => void }) {
  const open = undecided(spec, kept);
  if (!open.length) return null;
  return (
    <div role="note" className="flex items-start gap-3 border-b border-line bg-accent-soft/40 px-4 py-2 text-[13px]">
      <Languages size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
      <div className="min-w-0 flex-1">{t('keptHeadings', { names: open.map((k) => `“${k.caption}”`).join(', ') })}</div>
      <Button size="sm" variant="ghost" onClick={() => set(decide(spec, open, true, model))}>{t('keptUseModel')}</Button>
      <Button size="sm" variant="ghost" onClick={() => set(decide(spec, open, false))}>{t('keptKeep')}</Button>
    </div>
  );
}
