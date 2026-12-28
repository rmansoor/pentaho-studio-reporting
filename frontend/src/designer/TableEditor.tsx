/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Plus, Trash2, X } from 'lucide-react';
import { afterEdit } from './dataChange';
import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import type { DataSource, DesignerDocument, StaticTable } from './designerApi';
import type { Op, Edited } from './ops';
import { sourcesTexts as tx } from '../i18n/sources';
import { TABLE_LIMITS, TABLE_TYPES, newTableSource, sqlEditOp, tableReason, typeLabel, valueReason } from './dataSources';

const cell = 'h-7 w-full min-w-[7rem] rounded border border-transparent bg-transparent px-1 text-xs hover:border-line focus:border-accent focus:bg-surface';

/**
 * The static table editor (RD-3.5, CWBA-249): a table data source's tables as a grid: typed columns (add, rename,
 * retype, remove) and rows (add, remove). Values are checked against their column's type here and converted by the
 * engine's converters on the server; tables are bounded.
 */
export function TableEditor({ doc, sourceId, edit, onClose }: {
  doc: DesignerDocument;
  sourceId: string | null;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState('');
  useEffect(() => {
    if (!sourceId) return;
    const s = sourceId === 'new' ? newTableSource((r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.table) return null;
  const t: StaticTable = src.table.tables[active] ?? { columns: [], rows: [] };
  const setT = (next: StaticTable) => setSrc({ ...src, table: { tables: { ...src.table!.tables, [active]: next } } });
  const setCell = (ri: number, ci: number, v: string) => setT({ ...t, rows: t.rows.map((row, i) => (i === ri ? t.columns.map((_, j) => (j === ci ? (v === '' ? null : v) : row[j] ?? null)) : row)) });
  const addColumn = () => {
    let n = t.columns.length + 1;
    while (t.columns.some((c) => c.name === `Column ${n}`)) n++;
    setT({ columns: [...t.columns, { name: `Column ${n}`, type: 'java.lang.String' }], rows: t.rows.map((row) => [...row, null]) });
  };
  const removeColumn = (ci: number) => setT({ columns: t.columns.filter((_, j) => j !== ci), rows: t.rows.map((row) => row.filter((_, j) => j !== ci)) });
  const apply = () => {
    for (const q of src.queries) {
      const why = src.table!.tables[q] ? tableReason(src.table!.tables[q]) : null;
      if (why) {
        setActive(q);
        return toast(tx('common.named', { name: q, problem: why }), 'error');
      }
    }
    afterEdit(edit(sqlEditOp(r, src, {})), onClose);
  };
  const tooBig = t.rows.length >= TABLE_LIMITS.rows || (t.columns.length + 1) * t.rows.length > TABLE_LIMITS.cells;
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? tx('table.newTitle') : tx('table.title', { name: src.label })} width={1000}
      description={tx('table.description', { columns: TABLE_LIMITS.columns, rows: TABLE_LIMITS.rows })}
      footer={<><span className="mr-auto text-xs text-ink-faint">{tx('table.count', { rows: t.rows.length, columns: t.columns.length })}</span>
        <Button variant="ghost" onClick={onClose}>{tx('common.cancel')}</Button><Button onClick={apply}>{tx('common.apply')}</Button></>}>
      {src.queries.length > 1 && (
        <div role="tablist" aria-label={tx('table.tables')} className="mb-2 flex gap-1">
          {src.queries.map((q) => (
            <button key={q} role="tab" aria-selected={q === active} onClick={() => setActive(q)}
              className={cx('rounded px-2 py-1 text-xs', q === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{q}</button>
          ))}
        </div>
      )}
      <div className="max-h-[60vh] overflow-auto rounded border border-line">
        <table aria-label={tx('table.table', { name: active })} className="border-collapse text-xs">
          <thead className="sticky top-0 z-10 bg-sunken">
            <tr>
              <th className="w-8" />
              {t.columns.map((c, ci) => (
                <th key={ci} className="border-b border-l border-line p-1 text-left align-top">
                  <div className="flex items-center gap-1">
                    <input aria-label={tx('table.columnName', { n: ci + 1 })} className={cx(cell, 'font-semibold')} value={c.name}
                      onChange={(e) => setT({ ...t, columns: t.columns.map((x, j) => (j === ci ? { ...x, name: e.target.value } : x)) })} />
                    <button aria-label={tx('table.removeColumn', { name: c.name })} title={tx('table.removeColumnTitle')} className="text-ink-faint hover:text-danger" onClick={() => removeColumn(ci)}><X size={12} /></button>
                  </div>
                  <select aria-label={tx('table.columnType', { name: c.name })} className="mt-0.5 h-6 w-full rounded border border-line bg-surface text-xs font-normal" value={c.type}
                    onChange={(e) => setT({ ...t, columns: t.columns.map((x, j) => (j === ci ? { ...x, type: e.target.value } : x)) })}>
                    {!TABLE_TYPES.some(([v]) => v === c.type) && <option value={c.type}>{tx('table.chooseAnother', { type: c.type })}</option>}
                    {TABLE_TYPES.map(([v]) => <option key={v} value={v}>{typeLabel(v)}</option>)}
                  </select>
                </th>
              ))}
              <th className="border-b border-l border-line p-1 align-top">
                <button aria-label={tx('table.addColumn')} title={tx('table.addColumn')} disabled={t.columns.length >= TABLE_LIMITS.columns} className="rounded p-1 text-ink-faint hover:bg-surface hover:text-ink disabled:opacity-30" onClick={addColumn}><Plus size={13} /></button>
              </th>
            </tr>
          </thead>
          <tbody>
            {t.rows.map((row, ri) => (
              <tr key={ri} className="odd:bg-surface even:bg-sunken/30">
                <td className="px-1 text-right text-xs text-ink-faint">{ri + 1}</td>
                {t.columns.map((c, ci) => {
                  const v = row[ci] ?? null;
                  const why = valueReason(c.type, v);
                  return (
                    <td key={ci} className="border-l border-line">
                      <input aria-label={tx('table.cell', { n: String(ri + 1), name: c.name })} aria-invalid={!!why} title={why ?? undefined} className={cx(cell, why && 'border-danger text-danger')}
                        value={v ?? ''} placeholder="null" onChange={(e) => setCell(ri, ci, e.target.value)} />
                    </td>
                  );
                })}
                <td className="border-l border-line px-1">
                  <button aria-label={tx('table.removeRow', { n: String(ri + 1) })} title={tx('table.removeRowTitle')} className="text-ink-faint hover:text-danger" onClick={() => setT({ ...t, rows: t.rows.filter((_, i) => i !== ri) })}><Trash2 size={12} /></button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <Button size="sm" variant="ghost" className="mt-2" disabled={!t.columns.length || tooBig} onClick={() => setT({ ...t, rows: [...t.rows, t.columns.map(() => null)] })}><Plus size={13} /> {tx('table.addRow')}</Button>
    </Modal>
  );
}
