/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ChevronDown, ChevronRight, Lock, RotateCcw } from 'lucide-react';
import { useEffect, useId, useMemo, useState } from 'react';
import { Button, cx, toast } from '@studio/common/components/ui';
import { formatApi, type DesignerElement, type DesignerMetadata, type DocValue } from './designerApi';
import type { Op, Edited } from './ops';
import type { BundleFile } from './resources';
import { keyChoices } from './texts';
import { ruledValue, type Ruled } from './styles';
import { hexOf, inherited, parse, rows, setOps, shared, showLength, type Row } from './properties';
import { FormulaEditor } from './FormulaEditor';
import { FormatEditor } from '@studio/common/report/FormatEditor';
import { ConditionalDialog } from './ConditionalDialog';
import type { FormatKind } from '@studio/common/report/formatPatterns';
import { formatKindOf, patternAttribute } from './formats';
import { propertiesTexts as t } from '../i18n/properties';
import { expressionOf, formulasOf, formulaOp, setFormulaOps, type FormulaRef } from './formulas';

/**
 * The property sheet (RD-2.1, CWBA-239): Style and Attributes tabs built from the engine's metadata for the selected
 * elements (the keys every selected type has), each with a typed editor: colour, font and other suggestions, choices,
 * lengths in points or percent, true/false, numbers, text. Inherited values are shown where an element sets none;
 * an edit applies to every selected element, as one undo step.
 */
/**
 * What the format dialog's answer changes: only the values that differ. The dialog shows "not set" and an empty text the
 * same way, so an empty answer keeps an element's own empty text (an empty null-value prints nothing; not set prints the
 * engine's default).
 */
export function formatOps(selected: DesignerElement[], patternName: string, pattern: string, nullText: string): Op[] {
  const CORE_NS = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
  return selected.flatMap((e) => {
    const own = e.attributes[CORE_NS] ?? {};
    return ([[patternName, pattern], ['null-value', nullText]] as const).flatMap(([name, text]): Op[] => {
      const now = own[name];
      const value = text || (now === '' ? '' : undefined);
      return value === now ? [] : [{ kind: 'attribute', id: e.id, ns: CORE_NS, name, value }];
    });
  });
}

export function PropertySheet({ md, report, selected, edit, locked, path, fileVersion, fixed, bundles, ruled, classes }: {
  md: DesignerMetadata | undefined;
  report: DesignerElement;
  /** The report (the formula editor's fields and data, RD-2.2). */
  path: string;
  fileVersion: string | null;
  selected: DesignerElement[];
  edit: (op: Op) => Edited;
  /** Why the selection can't be changed (a read-only part), if it can't. */
  locked?: string;
  /** Why a property of the selection can't be changed here, if it can't (RD-9.1: a crosstab's fields and titles). */
  fixed?: (selected: DesignerElement[], namespace: string | undefined, name: string) => string | undefined;
  /** RD-10.3: the report's resource bundles, for the key picker. */
  bundles?: Map<string, BundleFile[]>;
  /** RD-10.1: the styles elements get from the stylesheet's rules (the layout's), shown where an element sets none. */
  ruled?: Ruled;
  /** RD-10.1: the style classes the rules name, for the style-class picker (shown without Expert when there are some). */
  classes?: string[];
}) {
  const [tab, setTab] = useState<'style' | 'attributes' | 'expressions'>('style');
  const [editing, setEditing] = useState<FormulaRef | null>(null);
  /** RD-2.3: the property whose formula is being written (from its ƒ button). */
  const [writing, setWriting] = useState<{ row: Row; formula: string; existing: boolean } | null>(null);
  /** RD-2.4: the format editor for the selection's pattern (all selected elements share the kind). */
  const kinds = [...new Set(selected.map((e) => formatKindOf(e.type)))];
  const formatKind: FormatKind | null = kinds.length === 1 ? kinds[0] : null;
  const [formatting, setFormatting] = useState(false);
  const [conditional, setConditional] = useState(false);
  const CORE_NS = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
  const firstCore = selected[0]?.attributes[CORE_NS] ?? {};
  const formulas = selected.length === 1 ? formulasOf(selected[0]) : [];
  const [expert, setExpert] = useState(false);
  const [filter, setFilter] = useState('');
  const all = useMemo(() => {
    if (!md) return { styles: [], attributes: [] };
    const r = rows(md, selected, expert);
    // RD-10.1: the style class is an expert attribute; once the stylesheet names classes it is shown anyway
    const styleClass = (x: Row) => x.namespace === CORE_NS && x.name === 'style-class';
    if (!expert && classes?.length && !r.attributes.some(styleClass)) {
      const extra = rows(md, selected, true).attributes.find(styleClass);
      if (extra) return { ...r, attributes: [extra, ...r.attributes] };
    }
    return r;
  }, [md, selected, expert, classes?.length]); // eslint-disable-line react-hooks/exhaustive-deps
  const list = (tab === 'style' ? all.styles : all.attributes).map((r) => {
    const why = fixed && r.kind === 'attribute' ? fixed(selected, r.namespace, r.name) : undefined;
    if (why) return { ...r, readOnly: why };
    // RD-10.1: the classes the stylesheet's rules name
    if (r.kind === 'attribute' && r.namespace === CORE_NS && r.name === 'style-class' && classes?.length) {
      return { ...r, editor: 'text' as const, info: { ...r.info, suggestions: classes } };
    }
    // RD-10.3: the key picker
    const picked = r.kind === 'attribute' && bundles ? keyChoices(selected, r.namespace, r.name, bundles) : null;
    return picked ? { ...r, editor: 'text' as const, info: { ...r.info, suggestions: picked.suggestions }, suggestionLabels: picked.labels } : r;
  }).filter((r) => !filter || `${r.info.label} ${r.name} ${r.info.group ?? ''}`.toLowerCase().includes(filter.toLowerCase()));
  const groups = useMemo(() => {
    const g = new Map<string, Row[]>();
    for (const r of list) g.set(r.info.group ?? t('common.other'), [...(g.get(r.info.group ?? t('common.other')) ?? []), r]);
    return [...g.entries()];
  }, [list]);
  const [closed, setClosed] = useState<Set<string>>(new Set());
  const selKey = selected.map((e) => e.id).join(',');
  if (!md) return <p className="text-xs text-ink-faint">{t('sheet.loading')}</p>;
  if (!selected.length) return null;

  const set = (row: Row, value: string | undefined) => {
    const ops = setOps(selected, row, value);
    if (ops.length) edit(ops.length === 1 ? ops[0] : { kind: 'batch', ops });
  };
  return (
    <div className="flex flex-col gap-2">
      <div role="tablist" aria-label={t('sheet.tabs')} className="flex gap-1">
        {(['style', 'attributes', 'expressions'] as const).map((k) => (
          <button key={k} role="tab" aria-selected={tab === k} onClick={() => setTab(k)}
            className={cx('border-b-2 px-1.5 py-1 text-xs font-semibold', tab === k ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
            {k === 'style' ? t('sheet.style', { count: all.styles.length }) : k === 'attributes' ? t('sheet.attributes', { count: all.attributes.length }) : t('sheet.formulas', { count: formulas.length })}
          </button>
        ))}
      </div>
      {tab === 'expressions' && (
        <section aria-label={t('sheet.formulasLabel')}>
          {selected.length > 1 && <p className="text-xs text-ink-faint">{t('sheet.selectOne')}</p>}
          {selected.length === 1 && !formulas.length && <p className="text-xs text-ink-faint">{t('sheet.noFormulas')}</p>}
          <ul className="flex flex-col gap-1">
            {formulas.map((f) => (
              <li key={f.key} className="rounded-md border border-line p-1.5">
                <div className="flex items-center justify-between gap-2 text-xs">
                  <span className="font-medium">{f.label}</span>
                  <button className="text-accent hover:underline disabled:text-ink-faint" disabled={!!locked} onClick={() => setEditing(f)}>{t('sheet.editFormula')}</button>
                </div>
                <code className="block truncate text-xs text-ink-soft" title={f.formula}>{f.formula}</code>
              </li>
            ))}
          </ul>
        </section>
      )}
      <FormulaEditor open={!!writing} title={writing ? (selected.length > 1 ? t('sheet.formulaForMany', { label: writing.row.info.label, count: selected.length }) : t('sheet.formulaFor', { label: writing.row.info.label })) : ''}
        formula={writing?.formula ?? ''} path={path} fileVersion={fileVersion}
        onCancel={() => setWriting(null)}
        onRemove={writing?.existing ? () => { const ops = setFormulaOps(selected, writing.row.kind, writing.row.name, writing.row.namespace, undefined); edit(ops.length === 1 ? ops[0] : { kind: 'batch', ops }); setWriting(null); } : undefined}
        onSave={(text) => { if (writing) { const ops = setFormulaOps(selected, writing.row.kind, writing.row.name, writing.row.namespace, text); edit(ops.length === 1 ? ops[0] : { kind: 'batch', ops }); } setWriting(null); }} />
      <FormulaEditor open={!!editing} title={editing ? t('sheet.formulaNamed', { label: editing.label }) : ''} formula={editing?.formula ?? ''} path={path} fileVersion={fileVersion}
        onCancel={() => setEditing(null)}
        onSave={(text) => { if (editing && text !== editing.formula) edit(formulaOp(selected[0], editing, text)); setEditing(null); }} />
      {formatKind && !locked && (
        <Button size="sm" variant="ghost" className="self-start" onClick={() => setFormatting(true)}>
          {formatKind === 'message' ? t('sheet.editMessage') : formatKind === 'number' ? t('sheet.numberFormat') : t('sheet.dateFormat')}
        </Button>
      )}
      {selected.length === 1 && selected[0].type === 'number-field' && !locked && (
        <Button size="sm" variant="ghost" className="self-start" onClick={() => setConditional(true)}>{t('sheet.conditional')}</Button>
      )}
      {selected.length === 1 && selected[0].type === 'number-field' && (
        <ConditionalDialog open={conditional} el={selected[0]} report={report} path={path} fileVersion={fileVersion} edit={edit} onClose={() => setConditional(false)} />
      )}
      {formatKind && (
        <FormatEditor open={formatting} kind={formatKind} preview={formatApi.preview}
          pattern={typeof firstCore[patternAttribute(formatKind)] === 'string' ? (firstCore[patternAttribute(formatKind)] as string) : ''}
          nullText={typeof firstCore['null-value'] === 'string' ? (firstCore['null-value'] as string) : ''}
          onCancel={() => setFormatting(false)}
          onSave={(pattern, nullText) => {
            const ops = formatOps(selected, patternAttribute(formatKind), pattern, nullText);
            if (ops.length) edit({ kind: 'batch', ops });
            setFormatting(false);
          }} />
      )}
      {tab !== 'expressions' && <>
      <div className="flex items-center gap-2">
        <input aria-label={t('sheet.find')} placeholder={t('sheet.find')} value={filter} onChange={(e) => setFilter(e.target.value)}
          className="h-7 min-w-0 flex-1 rounded-md border border-line px-2 text-xs" />
        <label className="flex shrink-0 items-center gap-1 text-xs text-ink-soft"><input type="checkbox" checked={expert} onChange={(e) => setExpert(e.target.checked)} /> {t('sheet.expert')}</label>
      </div>
      {selected.length > 1 && <p className="text-xs text-ink-faint">{t('sheet.showingAll', { count: selected.length })}</p>}
      {locked && <p className="flex gap-1 text-xs text-[#7a5300]"><Lock size={12} className="mt-0.5 shrink-0" /> {locked}</p>}
      {groups.map(([g, rs]) => (
        <section key={g} aria-label={g}>
          <button className="flex w-full items-center gap-1 py-0.5 text-left text-xs font-semibold uppercase tracking-wide text-ink-soft" aria-expanded={!closed.has(g)}
            onClick={() => setClosed((c) => { const n = new Set(c); if (n.has(g)) n.delete(g); else n.add(g); return n; })}>
            {closed.has(g) ? <ChevronRight size={12} /> : <ChevronDown size={12} />} {g}
          </button>
          {/* a row belongs to the selection it shows: a new selection gets new rows, so text typed for the
              old one (and committed when its box loses focus) is never applied to the new one */}
          {!closed.has(g) && rs.map((r) => <PropertyRow key={`${r.key}@${selKey}`} row={r} report={report} selected={selected} ruled={ruled} disabled={!!locked} onSet={(v) => set(r, v)}
            onFormula={(formula, existing) => setWriting({ row: r, formula, existing })} />)}
        </section>
      ))}
      {!list.length && <p className="text-xs text-ink-faint">{filter ? t('sheet.noMatch') : t('sheet.noProperties')}</p>}
      </>}
    </div>
  );
}

function PropertyRow({ row, report, selected, ruled, disabled, onSet, onFormula }: {
  row: Row; report: DesignerElement; selected: DesignerElement[]; ruled?: Ruled; disabled: boolean; onSet: (v: string | undefined) => void;
  /** RD-2.3: open the formula editor for this property. */
  onFormula: (formula: string, existing: boolean) => void;
}) {
  // the property's expression on every selected element (shown when they agree)
  const exprs = selected.map((e) => expressionOf(e, row.kind, row.name, row.namespace));
  const expr = exprs.every((x) => JSON.stringify(x) === JSON.stringify(exprs[0])) ? exprs[0] : null;
  const anyExpr = exprs.some(Boolean);
  const { value, mixed } = shared(selected, row);
  // RD-10.1: a rule's value wins over what the bands pass down, as the engine resolves them
  const rule = row.kind === 'style' && value === undefined && !mixed && selected.length === 1 ? ruledValue(ruled, selected[0].id, row.name) : null;
  const inh = rule ? { value: rule.value, why: t('row.rule', { rule: rule.rule }) }
    : row.kind === 'style' && row.info.inheritable && value === undefined && !mixed && selected.length === 1
      ? (() => { const i = inherited(report, selected[0].id, row.name); return i ? { value: i.value, why: t('row.inherited') } : null; })() : null;
  const text = (v: DocValue | undefined) => (typeof v === 'string' ? (row.editor === 'length' ? showLength(v) : v) : '');
  // elements that differ show "(mixed)", never one of their values
  const [draft, setDraft] = useState(mixed ? '' : text(value));
  useEffect(() => setDraft(mixed ? '' : text(value)), [value, mixed, row.key]); // eslint-disable-line react-hooks/exhaustive-deps
  const structured = value !== undefined && typeof value !== 'string';
  const ro = disabled || !!row.readOnly || !!row.formulaOnly || structured;
  const commit = (typed: string) => {
    // leaving a box whose text wasn't changed edits nothing (34% shown for the stored -34.0 is the same value)
    if (typed === (mixed ? '' : text(value))) return;
    const r = parse(row, typed);
    if ('error' in r) {
      toast(t('common.labelError', { label: row.info.label, error: r.error }), 'error');
      setDraft(mixed ? '' : text(value));
      return;
    }
    if (mixed && r.value === undefined && typed.trim() === '') return; // leaving a mixed box empty changes nothing
    if (r.value !== (typeof value === 'string' ? value : undefined) || mixed) onSet(r.value);
  };
  const placeholder = mixed ? t('row.mixed') : inh ? `${text(inh.value)} (${inh.why})` : '';
  // unique on the page, which also has the other open reports
  const id = `prop-${useId()}`;
  const listId = row.info.suggestions?.length ? `${id}-list` : undefined;
  const input = 'h-7 w-full min-w-0 rounded border border-line bg-surface px-1.5 text-xs text-ink disabled:bg-sunken disabled:text-ink-soft';
  let editor: React.ReactNode;
  if (ro) {
    editor = <span className="truncate text-xs text-ink-soft" title={row.readOnly ?? row.formulaOnly ?? (structured ? JSON.stringify(value) : undefined)}>{structured ? t('row.structured') : text(value) || placeholder || (anyExpr ? undefined : row.formulaOnly) || '—'}</span>;
  } else if (row.editor === 'boolean' || row.editor === 'choice') {
    const opts = row.editor === 'boolean' ? ['true', 'false'] : row.info.values!;
    editor = (
      <select id={id} className={input} value={mixed ? '\u0000' : typeof value === 'string' ? value : ''} onChange={(e) => onSet(e.target.value || undefined)}>
        {mixed && <option value={'\u0000'} disabled>{t('row.mixed')}</option>}
        <option value="">{inh ? `${text(inh.value)} (${inh.why})` : t('row.notSet')}</option>
        {opts.map((o) => <option key={o} value={o}>{o}</option>)}
      </select>
    );
  } else if (row.editor === 'color') {
    editor = (
      <span className="flex min-w-0 items-center gap-1">
        <input type="color" aria-label={t('row.colour', { label: row.info.label })} className="h-7 w-8 shrink-0 cursor-pointer rounded border border-line p-0.5" value={hexOf(value ?? inh?.value)} onChange={(e) => onSet(e.target.value)} />
        <input id={id} className={input} value={draft} placeholder={placeholder} onChange={(e) => setDraft(e.target.value)} onBlur={() => commit(draft)} onKeyDown={(e) => { if (e.key === 'Enter') commit(draft); }} />
      </span>
    );
  } else if (row.editor === 'longtext') {
    editor = <textarea id={id} rows={2} className={cx(input, 'h-auto py-1')} value={draft} placeholder={placeholder} onChange={(e) => setDraft(e.target.value)} onBlur={() => commit(draft)} />;
  } else {
    editor = (
      <>
        <input id={id} list={listId} inputMode={row.editor === 'number' || row.editor === 'length' ? 'decimal' : undefined} className={input} value={draft} placeholder={placeholder}
          onChange={(e) => setDraft(e.target.value)} onBlur={() => commit(draft)} onKeyDown={(e) => { if (e.key === 'Enter') commit(draft); }} />
        {listId && <datalist id={listId}>{row.info.suggestions!.slice(0, 200).map((s) => <option key={s} value={s} label={row.suggestionLabels?.[s] || undefined} />)}</datalist>}
      </>
    );
  }
  const canFormula = !disabled && !row.readOnly && (!expr || expr.formula !== undefined) && !(anyExpr && !expr);
  return (
    <div className="py-0.5" data-property={row.name}>
    <div className="grid grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)_16px_16px] items-center gap-1.5">
      <label htmlFor={id} className={cx('truncate text-xs', value !== undefined ? 'font-medium text-ink' : 'text-ink-soft')} title={`${row.info.label} (${row.name})${row.info.description ? `: ${row.info.description}` : ''}${row.readOnly ? `. ${row.readOnly}` : ''}`}>
        {row.info.label}
      </label>
      {editor}
      {value !== undefined && !ro ? (
        <button aria-label={t('row.clear', { label: row.info.label })} title={t('row.clearTitle')} className="text-ink-faint hover:text-ink" onClick={() => onSet(undefined)}><RotateCcw size={12} /></button>
      ) : <span />}
      <button aria-label={t('row.formulaFor', { label: row.info.label })} aria-pressed={!!expr} disabled={!canFormula}
        title={expr?.formula ? t('row.computedFormula', { formula: expr.formula }) : expr ? t('row.computedBy', { name: expr.className?.split('.').pop() }) : anyExpr ? t('row.differentTitle') : t('row.compute')}
        className={cx('font-serif text-[13px] italic leading-none disabled:opacity-30', anyExpr ? 'font-bold text-accent' : 'text-ink-faint hover:text-ink')}
        onClick={() => onFormula(expr?.formula ?? '=', !!expr)}>ƒ</button>
    </div>
    {anyExpr && (
      <code className="ml-1 block truncate text-xs text-accent" title={expr?.formula ?? undefined}>
        {expr?.formula ?? (expr ? `${expr.className?.split('.').pop()}` : t('row.different'))}
      </code>
    )}
    </div>
  );
}
