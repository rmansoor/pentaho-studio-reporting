/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import { Button, Modal, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import type { Edited, Op } from './ops';
import type { BundleFile } from './resources';
import {
  addBundle, addKey, addLanguage, bundles, keyProblem, keysOf, languageName, localeOf, removeKey, setText, textOf,
} from './texts';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * The report's texts per language (RD-10.3, CWBA-269), as Report Designer's resource editor: one bundle at a time, a
 * row a key and a column a language. A language's empty cell shows the default text it falls back to. Each change is
 * an undo step; the next save writes the changed files.
 */
export function TextsDialog({ open, doc, edit, onClose, readOnly }: {
  open: boolean; doc: DesignerDocument; edit: (op: Op) => Edited; onClose: () => void; readOnly?: boolean;
}) {
  const all = doc.resources ?? [];
  const byName = bundles(all);
  const names = [...byName.keys()];
  const [base, setBase] = useState('');
  const shown = byName.has(base) ? base : names[0] ?? '';
  const files = byName.get(shown) ?? [];
  const keys = keysOf(files);
  const [newKey, setNewKey] = useState('');
  const [newText, setNewText] = useState('');
  const [newLanguage, setNewLanguage] = useState('');
  const [newBundle, setNewBundle] = useState('');
  useEffect(() => {
    if (!open) setBase('');
  }, [open]);

  const save = (next: BundleFile[], done?: string) => {
    if (edit({ kind: 'resources', resources: next }) !== false && done) toast(done);
  };
  /** Files uploaded in this session, not read yet: their texts show once the report is saved. */
  const pending = files.filter((f) => !f.texts);

  const onAddKey = () => {
    const problem = keyProblem(newKey, files);
    if (problem) return toast(problem, 'error');
    save(addKey(all, shown, newKey, newText), t('texts.addedKey', { key: newKey }));
    setNewKey('');
    setNewText('');
  };
  const onAddLanguage = () => {
    const r = addLanguage(all, shown, newLanguage.trim());
    if ('error' in r) return toast(r.error, 'error');
    save(r, t('texts.addedLanguage', { language: languageName(newLanguage.trim()) }));
    setNewLanguage('');
  };
  const onAddBundle = () => {
    const r = addBundle(all, newBundle);
    if ('error' in r) return toast(r.error, 'error');
    save(r.files, t('texts.addedBundle', { name: r.base }));
    setBase(r.base);
    setNewBundle('');
  };

  const input = 'h-7 w-full rounded border border-line bg-canvas px-1.5 text-xs text-ink';
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('texts.title')} width={820}
      description={t('texts.description')}
      footer={<Button onClick={onClose}>{t('common.done')}</Button>}>
      <div className="mb-3 flex flex-wrap items-end gap-2 text-sm">
        {names.length > 0 && (
          <label className="flex items-center gap-1.5">{t('texts.bundle')}
            <select aria-label={t('texts.bundle')} className="h-7 rounded-md border border-line bg-surface px-1 text-xs" value={shown} onChange={(e) => setBase(e.target.value)}>
              {names.map((n) => <option key={n} value={n}>{n}</option>)}
            </select>
          </label>
        )}
        {!readOnly && (
          <form className="ml-auto flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddBundle(); }}>
            <input aria-label={t('texts.newBundleName')} placeholder={t('texts.newBundle')} className={`${input} w-36`} value={newBundle} onChange={(e) => setNewBundle(e.target.value)} />
            <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> {t('texts.bundle')}</Button>
          </form>
        )}
      </div>
      {names.length === 0 ? (
        <p className="text-sm text-ink-soft">{t('texts.none')}</p>
      ) : (
        <>
          {pending.length > 0 && (
            <p className="mb-2 text-xs text-ink-soft">{t('texts.uploaded', { files: pending.map((f) => f.path).join(', ') })}</p>
          )}
          <div className="max-h-[50vh] overflow-auto">
            <table className="w-full text-xs" aria-label={t('texts.textsOf', { name: shown })}>
              <thead>
                <tr className="text-left text-ink-soft">
                  <th className="py-1 pr-2">{t('texts.key')}</th>
                  {files.map((f) => <th key={f.path} className="pr-2" title={f.path}>{languageName(localeOf(f.path))}</th>)}
                  <th />
                </tr>
              </thead>
              <tbody>
                {keys.map((k) => (
                  <tr key={k} className="border-t border-line">
                    <td className="py-1 pr-2 font-mono">{k}</td>
                    {files.map((f) => {
                      const locale = localeOf(f.path);
                      const own = f.texts?.[k];
                      return (
                        <td key={f.path} className="pr-2">
                          {/* a new key resets the cells: each cell keeps its own draft until it loses focus */}
                          <input key={`${own ?? '\u0000'}`} aria-label={`${k}, ${languageName(locale)}`} className={input} defaultValue={own ?? ''}
                            disabled={readOnly || !f.texts} placeholder={locale ? textOf(files, k, locale) ?? '' : ''}
                            onBlur={(e) => {
                              if (e.target.value !== (own ?? '')) save(setText(all, f.path, k, e.target.value));
                            }} />
                        </td>
                      );
                    })}
                    <td className="text-right">
                      {!readOnly && <Button size="sm" variant="ghost" aria-label={t('texts.deleteKey', { key: k })} onClick={() => save(removeKey(all, shown, k), t('texts.deletedKey', { key: k }))}><Trash2 size={13} /></Button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {keys.length === 0 && <p className="py-2 text-sm text-ink-soft">{t('texts.noKeys')}</p>}
          </div>
          {!readOnly && (
            <div className="mt-3 flex flex-wrap gap-4">
              <form className="flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddKey(); }}>
                <input aria-label={t('texts.newKey')} placeholder={t('texts.newKey')} className={`${input} w-36`} value={newKey} onChange={(e) => setNewKey(e.target.value)} />
                <input aria-label={t('texts.defaultText')} placeholder={t('texts.defaultText')} className={`${input} w-48`} value={newText} onChange={(e) => setNewText(e.target.value)} />
                <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> {t('texts.key')}</Button>
              </form>
              <form className="flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddLanguage(); }}>
                <input aria-label={t('texts.newLanguage')} placeholder={t('texts.languageExample')} className={`${input} w-32`} value={newLanguage} onChange={(e) => setNewLanguage(e.target.value)} />
                <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> {t('texts.language')}</Button>
              </form>
            </div>
          )}
          <p className="mt-2 text-xs text-ink-soft">{t('texts.deleteHint')}</p>
        </>
      )}
    </Modal>
  );
}
