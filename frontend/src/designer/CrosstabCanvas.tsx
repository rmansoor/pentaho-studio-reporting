/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { cx } from '@studio/common/components/ui';
import { cssFor, designText, inherit, type StyleMap } from './canvasStyle';
import { crosstabParts, partsOutdated } from './crosstab';
import type { DesignerElement } from './designerApi';
import { designerTexts as t } from '../i18n/designer';

/**
 * RD-9.1: a crosstab in its own tab, drawn as its table once: a column for each column field's values and totals, a
 * row for each row field's. Each box is one of the headers or cells the server made; its elements are selected here
 * and styled with the property sheet. Where the boxes are follows from the definition, so nothing is dragged.
 */
export function CrosstabCanvas({ report, zoom, selection, onSelect, onEdit }: {
  report: DesignerElement; zoom: number; selection: string[]; onSelect: (ids: string[]) => void; onEdit: () => void;
}) {
  const parts = crosstabParts(report);
  if (!parts) return <p className="text-sm text-ink-soft">{report.id.startsWith('new:') ? t('crosstab.saveFirst') : t('crosstab.notSetUp')}</p>;
  const { others, rows, columns, details, cell } = parts;
  const shown = columns.filter((c) => c.totals);
  const styles = inherited(report);
  const box = (band: DesignerElement | undefined, label: string, more: { span?: number; dim?: boolean } = {}) => (
    <Box key={label} band={band} label={label} styles={styles} zoom={zoom} selection={selection} onSelect={onSelect} {...more} />
  );
  const corner = <td colSpan={rows.length} className="border border-dashed border-line" />;
  return (
    <div className="w-fit">
      {partsOutdated(report) && <p role="status" className="mb-2 text-xs text-ink-soft">{t('crosstab.changed')}</p>}
      {others.map((o) => (
        <table key={o.group.id} className="mb-2 border-collapse"><tbody><tr>{box(o.header, t('crosstab.forEach', { field: o.field }))}</tr></tbody></table>
      ))}
      <table aria-label={t('crosstab.table')} className="border-collapse bg-surface shadow-sm">
        <tbody>
          {columns.map((c, i) => [
            <tr key={`${c.field}-title`}>{corner}{box(c.title, t('crosstab.titleOf', { field: c.field }), { span: 1 + shown.length })}</tr>,
            <tr key={c.field}>{corner}{box(c.header, `${c.field}`)}{shown.map((tot) => (tot.field === c.field ? box(c.summary, t('crosstab.totalOf', { field: c.field }))
              : <td key={tot.field} className={cx('border border-line', columns.findIndex((x) => x.field === tot.field) < i && 'border-t-0')} />))}</tr>,
          ])}
          <tr>{rows.map((r) => box(r.title, t('crosstab.titleOf', { field: r.field })))}{box(details, t('crosstab.measureTitles'))}{shown.map((tot) => box(details, t('crosstab.measureTitlesTotal', { field: tot.field }), { dim: true }))}</tr>
          <tr>{rows.map((r) => box(r.header, r.field))}{box(cell(null, null), t('crosstab.values'))}{shown.map((tot) => box(cell(null, tot.field), t('crosstab.valuesTotal', { field: tot.field })))}</tr>
          {[...rows].reverse().filter((r) => r.totals).map((r) => (
            <tr key={r.field}>{box(r.summary, t('crosstab.totalOf', { field: r.field }), { span: rows.length })}{box(cell(r.field, null), t('crosstab.totalValues', { field: r.field }))}
              {shown.map((tot) => box(cell(r.field, tot.field), t('crosstab.totalOfBoth', { row: r.field, column: tot.field })))}</tr>
          ))}
        </tbody>
      </table>
      <p className="mt-2 text-xs text-ink-faint">{t('crosstab.hint')} <button className="text-accent hover:underline" onClick={onEdit}>{t('crosstab.edit')}</button></p>
    </div>
  );
}

/** Each element's inherited text styles, from the crosstab down. */
function inherited(report: DesignerElement): Map<string, StyleMap> {
  const out = new Map<string, StyleMap>();
  const walk = (e: DesignerElement, parent: StyleMap) => {
    out.set(e.id, parent);
    const mine = inherit(parent, e);
    (e.children ?? []).forEach((c) => walk(c, mine));
  };
  walk(report, {});
  return out;
}

function Box({ band, label, styles, zoom, selection, onSelect, span, dim }: {
  band: DesignerElement | undefined; label: string; styles: Map<string, StyleMap>; zoom: number; selection: string[]; onSelect: (ids: string[]) => void; span?: number; dim?: boolean;
}) {
  if (!band) return <td colSpan={span} aria-label={label} title={t('crosstab.saveToSee')} className="min-w-24 border border-line bg-sunken px-2 text-center text-xs italic text-ink-faint">{t('crosstab.afterSaving')}</td>;
  const css = cssFor(band, styles.get(band.id) ?? {}, zoom);
  const on = selection.includes(band.id);
  return (
    <td colSpan={span} aria-label={label} title={label} data-crosstab-band={band.id} onClick={(e) => { if (e.target === e.currentTarget) onSelect([band.id]); }}
      className={cx('min-w-24 cursor-pointer border border-line p-0 align-middle', on && 'outline outline-2 -outline-offset-2 outline-accent', dim && 'opacity-50')} style={{ ...css, height: 24 * zoom }}>
      <span className="pointer-events-none flex">
        {(band.children ?? []).map((e) => (
          <button key={e.id} type="button" data-element={e.id} aria-pressed={selection.includes(e.id)} title={`${e.type}${e.name && !e.name.startsWith('anonymous') ? ` · ${e.name}` : ''}`}
            onClick={(ev) => onSelect(ev.shiftKey || ev.metaKey || ev.ctrlKey ? (selection.includes(e.id) ? selection.filter((x) => x !== e.id) : [...selection, e.id]) : [e.id])}
            className={cx('pointer-events-auto min-w-0 flex-1 truncate', selection.includes(e.id) ? 'outline outline-2 -outline-offset-2 outline-accent' : 'hover:bg-accent-soft/40')}
            style={{ ...cssFor(e, styles.get(e.id) ?? {}, zoom), padding: `${2 * zoom}px ${4 * zoom}px` }}>{designText(e) || ' '}</button>
        ))}
      </span>
    </td>
  );
}
