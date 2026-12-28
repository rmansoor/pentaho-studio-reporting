/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { describe, expect, it, vi } from 'vitest';
import type { MetaModel, ReportSpec } from '@studio/common/lib/types';
import { columnOf } from '../report/columns';
import { KeptHeadingsNotice, decide, undecided, type KeptHeading } from './KeptHeadings';

// CWBA-518: headings that are the model's names follow the reader's language; the author decides about old ones
const model = {
  domain: 'meridian.xmi', model: 'MODEL_1', name: 'Meridian Clinical',
  categories: [{ id: 'LAB', name: 'Labor', columns: [
    { id: 'LC_CATEGORY', category: 'LAB', name: 'Laborbereich', dataType: 'STRING', defaultAggregation: 'NONE', aggregations: [] },
    { id: 'LC_ABNORMAL', category: 'LAB', name: 'Auffällige Werte', dataType: 'NUMERIC', defaultAggregation: 'SUM', aggregations: [] },
  ] }],
} as MetaModel;

const spec = {
  kind: 'report', title: 'Labs', domain: 'meridian.xmi', model: 'MODEL_1',
  columns: [
    { id: 'a', column: 'LC_CATEGORY', category: 'LAB', caption: 'Lab Category', dataType: 'STRING', aggregation: 'NONE', summary: 'NONE' },
    { id: 'c', column: 'LC_ABNORMAL', category: 'LAB', caption: 'Out of range', dataType: 'NUMERIC', aggregation: 'SUM', summary: 'SUM' },
  ],
  groups: [{ id: 'g', column: 'LC_CATEGORY', category: 'LAB', caption: 'Panel', dataType: 'STRING', sort: 'ASC', showSummary: true }],
  filters: [], options: {},
} as unknown as ReportSpec;

const kept: KeptHeading[] = [
  { part: 'columns', id: 'c', column: 'LC_ABNORMAL', caption: 'Out of range' },
  { part: 'groups', id: 'g', column: 'LC_CATEGORY', caption: 'Panel' },
];
const marked = (s: ReportSpec, part: 'columns' | 'groups', id: string) => (s[part] as unknown as { id: string; caption: string; modelLabel?: boolean }[]).find((c) => c.id === id)!;

describe('Headings that follow the reader’s language (CWBA-518)', () => {
  it('a field added in Quick is marked as the model’s name', () => {
    expect(columnOf(model.categories[0].columns[0])).toMatchObject({ caption: 'Laborbereich', modelLabel: true });
  });

  it('the author can use the model’s names, or keep the headings; then nothing is asked again', () => {
    const used = decide(spec, kept, true, model);
    expect(marked(used, 'columns', 'c')).toMatchObject({ caption: 'Auffällige Werte', modelLabel: true });
    expect(marked(used, 'groups', 'g')).toMatchObject({ caption: 'Laborbereich', modelLabel: true });
    expect(marked(used, 'columns', 'a').modelLabel).toBeUndefined(); // not listed: already the model's
    expect(undecided(used, kept)).toEqual([]);

    const keptAsIs = decide(spec, kept, false);
    expect(marked(keptAsIs, 'columns', 'c')).toMatchObject({ caption: 'Out of range', modelLabel: false });
    expect(undecided(keptAsIs, kept)).toEqual([]);
  });

  it('shows the notice until the author chooses', () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    const set = vi.fn();
    const host = document.createElement('div');
    document.body.append(host);
    const root = createRoot(host);
    act(() => root.render(<KeptHeadingsNotice spec={spec} kept={kept} model={model} set={set} />));
    expect(host.querySelector('[role="note"]')?.textContent).toContain('These headings stay as saved for every reader: “Out of range”, “Panel”.');
    const use = [...host.querySelectorAll('button')].find((b) => b.textContent === "Use the model's names")!;
    act(() => use.click());
    expect(marked(set.mock.calls[0][0], 'columns', 'c').modelLabel).toBe(true);

    act(() => root.render(<KeptHeadingsNotice spec={set.mock.calls[0][0]} kept={kept} model={model} set={set} />));
    expect(host.querySelector('[role="note"]')).toBeNull();
    act(() => root.render(<KeptHeadingsNotice spec={spec} kept={[]} model={model} set={set} />));
    expect(host.querySelector('[role="note"]')).toBeNull();
    act(() => root.unmount());
    host.remove();
  });
});
