import { useEffect, useState } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import { Button, Modal, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import type { Edited, Op } from './ops';
import type { BundleFile } from './resources';
import {
  addBundle, addKey, addLanguage, bundles, keyProblem, keysOf, languageName, localeOf, removeKey, setText, textOf,
} from './texts';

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
    save(addKey(all, shown, newKey, newText), `Added the key ${newKey}`);
    setNewKey('');
    setNewText('');
  };
  const onAddLanguage = () => {
    const r = addLanguage(all, shown, newLanguage.trim());
    if ('error' in r) return toast(r.error, 'error');
    save(r, `Added ${languageName(newLanguage.trim())}`);
    setNewLanguage('');
  };
  const onAddBundle = () => {
    const r = addBundle(all, newBundle);
    if ('error' in r) return toast(r.error, 'error');
    save(r.files, `Added the bundle ${r.base}`);
    setBase(r.base);
    setNewBundle('');
  };

  const input = 'h-7 w-full rounded border border-line bg-canvas px-1.5 text-xs text-ink';
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title="Texts and languages" width={820}
      description="Texts that resource labels, fields and messages show, a file per language. The report shows a reader's language, or else the default text."
      footer={<Button onClick={onClose}>Done</Button>}>
      <div className="mb-3 flex flex-wrap items-end gap-2 text-sm">
        {names.length > 0 && (
          <label className="flex items-center gap-1.5">Bundle
            <select aria-label="Bundle" className="h-7 rounded-md border border-line bg-surface px-1 text-xs" value={shown} onChange={(e) => setBase(e.target.value)}>
              {names.map((n) => <option key={n} value={n}>{n}</option>)}
            </select>
          </label>
        )}
        {!readOnly && (
          <form className="ml-auto flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddBundle(); }}>
            <input aria-label="New bundle name" placeholder="New bundle" className={`${input} w-36`} value={newBundle} onChange={(e) => setNewBundle(e.target.value)} />
            <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> Bundle</Button>
          </form>
        )}
      </div>
      {names.length === 0 ? (
        <p className="text-sm text-ink-soft">This report has no texts yet. Add a bundle, then its keys and languages.</p>
      ) : (
        <>
          {pending.length > 0 && (
            <p className="mb-2 text-xs text-ink-soft">{pending.map((f) => f.path).join(', ')}: uploaded; its texts show here once the report is saved.</p>
          )}
          <div className="max-h-[50vh] overflow-auto">
            <table className="w-full text-xs" aria-label={`Texts of ${shown}`}>
              <thead>
                <tr className="text-left text-ink-soft">
                  <th className="py-1 pr-2">Key</th>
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
                      {!readOnly && <Button size="sm" variant="ghost" aria-label={`Delete the key ${k}`} onClick={() => save(removeKey(all, shown, k), `Deleted the key ${k}`)}><Trash2 size={13} /></Button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {keys.length === 0 && <p className="py-2 text-sm text-ink-soft">The bundle has no keys yet.</p>}
          </div>
          {!readOnly && (
            <div className="mt-3 flex flex-wrap gap-4">
              <form className="flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddKey(); }}>
                <input aria-label="New key" placeholder="New key" className={`${input} w-36`} value={newKey} onChange={(e) => setNewKey(e.target.value)} />
                <input aria-label="Default text" placeholder="Default text" className={`${input} w-48`} value={newText} onChange={(e) => setNewText(e.target.value)} />
                <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> Key</Button>
              </form>
              <form className="flex items-center gap-1" onSubmit={(e) => { e.preventDefault(); onAddLanguage(); }}>
                <input aria-label="New language" placeholder="Language, e.g. de" className={`${input} w-32`} value={newLanguage} onChange={(e) => setNewLanguage(e.target.value)} />
                <Button size="sm" variant="ghost" type="submit"><Plus size={14} /> Language</Button>
              </form>
            </div>
          )}
          <p className="mt-2 text-xs text-ink-soft">Delete a language's file under Files….</p>
        </>
      )}
    </Modal>
  );
}
