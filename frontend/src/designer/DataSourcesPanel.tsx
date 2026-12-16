import { Check, Database, Eye, FileCode2, Pencil, Plus, Trash2, X } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { fieldsApi, type DataSource, type DesignerDocument } from './designerApi';
import type { Op } from './ops';
import { addQuery, deleteQuery, deleteSource, isStored, nameReason, renameQuery, setActive } from './dataSources';
import { SqlEditor } from './SqlEditor';
import { MqlEditor } from './MqlEditor';
import { MdxEditor } from './MdxEditor';
import { TableEditor } from './TableEditor';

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
  edit: (op: Op) => boolean | void;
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
    <section aria-label="Data sources">
      <h3 className="mb-1 flex items-center gap-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft"><Database size={12} /> Data sources
        <button aria-label="Add an SQL data source" title="Add an SQL data source" className="ml-auto rounded p-0.5 text-[10px] text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditing('new')}>+ SQL</button>
        <button aria-label="Add a Metadata data source" title="Add a Metadata data source" className="rounded p-0.5 text-[10px] text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingMql('new')}>+ Metadata</button>
        <button aria-label="Add a table data source" title="Add a table of static data" className="rounded p-0.5 text-[10px] text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingTable('new')}>+ Table</button>
        <button aria-label="Add an OLAP data source" title="Add an OLAP (Mondrian) data source" className="rounded p-0.5 text-[10px] text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => setEditingMdx('new')}>+ OLAP</button>
      </h3>
      {sources.length === 0 && <p className="text-xs text-ink-faint">None. Add an SQL, Metadata, OLAP or table data source.</p>}
      {sources.map((s) => (
        <div key={s.id} className="mb-2" data-source={s.id}>
          <div className="group flex items-center gap-1">
            <span className="min-w-0 flex-1 truncate font-medium" title={s.class}>{s.label}</span>
            {s.restricted && <span className="text-xs text-[#7a5300]">restricted</span>}
            {s.table && (
              <button aria-label={`Edit the tables of ${s.label}`} title="Edit the table" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingTable(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.mdx && (
              <button aria-label={`Edit the MDX of ${s.label}`} title="Edit the catalog and MDX" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingMdx(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.mql && (
              <button aria-label={`Edit the Metadata queries of ${s.label}`} title="Edit the queries" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditingMql(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.sql && (
              <button aria-label={`Edit SQL of ${s.label}`} title="Edit the connection and queries" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                onClick={() => setEditing(s.id)}><FileCode2 size={13} /></button>
            )}
            {s.editable && (
              <>
                <button aria-label={`Add a query to ${s.label}`} title="Add a query" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink"
                  onClick={() => { try { const a = addQuery(r, s.id); if (edit(a.op) !== false) setRenaming({ source: s.id, query: a.name, text: a.name }); } catch (e) { toast((e as Error).message, 'error'); } }}><Plus size={13} /></button>
                <button aria-label={`Delete ${s.label}`} title="Delete this data source" className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-danger"
                  onClick={() => run(() => deleteSource(r, s.id))}><Trash2 size={13} /></button>
              </>
            )}
          </div>
          {!s.editable && s.readOnly && <p className="pl-3 text-[11px] text-ink-faint">{s.readOnly}</p>}
          <ul role="radiogroup" aria-label={`Queries of ${s.label}`}>
            {s.queries.map((q) => {
              const active = q === r.query;
              const editing = renaming && renaming.source === s.id && renaming.query === q;
              const why = editing ? nameReason(renaming.text, s.queries.filter((x) => x !== q)) : null;
              const canPreview = isStored(s, q, stored);
              return (
                <li key={q} className={cx('group flex items-center gap-1 rounded py-0.5 pl-2 pr-1 text-xs', active ? 'bg-accent-soft' : 'hover:bg-sunken')} data-query={q}>
                  <input type="radio" name={`active-${group}-${s.id}`} aria-label={`Use ${q}`} title="The query the report uses" checked={active} onChange={() => run(() => setActive(r, q))} />
                  {editing ? (
                    <span className="flex min-w-0 flex-1 items-center gap-1">
                      <input autoFocus aria-label="Query name" aria-invalid={!!why} className={cx('h-6 min-w-0 flex-1 rounded border px-1 text-xs', why ? 'border-danger' : 'border-line')} value={renaming.text}
                        onChange={(e) => setRenaming({ ...renaming, text: e.target.value })}
                        onKeyDown={(e) => { if (e.key === 'Enter' && !why) commitRename(); if (e.key === 'Escape') setRenaming(null); }} title={why ?? undefined} />
                      <button aria-label="Rename" disabled={!!why} className="text-ink-soft hover:text-ink disabled:opacity-40" onClick={commitRename}><Check size={13} /></button>
                      <button aria-label="Cancel" className="text-ink-soft hover:text-ink" onClick={() => setRenaming(null)}><X size={13} /></button>
                    </span>
                  ) : (
                    <>
                      <span className={cx('min-w-0 flex-1 truncate', active ? 'font-semibold text-accent-strong' : 'text-ink-soft')} title={q}>{q}{active && ' · used by the report'}</span>
                      <button aria-label={`Preview ${q}`} title={canPreview ? 'Preview the first rows' : 'Save the report to preview a new or renamed query'} disabled={!canPreview}
                        className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-ink disabled:opacity-30" onClick={() => setPreview(q)}><Eye size={13} /></button>
                      {s.editable && (
                        <>
                          <button aria-label={`Rename ${q}`} title="Rename" className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-ink" onClick={() => setRenaming({ source: s.id, query: q, text: q })}><Pencil size={12} /></button>
                          <button aria-label={`Delete ${q}`} title="Delete" className="rounded p-0.5 text-ink-faint hover:bg-surface hover:text-danger" onClick={() => run(() => deleteQuery(r, s.id, q))}><Trash2 size={12} /></button>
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
  const p = q.data;
  return (
    <Modal open={!!query} onOpenChange={(o) => { if (!o) onClose(); }} title={`Preview: ${query ?? ''}`} width={900}
      description="The first rows of the saved query, run as you with the report's parameter defaults."
      footer={<Button variant="ghost" onClick={onClose}>Close</Button>}>
      {q.isLoading && <p className="text-sm text-ink-soft">Running the query…</p>}
      {q.error && <p role="alert" className="text-sm text-danger">{(q.error as Error).message}</p>}
      {p?.error && <p role="alert" className="text-sm text-danger">{p.error}</p>}
      {p?.notes.map((n) => <p key={n} className="mb-1 text-xs text-[#7a5300]">{n}</p>)}
      {p?.columns && (
        <>
          <div className="max-h-[55vh] overflow-auto rounded border border-line">
            <table className="w-full border-collapse text-xs" aria-label="Preview rows">
              <thead className="sticky top-0 bg-sunken">
                <tr>{p.columns.map((c) => <th key={c.name} className="border-b border-line px-2 py-1 text-left font-semibold" title={c.type}>{c.name}</th>)}</tr>
              </thead>
              <tbody>
                {p.rows!.map((row, i) => (
                  <tr key={i} className="odd:bg-surface even:bg-sunken/40">
                    {row.map((v, j) => <td key={j} className={cx('max-w-[18rem] truncate border-b border-line px-2 py-0.5', v === null && 'text-ink-faint')} title={v ?? 'null'}>{v ?? 'null'}</td>)}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <p className="mt-2 text-xs text-ink-faint">{p.rows!.length} row{p.rows!.length === 1 ? '' : 's'}{p.more ? ' shown; the query returns more' : ''}.</p>
        </>
      )}
    </Modal>
  );
}
