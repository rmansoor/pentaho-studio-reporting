/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
import { fieldsApi, formulaApi, type DesignerDocument, type DesignerMetadata } from './designerApi';
import { formulasIn, inspect, KIND_LABEL, type Inspection, type InspectionKind } from './inspections';
import { designerTexts as t } from '../i18n/designer';

/** At most this many formulas are sent to be checked (the server's limit). */
const MAX_FORMULAS = 500;

/** RD-12.3 (CWBA-273): the open report's inspections; clicking one selects its element. */
export function useInspections(doc: DesignerDocument, md: DesignerMetadata | undefined, overlaps: Set<string>): { list: Inspection[]; notes: string[] } {
  const active = doc.report.query ?? null;
  // the field list the Data tab shows (the same query, so it is fetched once)
  const fieldList = useQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, active, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, active, doc.focus),
    enabled: !!doc.fileVersion, staleTime: Infinity, retry: false });
  const texts = useMemo(() => [...new Set(formulasIn(doc.report).map((f) => f.formula))].slice(0, MAX_FORMULAS), [doc.report]);
  const checked = useQuery({ queryKey: ['designerFormulaChecks', texts], queryFn: ({ signal }) => formulaApi.checkAll(texts, signal),
    enabled: texts.length > 0, staleTime: Infinity, retry: false });
  return useMemo(() => {
    const notes: string[] = [];
    const data = fieldList.data;
    // fields are compared only when every source's columns were listed; otherwise a missing one may be one not listed
    const complete = !!data && !data.error && !(data.notes ?? []).length;
    if (!complete) notes.push(fieldList.isLoading ? t('checks.listing') : t('checks.fieldsNotListed'));
    const checks = new Map(texts.map((f, i) => [f, checked.data?.results[i]] as const).filter((e): e is [string, NonNullable<typeof e[1]>] => !!e[1]));
    if (checked.isError) notes.push(t('checks.formulasNotChecked'));
    const files = doc.whole?.resources ?? doc.resources;
    const list = inspect({
      report: doc.report,
      fields: complete ? new Set(data!.fields.map((f) => f.name)) : null,
      checks, overlaps, md,
      files: files ? new Set(files.map((f) => f.path)) : null,
    });
    return { list, notes };
  }, [fieldList.data, fieldList.isLoading, checked.data, checked.isError, texts, doc, overlaps, md]);
}

export function InspectionsPanel({ inspections, notes, onSelect }: { inspections: Inspection[]; notes: string[]; onSelect: (id: string) => void }) {
  const groups = new Map<InspectionKind, Inspection[]>();
  for (const i of inspections) groups.set(i.kind, [...(groups.get(i.kind) ?? []), i]);
  return (
    <section aria-label={t('checks.inspections')} className="flex flex-col gap-3 px-3 pb-3 text-[13px]">
      {notes.map((n) => <p key={n} className="text-xs text-ink-faint">{n}</p>)}
      {inspections.length === 0 && <p className="text-xs text-ink-soft">{t('checks.none')}</p>}
      {[...groups].map(([kind, items]) => (
        <div key={kind}>
          <h3 className="mb-1 text-xs font-semibold uppercase tracking-wide text-ink-soft">{KIND_LABEL[kind]} ({items.length})</h3>
          <ul className="flex flex-col gap-0.5">
            {items.map((i, n) => (
              <li key={`${i.id}-${n}`}>
                <button className="w-full rounded px-1 py-0.5 text-left text-xs hover:bg-sunken" onClick={() => onSelect(i.id)}>{i.message}</button>
              </li>
            ))}
          </ul>
        </div>
      ))}
    </section>
  );
}
