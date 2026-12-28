/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Check, Database, Eye, FileCode2, Pencil, Plus, Trash2, X } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { QueryRows } from '@studio/common/report/QueryPanel';
import { fieldsApi, type DataSource, type DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import { addQuery, deleteQuery, deleteSource, isStored, nameReason, newExternalSource, renameQuery, setActive, sqlEditOp } from './dataSources';
import { SqlEditor } from './SqlEditor';
import { MqlEditor } from './MqlEditor';
import { MdxEditor } from './MdxEditor';
import { TableEditor } from './TableEditor';
import { XmlEditor } from './XmlEditor';
import { PdiEditor } from './PdiEditor';
import { SequenceEditor } from './SequenceEditor';
import { CdaEditor } from './CdaEditor';
import { ScriptEditor } from './ScriptEditor';
import { sourcesApi } from '@studio/common/lib/api';
import { sourcesTexts as t } from '../i18n/sources';

/**
 * The data sources panel (RD-3.1, CWBA-245): the report's data sources and their queries; set the query the report
 * uses; add (empty, for the query editors that follow), rename and delete queries, and delete data sources, on the
 * types the web designer runs (others are shown, kept as they are). Preview runs a stored query with the report's
 * parameter defaults on the server, as the signed-in user.
 */
export function DataSourcesPanel({ doc, stored, edit }: {
  doc: DesignerDocument;
  /** The data sources as last saved (a preview runs the stored file's queries). */
  stored: DataSource[] | undefined;
  edit: (op: Op) => Edited;
}) {
  const r = doc.report;
  /** Radio buttons with one name are one group, also across the open reports. */
  const group = useId();
  const [renaming, setRenaming] = useState<{ source: string; query: string; text: string } | null>(null);
  const [preview, setPreview] = useState<string | null>(null);
  /** RD-3.2: the SQL editor's source ('new' for a new one). */
  const [editing, setEditing] = useState<string | null>(null);
  /** RD-3.3: the Metadata editor's source ('new' for a new one). */
  const [editingMql, setEditingMql] = useState<string | null>(null);
  /** RD-3.4: the MDX editor's source ('new' for a new one). */
  const [editingMdx, setEditingMdx] = useState<string | null>(null);
  /** RD-3.5: the table editor's source ('new' for a new one). */
  const [editingTable, setEditingTable] = useState<string | null>(null);
  /** RD-13.2: the XML editor's source ('new' for a new one). */
  const [editingXml, setEditingXml] = useState<string | null>(null);
  /** RD-13.1: the PDI editor's source ('new' for a new one); administrators only. */
  const [editingPdi, setEditingPdi] = useState<string | null>(null);
  /** RD-13.3: the sequence and CDA editors' sources ('new' for a new one). */
  const [editingSequence, setEditingSequence] = useState<string | null>(null);
  const [editingCda, setEditingCda] = useState<string | null>(null);
  /** RD-13.4: the scriptable editor's source; administrators, while scripting is allowed. */
  const [editingScript, setEditingScript] = useState<string | null>(null);
  const access = useQuery({ queryKey: ['report-sources'], queryFn: sourcesApi.list, staleTime: 60_000 });
  const admin = !!access.data?.admin;
  const scripting = admin && !!(access.data as { scripting?: boolean } | undefined)?.scripting;
  const run = (make: () => Op) => {
    try {
      edit(make());
    } catch (e) {
      toast((e as Error).message, 'error');
    }
  };
  const commitRename = () => {
    if (!renaming) return;
    const { source, query, text } = renaming;
    setRenaming(null);
    if (text !== query) run(() => renameQuery(r, source, query, text));
  };
  const sources = r.dataSources ?? [];
  return (
    <section aria-label={t('panel.heading')}>
      <h3 className="mb-1 flex items-center gap-1 text-xs font-semibold uppercase tracking-wide text-ink-soft"><Database size={12} /> {t('panel.heading')}
        <button aria-label={t('panel.addSql')} title={t('panel.addSql')} className="ml-auto rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditing('new')}>+ SQL</button>
        <button aria-label={t('panel.addMetadata')} title={t('panel.addMetadata')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingMql('new')}>{t('panel.plusMetadata')}</button>
        <button aria-label={t('panel.addTable')} title={t('panel.addTableTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingTable('new')}>{t('panel.plusTable')}</button>
        <button aria-label={t('panel.addOlap')} title={t('panel.addOlapTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingMdx('new')}>+ OLAP</button>
        <button aria-label={t('panel.addXml')} title={t('panel.addXmlTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingXml('new')}>+ XML</button>
        <button aria-label={t('panel.addSequence')} title={t('panel.addSequenceTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingSequence('new')}>{t('panel.plusSequence')}</button>
        <button aria-label={t('panel.addCda')} title={t('panel.addCdaTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingCda('new')}>+ CDA</button>
        <button aria-label={t('panel.addExternal')} title={t('panel.addExternalTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => run(() => sqlEditOp(r, newExternalSource(), {}))}>{t('panel.plusExternal')}</button>
        {scripting && <button aria-label={t('panel.addScript')} title={t('panel.addScriptTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingScript('new')}>{t('panel.plusScript')}</button>}
        {admin && <button aria-label={t('panel.addPdi')} title={t('panel.addPdiTitle')} className="rounded p-0.5 text-xs text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingPdi('new')}>+ PDI</button>}
      </h3>
      {sources.length === 0 && <p className="text-xs text-ink-faint">{t('panel.none')}</p>}
      {sources.map((s) => (
        <div key={s.id} className="mb-2" data-source={s.id}>
          <div className="group flex items-center gap-1">
            <span className="min-w-0 flex-1 truncate font-medium" title={s.class}>{s.label}</span>
            {s.restricted && <span className="text-xs text-[#7a5300]">{t('panel.restricted')}</span>}
            {s.pdi && s.editable && (
              <button aria-label={t('panel.editPdi', { name: s.label })} title={t('panel.editPdiTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingPdi(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.sequence && s.editable && (
              <button aria-label={t('panel.editSequence', { name: s.label })} title={t('panel.editSequenceTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingSequence(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.script && s.editable && (
              <button aria-label={t('panel.editScript', { name: s.label })} title={t('panel.editScriptTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingScript(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.cda && (
              <button aria-label={t('panel.editCda', { name: s.label })} title={t('panel.editCdaTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingCda(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.xml && (
              <button aria-label={t('panel.editXml', { name: s.label })} title={t('panel.editXmlTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingXml(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.table && (
              <button aria-label={t('panel.editTable', { name: s.label })} title={t('panel.editTableTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingTable(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.mdx && (
              <button aria-label={t('panel.editMdx', { name: s.label })} title={t('panel.editMdxTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingMdx(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.mql && (
              <button aria-label={t('panel.editMql', { name: s.label })} title={t('panel.editMqlTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingMql(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.sql && (
              <button aria-label={t('panel.editSql', { name: s.label })} title={t('panel.editSqlTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditing(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.editable && (
              <>
                {!s.external && <button aria-label={t('panel.addQueryTo', { name: s.label })} title={t('common.addQuery')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                  onClick={() => { try { const a = addQuery(r, s.id); if (edit(a.op) !== false) setRenaming({ source: s.id, query: a.name, text: a.name }); } catch (e) { toast((e as Error).message, 'error'); } }}><Plus size={13} /></button>}
                <button aria-label={t('panel.deleteSource', { name: s.label })} title={t('panel.deleteSourceTitle')} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-danger"
                  onClick={() => run(() => deleteSource(r, s.id))}><Trash2 size={13} /></button>
              </>
            )}
          </div>
          {!s.editable && s.readOnly && <p className="pl-3 text-xs text-ink-faint">{s.readOnly}</p>}
          {s.external && <p className="pl-3 text-xs text-ink-faint">{t('panel.external')}</p>}
          <ul role="radiogroup" aria-label={t('panel.queriesOf', { name: s.label })}>
            {s.queries.map((q) => {
              const active = q === r.query;
              const editing = renaming && renaming.source === s.id && renaming.query === q;
              const why = editing ? nameReason(renaming.text, s.queries.filter((x) => x !== q)) : null;
              const canPreview = isStored(s, q, stored);
              return (
                <li key={q} className={cx('group flex items-center gap-1 rounded py-0.5 pl-2 pr-1 text-xs', active ? 'bg-accent-soft' : 'hover:bg-sunken')} data-query={q}>
                  <input type="radio" name={`active-${group}-${s.id}`} aria-label={t('panel.use', { name: q })} title={t('panel.useTitle')} checked={active} onChange={() => run(() => setActive(r, q))} />
                  {editing ? (
                    <span className="flex min-w-0 flex-1 items-center gap-1">
                      <input autoFocus aria-label={t('panel.queryName')} aria-invalid={!!why} className={cx('h-6 min-w-0 flex-1 rounded border px-1 text-xs', why ? 'border-danger' : 'border-line')} value={renaming.text}
                        onChange={(e) => setRenaming({ ...renaming, text: e.target.value })}
                        onKeyDown={(e) => { if (e.key === 'Enter' && !why) commitRename(); if (e.key === 'Escape') setRenaming(null); }} title={why ?? undefined} />
                      <button aria-label={t('panel.rename')} disabled={!!why} className="text-ink-soft hover:text-ink disabled:opacity-40" onClick={commitRename}><Check size={13} /></button>
                      <button aria-label={t('common.cancel')} className="text-ink-soft hover:text-ink" onClick={() => setRenaming(null)}><X size={13} /></button>
                    </span>
                  ) : (
                    <>
                      <span className={cx('min-w-0 flex-1 truncate', active ? 'font-semibold text-accent-strong' : 'text-ink-soft')} title={q}>{q}{active && t('panel.usedByReport')}</span>
                      <button aria-label={t('panel.preview', { name: q })} title={canPreview ? t('panel.previewTitle') : t('panel.previewSaveFirst')} disabled={!canPreview}
                        className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-ink disabled:opacity-30" onClick={() => setPreview(q)}><Eye size={13} /></button>
                      {s.editable && (
                        <>
                          <button aria-label={t('panel.renameQuery', { name: q })} title={t('panel.rename')} className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-ink" onClick={() => setRenaming({ source: s.id, query: q, text: q })}><Pencil size={12} /></button>
                          <button aria-label={t('panel.deleteQuery', { name: q })} title={t('panel.delete')} className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-danger" onClick={() => run(() => deleteQuery(r, s.id, q))}><Trash2 size={12} /></button>
                        </>
                      )}
                    </>
                  )}
                </li>
              );
            })}
          </ul>
        </div>
      ))}
      <SequenceEditor doc={doc} sourceId={editingSequence} edit={edit} onClose={() => setEditingSequence(null)} />
      <ScriptEditor doc={doc} sourceId={editingScript} edit={edit} onClose={() => setEditingScript(null)} />
      <CdaEditor doc={doc} sourceId={editingCda} edit={edit} onClose={() => setEditingCda(null)} />
      <PdiEditor doc={doc} sourceId={editingPdi} edit={edit} onClose={() => setEditingPdi(null)} />
      <XmlEditor doc={doc} sourceId={editingXml} edit={edit} onClose={() => setEditingXml(null)} />
      <TableEditor doc={doc} sourceId={editingTable} edit={edit} onClose={() => setEditingTable(null)} />
      <MdxEditor doc={doc} sourceId={editingMdx} edit={edit} onClose={() => setEditingMdx(null)} />
      <MqlEditor doc={doc} sourceId={editingMql} edit={edit} onClose={() => setEditingMql(null)} />
      <SqlEditor doc={doc} sourceId={editing} stored={stored} edit={edit} onClose={() => setEditing(null)} />
      <PreviewDialog path={doc.path} fileVersion={doc.fileVersion} query={preview} report={doc.focus} onClose={() => setPreview(null)} />
    </section>
  );
}

function PreviewDialog({ path, fileVersion, query, report, onClose }: { path: string; fileVersion: string | null; query: string | null; report?: string; onClose: () => void }) {
  const q = useQuery({
    queryKey: ['designerPreview', path, fileVersion, query, report ?? ''],
    queryFn: ({ signal }) => fieldsApi.preview(path, query!, signal, report),
    enabled: !!query, retry: false, staleTime: 30_000,
  });
  return (
    <Modal open={!!query} onOpenChange={(o) => { if (!o) onClose(); }} title={t('preview.title', { name: query ?? '' })} width={900}
      description={t('preview.description')}
      footer={<Button variant="ghost" onClick={onClose}>{t('common.close')}</Button>}>
      {q.isLoading && <p className="text-sm text-ink-soft">{t('preview.running')}</p>}
      {q.error && <p role="alert" className="text-sm text-danger">{(q.error as Error).message}</p>}
      <QueryRows result={q.data} maxHeight="max-h-[55vh]" />
    </Modal>
  );
}
