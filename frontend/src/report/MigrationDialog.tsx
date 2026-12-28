/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls } from '@studio/common/components/ui';
import { migrationApi, type MigrationOutcome, type MigrationRun, type Originals } from './conversion';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

const OUTCOMES: readonly MigrationOutcome[] = ['converted', 'already', 'changed_since', 'target_taken', 'not_allowed', 'not_a_report', 'failed'];
/** An outcome in the user's language; one this version doesn't know as the server names it. */
const outcome = (k: string) => (OUTCOMES.includes(k as MigrationOutcome) ? t(`migration.outcome.${k as MigrationOutcome}`) : k);

/**
 * RD-14.5 (CWBA-385), for administrators: converts the Quick reports in a folder to .prpt for good, and then removes
 * the Quick reports that were converted. Each step shows what it will do first; removing moves files to the trash.
 */
export function MigrationDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [folder, setFolder] = useState('/public');
  const [run, setRun] = useState<MigrationRun | null>(null);
  const [originals, setOriginals] = useState<Originals | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (open) {
      setRun(null);
      setOriginals(null);
      setError(null);
    }
  }, [open]);

  const go = async (step: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await step();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  };
  const convert = (dryRun: boolean) => go(async () => { setOriginals(null); setRun(await migrationApi.run(folder.trim(), dryRun)); });
  const listOriginals = () => go(async () => { setRun(null); setOriginals(await migrationApi.originals(folder.trim())); });
  const removeOriginals = () => go(async () => { setOriginals(await migrationApi.originals(folder.trim(), originals!.confirm)); });
  const scheduled = originals?.remove.filter((r) => r.schedules.length) ?? [];

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('migration.title')} width={760}
      description={t('migration.description')}
      footer={<Button variant="ghost" onClick={onClose}>{t('common.close')}</Button>}>
      <div className="flex flex-col gap-3">
        <Field label={t('migration.folder')}><input aria-label={t('migration.folder')} className={inputCls} value={folder} onChange={(e) => setFolder(e.target.value)} /></Field>
        <div className="flex flex-wrap gap-2">
          <Button variant="ghost" disabled={busy || !folder.trim()} onClick={() => convert(true)}>{t('migration.check')}</Button>
          <Button disabled={busy || !folder.trim() || !run?.dryRun} onClick={() => convert(false)} title={run?.dryRun ? undefined : t('migration.checkFirst')}>{t('migration.convert')}</Button>
          <span className="mx-2 border-l border-line" />
          <Button variant="ghost" disabled={busy || !folder.trim()} onClick={listOriginals}>{t('migration.removeOriginals')}</Button>
        </div>
        {error && <p role="alert" className="text-sm text-danger">{error}</p>}
        {run && (
          <section aria-label={run.dryRun ? t('migration.wouldDoLabel') : t('migration.convertedLabel')} className="flex flex-col gap-2">
            <p className="text-sm">{t(run.dryRun ? 'migration.wouldDo' : 'migration.done', { list: Object.entries(run.counts).map(([k, n]) => t('migration.count', { outcome: outcome(k), count: n })).join(' · ') || t('migration.noneHere') })}</p>
            {run.more && <p className="text-xs text-ink-soft">{t('migration.more')}</p>}
            <ul className="max-h-64 overflow-auto text-xs">
              {run.results.filter((r) => r.outcome !== 'already').map((r) => (
                <li key={r.path}><code>{r.path}</code>: {outcome(r.outcome)}{r.message ? `. ${r.message}` : ''}</li>
              ))}
            </ul>
          </section>
        )}
        {originals && (
          <section aria-label={t('migration.removeLabel')} className="flex flex-col gap-2">
            {originals.message && <p role="status" className="text-sm text-[#7a5300]">{originals.message}</p>}
            {originals.removed > 0 ? <p role="status" className="text-sm">{t('migration.removed', { count: originals.removed })}</p> : <>
              <p className="text-sm">{originals.remove.length ? t('migration.wouldMove', { count: originals.remove.length }) : t('migration.noneToRemove')}</p>
              <ul className="max-h-48 overflow-auto text-xs">
                {originals.remove.map((r) => <li key={r.path}><code>{r.path}</code> → <code>{r.target}</code>{r.schedules.length ? ` · ${t('migration.scheduled', { list: r.schedules.join(', ') })}` : ''}</li>)}
              </ul>
              {scheduled.length > 0 && (
                <p role="alert" className="text-sm text-danger">
                  {t('migration.stillScheduled', { count: scheduled.length })}
                </p>
              )}
              {originals.kept.length > 0 && <p className="text-xs text-ink-soft">{t('migration.kept', { list: originals.kept.map((k) => `${k.path} (${k.reason})`).join('; ') })}</p>}
              {originals.remove.length > 0 && <Button variant="danger" disabled={busy} onClick={removeOriginals}>{t('migration.move', { count: originals.remove.length })}</Button>}
            </>}
          </section>
        )}
      </div>
    </Modal>
  );
}
