/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useCallback, useMemo } from 'react';
import { ErrorBox, Spinner } from '@studio/common/components/ui';
import { metaApi } from '@studio/common/lib/api';
import type { ReportSpec } from '@studio/common/lib/types';
import { Workspace, sourceModel, type WorkspaceFile } from '../report/ReportApp';
import { quickTexts as t } from '../i18n/quick';
import type { QuickChanges } from './quickChanges';
import { KeptHeadingsNotice, type KeptHeading } from './KeptHeadings';

const NO_ADDRESS = { values: {}, ignored: [] };
const nothing = () => {};

/** Quick's own editor on a .prpt (CWBA-383). What is changed here goes to the server, which changes the report. */
/** @param limited the layout was edited by hand: no new places (fields, groups, charts, order), as the server allows */
/** @param keptHeadings CWBA-518: saved headings that stay as they are until the author chooses */
/** fresh: a new report not saved yet (CWBA-1276: its columns are all new to it). */
export default function QuickEditor({ changes, limited = false, keptHeadings = [], fresh = false }: { changes: QuickChanges; limited?: boolean; keptHeadings?: KeptHeading[]; fresh?: boolean }) {
  const spec = changes.wanted;
  const model = useQuery({ queryKey: ['metaModel', spec.domain, spec.model], queryFn: () => metaApi.model(spec.domain, spec.model), enabled: !spec.source, staleTime: 600_000 });
  const set = useCallback((next: ReportSpec | ((s: ReportSpec) => ReportSpec)) => {
    const value = typeof next === 'function' ? next(changes.wanted) : next;
    if (value !== changes.wanted) changes.change(value);
  }, [changes]);
  // the file bar, undo and save are Designer's
  const file = useMemo<WorkspaceFile>(() => ({
    path: null, dirty: false, save: nothing, saveTo: nothing, saveAsOpen: false, setSaveAsOpen: nothing, setPrepare: nothing,
    doc: { set, undo: nothing, redo: nothing, canUndo: false, canRedo: false },
  }), [set]);
  const fields = useMemo(() => (spec.source ? sourceModel(spec.source) : model.data), [spec.source, model.data]);
  if (model.error) return <div className="p-6"><ErrorBox error={model.error} /></div>;
  if (!fields) return <div className="flex flex-1 items-center justify-center"><Spinner label={t('loadingModel')} /></div>;
  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <KeptHeadingsNotice spec={spec} kept={keptHeadings} model={model.data} set={set} />
      <div className="min-h-0 flex-1"><Workspace embedded limited={limited} fresh={fresh} file={file} spec={spec} model={fields} initialMode="edit" address={NO_ADDRESS} /></div>
    </div>
  );
}
