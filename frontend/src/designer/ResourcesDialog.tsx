/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useRef, useState } from 'react';
import { FileImage, FileText, FolderOpen, Replace, Trash2, Upload } from 'lucide-react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Modal, toast } from '@studio/common/components/ui';
import { downloadUrl, type DesignerDocument } from './designerApi';
import type { Edited, Op } from './ops';
import { CORE } from './paletteModel';
import {
  MAX_FILES, embeddedImages, fileName, freePath, isBundle, isImage, sizeText, upload, usersOf, withFile, type BundleFile,
} from './resources';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * The report's files (RD-10.2, CWBA-268), as Report Designer's resource list: images and resource bundles saved
 * inside the report. Files can be uploaded, taken from the repository (images), replaced and deleted; images embedded
 * in one element each are listed too and replaced there. Each change is an undo step; the next save sends it.
 */
export function ResourcesDialog({ open, doc, edit, onClose }: {
  open: boolean; doc: DesignerDocument; edit: (op: Op) => Edited; onClose: () => void;
}) {
  const files = doc.resources ?? [];
  const embedded = embeddedImages(doc);
  const [fromRepo, setFromRepo] = useState(false);
  const [busy, setBusy] = useState(false);
  const pick = useRef<HTMLInputElement>(null);
  /** What the open file picker is for: a new file, a file's path, or an element's embedded image. */
  const target = useRef<{ path?: string; element?: string }>({});

  const setFiles = (next: BundleFile[]) => edit({ kind: 'resources', resources: next });

  const add = async (blob: Blob, name: string, path?: string) => {
    setBusy(true);
    try {
      const r = await upload(blob, name, path);
      if ('error' in r) return toast(r.error, 'error');
      if (!path && files.length >= MAX_FILES) return toast(t('files.maxFiles', { max: MAX_FILES }), 'error');
      const f = path ? r : { ...r, path: freePath(files, r.path) };
      if (setFiles(withFile(files, f)) !== false) toast(t(path ? 'files.replaced' : 'files.added', { name: fileName(f.path) }));
    } finally {
      setBusy(false);
    }
  };

  const replaceEmbedded = async (id: string, file: File) => {
    setBusy(true);
    try {
      const r = await upload(file, file.name);
      if ('error' in r || !isImage(r)) return toast('error' in r ? r.error : t('files.chooseImage'), 'error');
      edit({ kind: 'attribute', id, ns: CORE, name: 'value', value: { $embed: r.$embed! } });
    } finally {
      setBusy(false);
    }
  };

  const chosen = (file: File | undefined) => {
    const t = target.current;
    target.current = {};
    if (!file) return;
    if (t.element) void replaceEmbedded(t.element, file);
    else void add(file, file.name, t.path);
  };

  const choose = (t: { path?: string; element?: string }, accept: string) => {
    target.current = t;
    if (pick.current) {
      pick.current.accept = accept;
      pick.current.value = '';
      pick.current.click();
    }
  };

  const fromRepository = async (path: string) => {
    setFromRepo(false);
    try {
      const res = await fetch(downloadUrl(path), { credentials: 'same-origin' });
      if (!res.ok) return toast(t(res.status === 403 || res.status === 404 ? 'files.cantRead' : 'files.couldntRead', { path }), 'error');
      await add(await res.blob(), fileName(path));
    } catch {
      toast(t('files.couldntRead', { path }), 'error');
    }
  };

  const remove = (f: BundleFile) => {
    if (setFiles(files.filter((x) => x !== f)) !== false) toast(t('files.deleted', { name: fileName(f.path) }));
  };

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('files.title')} width={640}
      description={t('files.description')}
      footer={<Button onClick={onClose}>{t('common.done')}</Button>}>
      <input ref={pick} type="file" hidden aria-label={t('files.choose')} onChange={(e) => chosen(e.target.files?.[0])} />
      <div className="mb-3 flex gap-2">
        <Button size="sm" disabled={busy} onClick={() => choose({}, 'image/png,image/jpeg,image/gif,.properties')}><Upload size={14} /> {t('files.upload')}</Button>
        <Button size="sm" variant="ghost" disabled={busy} onClick={() => setFromRepo(true)}><FolderOpen size={14} /> {t('files.fromRepository')}</Button>
      </div>
      {files.length === 0 ? (
        <p className="mb-3 text-sm text-ink-soft">{t('files.none')}</p>
      ) : (
        <table className="mb-3 w-full text-sm" aria-label={t('files.title')}>
          <thead><tr className="text-left text-xs text-ink-soft"><th className="py-1">{t('files.name')}</th><th>{t('files.size')}</th><th>{t('files.usedBy')}</th><th /></tr></thead>
          <tbody>
            {files.map((f) => {
              const users = usersOf(doc, f, files);
              const editable = isImage(f) || isBundle(f);
              return (
                <tr key={f.path} className="border-t border-line">
                  <td className="py-1.5">
                    <span className="flex items-center gap-1.5">
                      {isImage(f) ? <FileImage size={14} aria-hidden="true" /> : <FileText size={14} aria-hidden="true" />}
                      <span title={f.path}>{f.path}</span>
                      {f.$embed && <span className="rounded bg-sunken px-1 text-xs text-ink-soft">{t('files.notSaved')}</span>}
                    </span>
                  </td>
                  <td className="text-ink-soft">{sizeText(f.size)}</td>
                  <td className="text-ink-soft">{users.length ? users.join(', ') : '—'}</td>
                  <td className="whitespace-nowrap text-right">
                    <Button size="sm" variant="ghost" disabled={busy || !editable} aria-label={t('files.replace', { path: f.path })}
                      title={editable ? undefined : t('files.replaceOnly')}
                      onClick={() => choose({ path: f.path }, isBundle(f) ? '.properties' : 'image/png,image/jpeg,image/gif')}><Replace size={14} /></Button>
                    <Button size="sm" variant="ghost" disabled={busy || users.length > 0} aria-label={t('files.delete', { path: f.path })}
                      title={users.length ? t('files.usedByTitle', { names: users.join(', ') }) : undefined} onClick={() => remove(f)}><Trash2 size={14} /></Button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      )}
      {embedded.length > 0 && (
        <>
          <h3 className="mb-1 text-xs font-semibold text-ink-soft">{t('files.embedded')}</h3>
          <ul aria-label={t('files.embeddedLabel')} className="text-sm">
            {embedded.map((m) => (
              <li key={m.id} className="flex items-center gap-2 border-t border-line py-1.5">
                <FileImage size={14} aria-hidden="true" />
                <span className="flex-1">{m.label}: {m.name}{m.pending && <span className="ml-1.5 rounded bg-sunken px-1 text-xs text-ink-soft">{t('files.notSaved')}</span>}</span>
                <Button size="sm" variant="ghost" disabled={busy} aria-label={t('files.replaceImage', { label: m.label })}
                  onClick={() => choose({ element: m.id }, 'image/png,image/jpeg,image/gif')}><Replace size={14} /> {t('files.replaceButton')}</Button>
              </li>
            ))}
          </ul>
        </>
      )}
      <FileDialog open={fromRepo} onOpenChange={setFromRepo} mode="open" extensions={['png', 'jpg', 'jpeg', 'gif']}
        title={t('files.repositoryTitle')} openLabel={t('common.add')} onChoose={(p) => void fromRepository(p)} />
    </Modal>
  );
}
