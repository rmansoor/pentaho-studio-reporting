/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQueries, type QueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { metaApi } from '@studio/common/lib/api';
import { fieldLabels, modelLabels, mqlModels } from './canvasStyle';
import type { DesignerDocument, ReportField } from './designerApi';
import { find } from './subreports';

const modelsOf = (doc: DesignerDocument) => {
  const focused = doc.focus ? find(doc.report, doc.focus) : null;
  return mqlModels([...(doc.report.dataSources ?? []), ...(focused?.dataSources ?? [])]);
};
const modelQuery = (m: { domain: string; model: string }) => ({ queryKey: ['metaModel', m.domain, m.model], queryFn: () => metaApi.model(m.domain, m.model), staleTime: 600_000, retry: false });

/**
 * The names people read for the report's fields ("Rating" for LC_customer-review_RATING): a Metadata query's fields are
 * named from its model (CWBA-785 R2; no query runs), and the field list's own labels win. Fields without one are missing.
 */
export function useFieldNames(doc: DesignerDocument, fields: ReportField[] | undefined): ReadonlyMap<string, string> {
  const models = useMemo(() => modelsOf(doc), [doc]);
  const modelQs = useQueries({ queries: models.map(modelQuery) });
  const modelKey = modelQs.map((q) => q.dataUpdatedAt).join();
  // eslint-disable-next-line react-hooks/exhaustive-deps
  return useMemo(() => new Map([...modelLabels(modelQs.map((q) => q.data)), ...fieldLabels(fields)]), [fields, modelKey]);
}

/** {@link useFieldNames} outside a render (a chart added from the palette, CWBA-1442): models that can't be read name nothing. */
export async function fieldNames(client: QueryClient, doc: DesignerDocument, fields: ReportField[]): Promise<ReadonlyMap<string, string>> {
  const models = await Promise.all(modelsOf(doc).map((m) => client.fetchQuery(modelQuery(m)).catch(() => undefined)));
  return new Map([...modelLabels(models), ...fieldLabels(fields)]);
}
