/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Plus, X } from 'lucide-react';
import { useState } from 'react';
import { cx } from '@studio/common/components/ui';
import { PERIODS, fontOf, fontText } from './charts';
import type { ExpressionPropertyInfo } from './designerApi';
import { editorOf, listOf, textArray } from './functions';
import { hexOf } from './properties';
import { propertiesTexts as t } from '../i18n/properties';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * One property of an expression with the editor its role and type ask for (RD-5.2's function editor; RD-8.1 adds
 * colours, fonts, lists of texts and lengths of time for charts and their data).
 */
export function ExpressionProperty({ p, value, put, fields, groups, id, names, others }: {
  p: ExpressionPropertyInfo;
  value: unknown;
  /** undefined or '' leaves the property to the engine's default. */
  put: (value: string | undefined) => void;
  fields: string[];
  groups: string[];
  /** CWBA-1442: the names people read for fields ("Rating"); a field is still stored by its own name. */
  names?: ReadonlyMap<string, string>;
  /** CWBA-1442: fields that aren't the report's columns (report.date, parameters, env:: values), offered after them. */
  others?: ReadonlySet<string>;
  /** Unique on the page. */
  id: string;
}) {
  const text = typeof value === 'string' ? value : '';
  const title = p.description ?? p.label;
  const name = <>{p.label}{p.mandatory && ' *'}</>;
  const editor = editorOf(p, value);
  switch (editor) {
    case 'boolean':
      return <label title={title} className="flex items-center gap-1 text-sm"><input type="checkbox" checked={(text || p.default) === 'true'} onChange={(e) => put(e.target.checked ? 'true' : 'false')} /> {p.label}</label>;
    case 'field':
    case 'group': {
      const shown = editor === 'field' ? names?.get(text) : undefined;
      return (
        <label className={label} title={title}>{name}
          <input id={id} aria-label={p.label} list={`${id}-list`} className={input} value={text} onChange={(e) => put(e.target.value)} />
          <datalist id={`${id}-list`}>{(editor === 'group' ? groups : fields).map((o) => <option key={o} value={o} label={editor === 'field' ? names?.get(o) : undefined} />)}</datalist>
          {shown && <span className="truncate text-ink" title={t('expression.storedAs', { name: text })}>{shown}</span>}
        </label>
      );
    }
    case 'fields': {
      const items = listOf(value);
      return (
        <div className={label} title={title}>{name}
          <Items name={p.label} items={items} put={(x) => put(textArray(x))} names={names} />
          <select aria-label={t('expression.addTo', { name: p.label })} className={input} value="" onChange={(e) => e.target.value && put(textArray([...items, e.target.value]))}>
            <option value="">{t('expression.addField')}</option>
            {fieldOptions(fields.filter((x) => !items.includes(x) && !others?.has(x)), names)}
            {others && fields.some((x) => others.has(x) && !items.includes(x)) && (
              <optgroup label={t('expression.otherValues')}>{fieldOptions(fields.filter((x) => others.has(x) && !items.includes(x)), names)}</optgroup>
            )}
          </select>
        </div>
      );
    }
    case 'texts':
      return <div className={label} title={title}>{name}<Texts name={p.label} items={listOf(value)} put={(x) => put(textArray(x))} /></div>;
    case 'colors': {
      // a colour's place is its series, so an empty one (the engine's default colour) stays
      const items = listOf(value, true);
      const set = (k: number, c: string) => put(textArray(items.map((x, j) => (j === k ? c : x))));
      return (
        <div className={label} title={title}>{name}
          <ul aria-label={p.label} className="flex flex-wrap gap-1">
            {items.map((c, k) => (
              <li key={k} className="flex items-center rounded border border-line">
                <input type="color" aria-label={`${p.label} ${k + 1}`} className="h-6 w-7 cursor-pointer" value={hexOf(c || undefined)} onChange={(e) => set(k, e.target.value)} />
                <button aria-label={t('expression.removeNth', { name: p.label, n: k + 1 })} className="px-0.5" onClick={() => put(textArray(items.filter((_, j) => j !== k)))}><X size={11} /></button>
              </li>
            ))}
            <li><button className="flex h-6 items-center gap-0.5 rounded border border-dashed border-line px-1.5 text-xs" onClick={() => put(textArray([...items, '#4f81bd']))}><Plus size={11} /> {t('expression.addColor')}</button></li>
          </ul>
        </div>
      );
    }
    case 'color':
      return (
        <div className={label} title={title}>{name}
          <span className="flex gap-1">
            <input type="color" aria-label={t('expression.pick', { name: p.label })} className="h-8 w-9 shrink-0 cursor-pointer rounded-md border border-line" value={hexOf(text || undefined)} onChange={(e) => put(e.target.value)} />
            <input aria-label={p.label} className={input} value={text} placeholder={t('expression.default')} onChange={(e) => put(e.target.value)} />
          </span>
        </div>
      );
    case 'font': {
      const f = fontOf(text);
      return (
        <div className={label} title={title}>{name}
          <span className="flex items-center gap-1">
            <input aria-label={p.label} list={`${id}-fonts`} className={cx(input, 'min-w-0')} value={f.family} placeholder={t('expression.default')} onChange={(e) => put(fontText({ ...f, family: e.target.value }))} />
            <datalist id={`${id}-fonts`}>{['SansSerif', 'Serif', 'Monospaced', 'Arial', 'Times New Roman'].map((x) => <option key={x} value={x} />)}</datalist>
            <input aria-label={t('expression.size', { name: p.label })} inputMode="numeric" disabled={!f.family} className="h-8 w-12 shrink-0 rounded-md border border-line bg-surface px-2 text-sm text-ink" value={f.size} onChange={(e) => put(fontText({ ...f, size: e.target.value.replace(/\D/g, '') }))} />
            {(['bold', 'italic'] as const).map((k) => (
              <button key={k} type="button" aria-label={t(k === 'bold' ? 'expression.bold' : 'expression.italic', { name: p.label })} aria-pressed={f[k]} disabled={!f.family} onClick={() => put(fontText({ ...f, [k]: !f[k] }))}
                className={cx('h-8 w-7 shrink-0 rounded-md border text-sm disabled:opacity-40', k === 'bold' ? 'font-bold' : 'italic', f[k] ? 'border-accent bg-accent-soft text-accent-strong' : 'border-line')}>{k === 'bold' ? 'B' : 'I'}</button>
            ))}
          </span>
        </div>
      );
    }
    case 'choice':
    case 'period': {
      const options = editor === 'period' ? PERIODS : p.values!.map((x) => ({ label: x, value: x }));
      return (
        <label className={label} title={title}>{name}
          <select aria-label={p.label} className={input} value={text} onChange={(e) => put(e.target.value || undefined)}>
            <option value="">{t('expression.default')}</option>
            {text && !options.some((o) => o.value === text) && <option value={text}>{text}</option>}
            {options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
          </select>
        </label>
      );
    }
    case 'readonly':
      return <div className={label} title={title}>{p.label}<span className="text-sm text-ink-faint">{t('expression.readonly')}</span></div>;
    default:
      return (
        <label className={cx(label, editor === 'formula' && 'col-span-2')} title={title}>{name}
          <input aria-label={p.label} list={p.suggestions?.length ? `${id}-list` : undefined} className={cx(input, editor === 'formula' && 'font-mono text-[12px]')} inputMode={editor === 'number' ? 'decimal' : undefined}
            value={text} placeholder={editor === 'formula' ? '=[AMOUNT] * 2' : undefined} onChange={(e) => put(e.target.value)} />
          {!!p.suggestions?.length && <datalist id={`${id}-list`}>{p.suggestions.map((x) => <option key={x} value={x} />)}</datalist>}
        </label>
      );
  }
}

/** A field by the name people read, its stored name in the tooltip (CWBA-1442). */
function fieldOptions(fields: string[], names: ReadonlyMap<string, string> | undefined) {
  return fields.map((x) => <option key={x} value={x} title={names?.has(x) ? t('expression.storedAs', { name: x }) : undefined}>{names?.get(x) ?? x}</option>);
}

function Items({ name, items, put, names }: { name: string; items: string[]; put: (items: string[]) => void; names?: ReadonlyMap<string, string> }) {
  return (
    <ul aria-label={name} className="flex flex-wrap gap-1">
      {items.map((x, k) => {
        const shown = names?.get(x);
        return (
          <li key={`${x}-${k}`} title={shown ? t('expression.storedAs', { name: x }) : undefined}
            className={cx('flex items-center gap-1 rounded border border-line px-1.5 py-0.5 text-xs text-ink', !shown && 'font-mono')}>
            {shown ?? x}<button aria-label={t('expression.remove', { name: shown ?? x })} onClick={() => put(items.filter((_, j) => j !== k))}><X size={11} /></button>
          </li>
        );
      })}
    </ul>
  );
}

/** Texts typed one at a time: Enter or Add. */
function Texts({ name, items, put }: { name: string; items: string[]; put: (items: string[]) => void }) {
  const [next, setNext] = useState('');
  const add = () => {
    if (!next.trim()) return;
    put([...items, next.trim()]);
    setNext('');
  };
  return (
    <>
      <Items name={name} items={items} put={put} />
      <span className="flex gap-1">
        <input aria-label={t('expression.addTo', { name })} className={input} value={next} placeholder={t('expression.addText')} onChange={(e) => setNext(e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); add(); } }} onBlur={add} />
      </span>
    </>
  );
}
