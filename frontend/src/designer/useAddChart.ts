/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { toast } from '@studio/common/components/ui';
import { chartFields, firstType, newChart, withChart } from './charts';
import { fieldNames } from './fieldNames';
import { fieldsApi, type DesignerDocument, type DesignerElement, type DesignerMetadata, type ElementTypeInfo, type ReportField } from './designerApi';
import { lockedBy, type Op, type Edited } from './ops';
import { insertOp, paletteElement } from './paletteModel';
import { find } from './subreports';
import { designerTexts as tx } from '../i18n/designer';

/** How long a new chart waits for the report's fields. */
export const CHART_FIELDS_MS = 5000;

/**
 * RD-8.2: adds a chart from the palette. It first reads the report's fields, so that the chart shows something at once;
 * when they don't come (a slow or failing query), the chart is added without them and they are chosen in its dialog.
 * <p>
 * The author can go on working while it waits. The chart is only added if the same report or sub-report is still open
 * and the band is still there; otherwise it is dropped, with a message. One chart is added at a time.
 *
 * @param doc what the designer shows: the report, or a sub-report in its own tab
 * @param current the whole document as it is now
 */
export function useAddChart({ doc, md, current, edit, onAdded }: {
  doc: DesignerDocument; md: DesignerMetadata | undefined; current: () => DesignerDocument; edit: (op: Op) => Edited; onAdded: (id: string) => void;
}) {
  const client = useQueryClient();
  const [adding, setAdding] = useState(false);
  const busy = useRef(false);
  const open = useRef<string | null>(null);
  open.current = doc.focus ?? null;
  const here = useRef(true);
  useEffect(() => {
    here.current = true;
    return () => { here.current = false; };
  }, []);

  const add = useCallback(async (t: ElementTypeInfo, band: DesignerElement, at?: { x: number; y: number }) => {
    if (busy.current) return;
    const type = firstType(md);
    if (!type) return toast(tx('chart.noTypes'), 'error');
    busy.current = true;
    setAdding(true);
    const focus = doc.focus ?? null;
    const query = doc.report.query ?? null;
    let fields: ReportField[] = [];
    let names: ReadonlyMap<string, string> = new Map();
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      const read = client.fetchQuery({ queryKey: ['designerFields', doc.path, doc.fileVersion, query, doc.focus ?? ''], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, query, doc.focus), staleTime: Infinity, retry: false })
        .then((f) => f.fields, () => []);
      fields = await Promise.race([read, new Promise<ReportField[]>((done) => { timer = setTimeout(() => done([]), CHART_FIELDS_MS); })]);
      // CWBA-1442: a new chart's series are named as people read the fields ("Rating"); a slow model names nothing
      clearTimeout(timer);
      names = await Promise.race([fieldNames(client, doc, fields), new Promise<ReadonlyMap<string, string>>((done) => { timer = setTimeout(() => done(new Map()), CHART_FIELDS_MS); })]);
    } finally {
      clearTimeout(timer);
      busy.current = false;
      if (here.current) setAdding(false);
    }
    if (!here.current) return; // the report was closed
    if (open.current !== focus) return toast(tx('chart.otherPart'), 'error');
    // the band as it is now: it may have been deleted, or have got other elements
    const report = current().report;
    const now = find(report, band.id);
    if (!now || lockedBy(report, now.id)) return toast(tx('chart.bandGone'), 'error');
    const el = withChart(paletteElement(t, at), newChart(type, md, chartFields(fields, names)));
    if (edit(insertOp(now, el)) !== false) onAdded(el.id);
  }, [client, current, doc, edit, md, onAdded]);
  return { add, adding };
}
