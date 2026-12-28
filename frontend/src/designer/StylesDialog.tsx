/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useMemo, useState } from 'react';
import { ArrowDown, ArrowUp, Plus, Trash2, Upload, X } from 'lucide-react';
import { Button, Modal, toast } from '@studio/common/components/ui';
import type { DesignerDocument, DesignerMetadata, DocValue } from './designerApi';
import type { Edited, Op } from './ops';
import { hexOf, showLength, type Row } from './properties';
import { STYLE_FILE, upload, withFile, type BundleFile } from './resources';
import {
  MAX_RULES, moved, newStyleFile, selectorProblem, setStyle, sheetOf, styleFiles, styleRows, withRule, type StyleRule,
} from './styles';
import { propertiesTexts as t } from '../i18n/properties';

const REPORT = '';

/**
 * The stylesheet editor (RD-10.1, CWBA-267), as Report Designer's style definition editor: the report's own rules, or
 * those of a style file the report holds, each a selector and the styles it gives; and which style file the report
 * also uses. Each change is an undo step; the next save writes them.
 */
export function StylesDialog({ open, doc, md, edit, onClose, readOnly }: {
  open: boolean; doc: DesignerDocument; md: DesignerMetadata | undefined; edit: (op: Op) => Edited; onClose: () => void; readOnly?: boolean;
}) {
  const whole = doc.whole ?? doc;
  const sheet = sheetOf(doc);
  const files = styleFiles(doc);
  const [shown, setShown] = useState(REPORT);
  const file = files.find((f) => f.path === shown);
  const target = file ? REPORT + file.path : REPORT;
  const rules: StyleRule[] | undefined = file ? file.rules : sheet.rules;
  const [newSelector, setNewSelector] = useState('');
  const [newFile, setNewFile] = useState('');
  const rows = useMemo(() => (md ? styleRows(md) : []), [md]);
  useEffect(() => {
    if (!open) setShown(REPORT);
  }, [open]);

  const setRules = (next: StyleRule[], done?: string) => {
    const op: Op = file
      ? { kind: 'resources', resources: (whole.resources ?? []).map((f) => (f.path === file.path ? { ...f, rules: next } : f)) }
      : { kind: 'stylesheet', stylesheet: { ...sheet, rules: next } };
    if (edit(op) !== false && done) toast(done);
  };
  const addFile = (f: BundleFile, done: string) => {
    if (edit({ kind: 'resources', resources: withFile(whole.resources ?? [], f) }) !== false) {
      toast(done);
      setShown(f.path);
    }
  };
  const onAddRule = () => {
    const problem = selectorProblem(newSelector);
    if (problem) return toast(problem, 'error');
    if ((rules?.length ?? 0) >= MAX_RULES) return toast(t('styles.maxRules', { max: MAX_RULES }), 'error');
    setRules([...(rules ?? []), { selectors: newSelector.trim(), styles: {} }], t('styles.addedRule', { selector: newSelector.trim() }));
    setNewSelector('');
  };
  const onNewFile = () => {
    const r = newStyleFile(whole.resources ?? [], newFile);
    if ('error' in r) return toast(r.error, 'error');
    addFile(r, t('styles.addedFile', { path: r.path }));
    setNewFile('');
  };
  const onUpload = async (f: File | undefined) => {
    if (!f) return;
    const r = await upload(f, f.name);
    if ('error' in r) return toast(r.error, 'error');
    if (!r.path.endsWith(STYLE_FILE)) return toast(t('styles.chooseFile', { ext: STYLE_FILE }), 'error');
    addFile(r, t('styles.addedUpload', { path: r.path }));
  };
  const setReference = (ref: string) => {
    edit({ kind: 'stylesheet', stylesheet: { ...sheet, reference: ref || null, referenceKept: undefined } });
  };

  const input = 'h-7 w-full min-w-0 rounded border border-line bg-surface px-1.5 text-xs text-ink';
  const ro = readOnly;
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('styles.title')} width={860}
      description={t('styles.description')}
      footer={<Button onClick={onClose}>{t('common.done')}</Button>}>
      <div className="mb-3 flex flex-wrap items-end gap-3 text-sm">
        <label className="flex items-center gap-1.5">{t('styles.rulesOf')}
          <select aria-label={t('styles.rulesOf')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs" value={target} onChange={(e) => setShown(e.target.value)}>
            <option value={REPORT}>{t('styles.thisReport')}</option>
            {files.map((f) => <option key={f.path} value={f.path}>{f.path}</option>)}
          </select>
        </label>
        <label className="flex items-center gap-1.5">{t('styles.alsoUses')}
          <select aria-label={t('styles.fileUsed')} disabled={ro || sheet.referenceFixed} className="h-7 rounded-md border border-line bg-surface px-1 text-xs"
            value={sheet.reference ?? ''} onChange={(e) => setReference(e.target.value)}>
            <option value="">{t('styles.noFile')}</option>
            {sheet.reference && sheet.referenceKept && <option value={sheet.reference}>{t('styles.outside', { path: sheet.reference })}</option>}
            {files.map((f) => <option key={f.path} value={f.path}>{f.path}</option>)}
          </select>
        </label>
        {!ro && (
          <div className="ml-auto flex items-center gap-1">
            <form className="flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onNewFile(); }}>
              <input aria-label={t('styles.newFileName')} placeholder={t('styles.newFile')} className={`${input} w-36`} value={newFile} onChange={(e) => setNewFile(e.target.value)} />
              <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> {t('styles.file')}</Button>
            </form>
            <label className="inline-flex h-7 cursor-pointer items-center gap-1 rounded-md px-2 text-xs text-ink-soft hover:bg-sunken">
              <Upload size={14} /> {t('styles.upload')}
              <input type="file" accept={STYLE_FILE} aria-label={t('styles.uploadLabel')} className="sr-only" onChange={(e) => { void onUpload(e.target.files?.[0]); e.target.value = ''; }} />
            </label>
          </div>
        )}
      </div>
      {sheet.referenceKept && sheet.reference && (
        <p className="mb-2 text-xs text-ink-soft">
          {t('styles.kept', { path: sheet.reference })}
        </p>
      )}
      {file && !file.rules && <p className="text-xs text-ink-faint">{t('styles.readOnSave', { path: file.path })}</p>}
      {rules && (
        <ul className="flex max-h-[55vh] flex-col gap-2 overflow-auto" aria-label={t('styles.rules')}>
          {rules.map((r, i) => (
            <RuleCard key={`${target}#${r.id ?? `n${i}`}#${i}`} rule={r} index={i} count={rules.length} rows={rows} readOnly={ro || !!r.readOnly}
              onChange={(next) => setRules(withRule(rules, i, next))}
              onMove={(by) => setRules(moved(rules, i, by))}
              onRemove={() => setRules(withRule(rules, i, null), t('styles.removedRule', { selector: r.selectors }))} />
          ))}
          {!rules.length && <li className="text-xs text-ink-faint">{t('styles.noRules')}</li>}
        </ul>
      )}
      {rules && !ro && (
        <form className="mt-3 flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddRule(); }}>
          <input aria-label={t('styles.newSelector')} placeholder={t('styles.selectorPlaceholder')} className={`${input} max-w-md`}
            value={newSelector} onChange={(e) => setNewSelector(e.target.value)} />
          <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> {t('styles.rule')}</Button>
        </form>
      )}
    </Modal>
  );
}

function RuleCard({ rule, index, count, rows, readOnly, onChange, onMove, onRemove }: {
  rule: StyleRule; index: number; count: number; rows: Row[]; readOnly: boolean;
  onChange: (r: StyleRule) => void; onMove: (by: -1 | 1) => void; onRemove: () => void;
}) {
  const [selector, setSelector] = useState(rule.selectors);
  useEffect(() => setSelector(rule.selectors), [rule.selectors]);
  const commitSelector = () => {
    if (selector.trim() === rule.selectors) return;
    const problem = selectorProblem(selector);
    if (problem) {
      toast(problem, 'error');
      setSelector(rule.selectors);
      return;
    }
    onChange({ ...rule, selectors: selector.trim() });
  };
  const byName = new Map(rows.map((r) => [r.name, r]));
  const set = Object.keys(rule.styles);
  const free = rows.filter((r) => !(r.name in rule.styles));
  const n = index + 1;
  const label = t('styles.ruleN', { n });
  return (
    <li className="rounded-md border border-line p-2" aria-label={label}>
      <div className="flex items-center gap-1">
        <input aria-label={t('styles.selector', { n })} disabled={readOnly} className="h-7 min-w-0 flex-1 rounded border border-line bg-surface px-1.5 font-mono text-xs text-ink disabled:bg-sunken"
          value={selector} onChange={(e) => setSelector(e.target.value)} onBlur={commitSelector} onKeyDown={(e) => { if (e.key === 'Enter') commitSelector(); }} />
        {!readOnly && <>
          <Button size="sm" variant="ghost" aria-label={t('styles.moveUp', { n })} disabled={index === 0} onClick={() => onMove(-1)}><ArrowUp size={13} /></Button>
          <Button size="sm" variant="ghost" aria-label={t('styles.moveDown', { n })} disabled={index === count - 1} onClick={() => onMove(1)}><ArrowDown size={13} /></Button>
          <Button size="sm" variant="ghost" aria-label={t('styles.remove', { n })} onClick={onRemove}><Trash2 size={13} /></Button>
        </>}
      </div>
      {rule.readOnly && <p className="mt-1 text-xs text-ink-soft">{rule.readOnly}</p>}
      <div className="mt-1.5 grid grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)_20px] items-center gap-x-2 gap-y-1">
        {set.map((name) => (
          <StyleValue key={name} name={name} row={byName.get(name)} value={rule.styles[name]} readOnly={readOnly}
            onSet={(text) => {
              const row = byName.get(name);
              if (!row) return;
              const r = setStyle(rule, row, text);
              if ('error' in r) return toast(r.error, 'error');
              onChange(r);
            }}
            onRemove={() => {
              const styles = { ...rule.styles };
              delete styles[name];
              onChange({ ...rule, styles });
            }} />
        ))}
      </div>
      {!readOnly && (
        <select aria-label={t('styles.addStyleTo', { n })} className="mt-1.5 h-7 rounded-md border border-line bg-surface px-1 text-xs text-ink-soft" value=""
          onChange={(e) => {
            const row = byName.get(e.target.value);
            if (!row) return;
            const first = row.editor === 'boolean' ? 'true' : row.editor === 'choice' ? row.info.values![0] : row.editor === 'color' ? '#000000' : row.info.suggestions?.[0] ?? '';
            if (first === '') {
              onChange({ ...rule, styles: { ...rule.styles, [row.name]: row.editor === 'number' || row.editor === 'length' ? '10' : '' } });
              return;
            }
            const r = setStyle(rule, row, first);
            if (!('error' in r)) onChange(r);
          }}>
          <option value="">{t('styles.addStyle')}</option>
          {free.map((r) => <option key={r.name} value={r.name}>{r.info.group ? `${r.info.group}: ` : ''}{r.info.label}</option>)}
        </select>
      )}
    </li>
  );
}

function StyleValue({ name, row, value, readOnly, onSet, onRemove }: {
  name: string; row: Row | undefined; value: DocValue; readOnly: boolean; onSet: (text: string) => void; onRemove: () => void;
}) {
  const text = typeof value === 'string' ? (row?.editor === 'length' ? showLength(value) : value) : '';
  const [draft, setDraft] = useState(text);
  useEffect(() => setDraft(text), [text]);
  const label = row?.info.label ?? name;
  const input = 'h-7 w-full min-w-0 rounded border border-line bg-surface px-1.5 text-xs text-ink disabled:bg-sunken';
  const commit = () => { if (draft !== text) onSet(draft); };
  const fixed = readOnly || !row || typeof value !== 'string';
  let editor: React.ReactNode;
  if (fixed) {
    editor = <span className="truncate text-xs text-ink-soft">{typeof value === 'string' ? text : t('row.structured')}</span>;
  } else if (row.editor === 'boolean' || row.editor === 'choice') {
    editor = (
      <select aria-label={label} className={input} value={text} onChange={(e) => onSet(e.target.value)}>
        {(row.editor === 'boolean' ? ['true', 'false'] : row.info.values!).map((o) => <option key={o} value={o}>{o}</option>)}
      </select>
    );
  } else {
    const listId = row.info.suggestions?.length ? `style-${name}-list` : undefined;
    editor = (
      <span className="flex min-w-0 items-center gap-1">
        {row.editor === 'color' && <input type="color" aria-label={t('row.colour', { label })} className="h-7 w-8 shrink-0 rounded border border-line p-0.5" value={hexOf(value)} onChange={(e) => onSet(e.target.value)} />}
        <input aria-label={label} list={listId} className={input} value={draft} onChange={(e) => setDraft(e.target.value)} onBlur={commit} onKeyDown={(e) => { if (e.key === 'Enter') commit(); }} />
        {listId && <datalist id={listId}>{row.info.suggestions!.slice(0, 200).map((s) => <option key={s} value={s} />)}</datalist>}
      </span>
    );
  }
  return (
    <>
      <span className="truncate text-xs" title={`${label} (${name})`}>{label}</span>
      {editor}
      {!readOnly ? <button aria-label={t('styles.removeStyle', { label })} className="text-ink-faint hover:text-ink" onClick={onRemove}><X size={12} /></button> : <span />}
    </>
  );
}
