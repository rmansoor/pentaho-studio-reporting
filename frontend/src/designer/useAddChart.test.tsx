/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { toast } from '@studio/common/components/ui';
import { chartOf } from './charts';
import { md } from './charts.fixture';
import { fieldsApi, type DesignerDocument, type DesignerElement, type ElementTypeInfo, type ReportFields } from './designerApi';
import { History } from './ops';
import { viewOf } from './subreports';
import { CHART_FIELDS_MS, useAddChart } from './useAddChart';

vi.mock('@studio/common/components/ui', async (original) => ({ ...(await original<typeof import('@studio/common/components/ui')>()), toast: vi.fn() }));

const base = { attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {} };
const band = (id: string, extra: Partial<DesignerElement> = {}): DesignerElement => ({ ...base, id, type: 'band', children: [], ...extra });
const TYPE: ElementTypeInfo = { name: 'legacy-chart', label: 'chart', hidden: false, container: false, insertable: true, defaults: { attributes: {}, styles: {} } };
const FIELDS: ReportFields = { fields: [{ name: 'Product', type: 'java.lang.String', source: 'table' }, { name: 'Sales', type: 'java.lang.Integer', source: 'table' }], notes: [] };

/** A band in the report's header, and one in a sub-report's. */
const doc = (): DesignerDocument => ({
  version: 1, path: '/x.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { ...base, id: 'r', type: 'master-report', query: 'Main', children: [{ ...base, id: 'r.0', type: 'report-header', children: [band('r.0.0')], subreports: [
    { ...base, id: 'r.0.s0', type: 'sub-report', query: 'Child', children: [{ ...base, id: 'r.0.s0.0', type: 'report-header', children: [band('r.0.s0.0.0')] }] }] }] },
});

describe('adding a chart while its fields are read (RD-8.2)', () => {
  let root: ReturnType<typeof createRoot>;
  let history: History;
  let added: string[];
  let hook: ReturnType<typeof useAddChart>;
  let answer: (f: ReportFields) => void;
  let fail: () => void;
  let meta = md;
  const Probe = ({ focus }: { focus: string | null }) => {
    hook = useAddChart({ doc: viewOf(history.doc, focus), md: meta, current: () => history.doc, edit: (op) => { history.do(op); }, onAdded: (id) => { added.push(id); } });
    return null;
  };
  const client = new QueryClient();
  const show = (focus: string | null) => act(async () => root.render(<QueryClientProvider client={client}><Probe focus={focus} /></QueryClientProvider>));
  const charts = () => JSON.stringify(history.doc).split('"legacy-chart"').length - 1;
  const header = () => history.doc.report.children![0].children!;

  beforeEach(() => {
    client.clear();
    meta = md;
    history = new History(doc());
    added = [];
    root = createRoot(document.createElement('div'));
    vi.mocked(toast).mockClear();
    vi.spyOn(fieldsApi, 'get').mockImplementation(() => new Promise((ok, no) => { answer = ok; fail = () => no(new Error('no')); }));
  });
  afterEach(() => {
    act(() => root.unmount());
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('adds it to its band with the fields, once however often it is asked', async () => {
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    expect(hook.adding).toBe(true);
    await act(async () => { void hook.add(TYPE, header()[0]); });
    await act(async () => { answer(FIELDS); await done; });
    expect(charts()).toBe(1);
    expect(chartOf(header()[0].children![0])!.primary!.properties).toMatchObject({ categoryColumn: 'Product', valueColumn: 'Sales' });
    expect(added).toEqual([header()[0].children![0].id]);
    expect(hook.adding).toBe(false);
  });

  /** CWBA-1442: a new chart's series are named as people read the value column; the fields are still read by name. */
  it('names the new chart\'s series by the value column\'s label', async () => {
    meta = { ...md, expressions: md.expressions!.filter((x) => !x.class.endsWith('.PieChartExpression')) };
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    await act(async () => {
      answer({ notes: [], fields: [{ name: 'LC_cr_PRODUCT', type: 'java.lang.String', source: 'table', label: 'Product Name' }, { name: 'LC_cr_RATING', type: 'java.lang.Integer', source: 'table', label: 'Rating' }] });
      await done;
    });
    expect(chartOf(header()[0].children![0])!.primary!.properties).toEqual({ categoryColumn: 'LC_cr_PRODUCT', valueColumn: 'LC_cr_RATING', seriesName: 'Rating' });
  });

  it('adds nothing when another part of the report was opened meanwhile', async () => {
    for (const [from, to, target] of [[null, 'r.0.s0', 'r.0.0'], ['r.0.s0', null, 'r.0.s0.0.0']] as const) {
      await show(from);
      let done!: Promise<unknown>;
      await act(async () => { done = hook.add(TYPE, band(target)); });
      await show(to);
      await act(async () => { answer(FIELDS); await done; });
      expect([charts(), added.length, history.dirty]).toEqual([0, 0, false]);
      expect(vi.mocked(toast).mock.lastCall![0]).toMatch(/opened another part of the report/);
      client.clear();
    }
  });

  it('adds nothing when its band was deleted meanwhile', async () => {
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    history.do({ kind: 'delete', id: 'r.0.0' });
    await act(async () => { answer(FIELDS); await done; });
    expect([charts(), added.length]).toEqual([0, 0]);
    expect(vi.mocked(toast).mock.lastCall![0]).toMatch(/band is no longer in the report/);
  });

  it('puts it after what was added to the band meanwhile', async () => {
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    history.do({ kind: 'insert', parent: 'r.0.0', index: 0, element: { ...base, id: 'new:label', type: 'label' } });
    await act(async () => { answer(FIELDS); await done; });
    expect(header()[0].children!.map((c) => c.type)).toEqual(['label', 'legacy-chart']);
  });

  it('adds nothing after the report was closed', async () => {
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    act(() => root.unmount());
    root = createRoot(document.createElement('div'));
    await act(async () => { answer(FIELDS); await done; });
    expect([charts(), added.length, vi.mocked(toast).mock.calls.length]).toEqual([0, 0, 0]);
  });

  it("is added without fields when they fail or don't come", async () => {
    await show(null);
    let done!: Promise<unknown>;
    await act(async () => { done = hook.add(TYPE, header()[0]); });
    await act(async () => { fail(); await done; });
    expect(chartOf(header()[0].children![0])!.primary!.properties).toEqual({});
    client.clear();
    vi.useFakeTimers();
    await act(async () => { done = hook.add(TYPE, header()[0]); await vi.advanceTimersByTimeAsync(CHART_FIELDS_MS + 10); await done; });
    expect(charts()).toBe(2);
  });
});
