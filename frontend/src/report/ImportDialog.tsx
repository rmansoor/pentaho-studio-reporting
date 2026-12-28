/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useRef, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Modal, Spinner } from '@studio/common/components/ui';
import { pluginApi, postJson } from '@studio/common/lib/api';
import { download } from '@studio/common/lib/export';
import { studioUrl } from '@studio/common/lib/route';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** One imported file, as the server reports it (CWBA-174). */
export interface ImportedFile {
  file: string;
  status: 'imported' | 'failed';
  target?: string;
  title?: string;
  mapped: string[];
  approximated: string[];
  notMapped: string[];
}
export interface ImportResult {
  files: ImportedFile[];
  imported: number;
  failed: number;
}

/** The per-file report as CSV: one row per finding. */
export function importCsv(r: ImportResult): string {
  const q = (s: string) => `"${s.replace(/"/g, '""')}"`;
  const rows = [['file', 'status', 'saved as', 'kind', 'detail']];
  for (const f of r.files) {
    const add = (kind: string, list: string[]) => list.forEach((d) => rows.push([f.file, f.status, f.target ?? '', kind, d]));
    add('mapped', f.mapped);
    add('approximated', f.approximated);
    add('not mapped', f.notMapped);
    if (!f.mapped.length && !f.approximated.length && !f.notMapped.length) rows.push([f.file, f.status, f.target ?? '', '', '']);
  }
  return rows.map((r) => r.map(q).join(',')).join('\r\n') + '\r\n';
}

/**
 * "Import Interactive Reports…": pick a .prpti or a folder; each file becomes a Studio report next to it (never
 * overwriting), and the dialog lists what was mapped, approximated and left out per file (CWBA-174).
 */
export function ImportDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [running, setRunning] = useState<string | null>(null);
  const [result, setResult] = useState<ImportResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  // where the .prpti files are: the user's computer (then a folder for the reports) or the repository
  const [source, setSource] = useState<'choose' | 'repo' | 'folder'>('choose');
  const [uploads, setUploads] = useState<File[]>([]);
  const fileInput = useRef<HTMLInputElement>(null);

  const post = async (label: string, body: unknown) => {
    setRunning(label);
    setError(null);
    try {
      setResult(await postJson<ImportResult>(`${pluginApi('report')}/import/prpti`, body));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setRunning(null);
    }
  };
  const importUploads = async (folder: string) => {
    setSource('choose');
    const files = await Promise.all(uploads.map(async (f) => ({ name: f.name, data: await base64(f) })));
    await post(t('import.filesInto', { count: uploads.length, folder }), { folder, files });
  };
  const close = () => {
    setResult(null);
    setError(null);
    setSource('choose');
    setUploads([]);
    onClose();
  };

  if (!open) return null;
  if (source === 'repo') {
    return (
      <FileDialog open onOpenChange={(o) => !o && setSource('choose')} mode="open" extensions={['prpti']} title={t('import.fromRepoTitle')}
        openLabel={t('import.import')} folderLabel={t('import.importFolder')} onChoose={(p) => { setSource('choose'); void post(p, { path: p }); }} />
    );
  }
  if (source === 'folder') {
    return (
      <FileDialog open onOpenChange={(o) => !o && setSource('choose')} mode="open" extensions={['-']} title={t('import.saveInTitle')}
        openLabel={t('import.import')} folderLabel={t('import.saveHere')} onChoose={(p) => void importUploads(p)} />
    );
  }
  if (!result && !running && !error) {
    return (
      <Modal open onOpenChange={(o) => !o && close()} title={t('import.title')} width={520}
        footer={<Button onClick={close}>{t('common.cancel')}</Button>}>
        <p className="mb-3 text-sm text-ink-soft">
          {t('import.intro')}
        </p>
        <div className="grid gap-2 sm:grid-cols-2">
          <Button onClick={() => fileInput.current?.click()}>{t('import.fromComputer')}</Button>
          <Button onClick={() => setSource('repo')}>{t('import.fromRepo')}</Button>
        </div>
        <input ref={fileInput} type="file" accept=".prpti" multiple hidden aria-label={t('import.files')}
          onChange={(e) => {
            const fs = Array.from(e.target.files ?? []);
            e.target.value = '';
            if (fs.length) {
              setUploads(fs);
              setSource('folder');
            }
          }} />
      </Modal>
    );
  }
  return (
    <Modal
      open
      onOpenChange={(o) => !o && !running && close()}
      title={t('import.title')}
      width={720}
      footer={
        <>
          {result && (
            <>
              <Button onClick={() => download('pir-import.json', JSON.stringify(result, null, 2), 'application/json')}>{t('import.downloadJson')}</Button>
              <Button onClick={() => download('pir-import.csv', importCsv(result), 'text/csv')}>{t('import.downloadCsv')}</Button>
            </>
          )}
          <Button variant="primary" disabled={!!running} onClick={close}>{t('common.close')}</Button>
        </>
      }
    >
      {running && <Spinner label={t('import.importing', { what: running })} />}
      {error && <p role="alert" className="text-sm text-danger">{error}</p>}
      {result && (
        <div className="space-y-3">
          <p className="text-sm text-ink">
            {result.files.length === 0 ? t('import.noneInFolder') : result.failed ? t('import.importedFailed', { imported: result.imported, failed: result.failed }) : t('import.imported', { imported: result.imported })}
            {' '}{t('import.unchanged')}
          </p>
          <ul className="max-h-[55vh] space-y-2 overflow-auto">
            {result.files.map((f) => (
              <li key={f.file} className="rounded-lg border border-line p-3">
                <div className="flex items-baseline gap-2">
                  <span className={f.status === 'imported' ? 'text-xs font-semibold text-ok' : 'text-xs font-semibold text-danger'}>
                    {f.status === 'imported' ? t('import.statusImported') : t('import.statusFailed')}
                  </span>
                  <span className="truncate font-mono text-xs text-ink-soft">{f.file}</span>
                  {f.target && (
                    <a className="ml-auto shrink-0 text-xs text-accent hover:underline" href={studioUrl('report', f.target)} target="_blank" rel="noreferrer">
                      {t('import.open', { name: f.target.split('/').pop() })}
                    </a>
                  )}
                </div>
                <Findings label={t('import.notMapped')} tone="text-danger" items={f.notMapped} open />
                <Findings label={t('import.approximated')} tone="text-ink" items={f.approximated} open={f.notMapped.length === 0} />
                <Findings label={t('import.mapped')} tone="text-ink-soft" items={f.mapped} />
              </li>
            ))}
          </ul>
        </div>
      )}
    </Modal>
  );
}

/** A file's bytes as base64 (no data: prefix). */
function base64(f: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).replace(/^data:[^,]*,/, ''));
    r.onerror = () => reject(r.error);
    r.readAsDataURL(f);
  });
}

function Findings({ label, tone, items, open }: { label: string; tone: string; items: string[]; open?: boolean }) {
  if (!items.length) return null;
  return (
    <details className="mt-1" open={open}>
      <summary className={`cursor-pointer text-xs font-medium ${tone}`}>{t('import.findings', { label, count: items.length })}</summary>
      <ul className="ml-4 list-disc text-xs text-ink-soft">
        {items.map((x, i) => <li key={i}>{x}</li>)}
      </ul>
    </details>
  );
}
