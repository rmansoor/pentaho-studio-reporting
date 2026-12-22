import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls } from '@studio/common/components/ui';
import { migrationApi, type MigrationOutcome, type MigrationRun, type Originals } from './conversion';

const OUTCOME: Record<MigrationOutcome, string> = {
  converted: 'Converted', already: 'Already converted', changed_since: 'Changed since it was converted (kept)', target_taken: 'Another file has its name',
  not_allowed: 'Not allowed', not_a_report: 'Not a Quick report', failed: 'Failed',
};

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
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title="Convert Quick reports" width={760}
      description="Each Quick report in the folder and its sub-folders gets a report next to it with the same name, owner and permissions, which opens in Quick and in Designer. Links, favourites and schedules lead to it, unless the Quick report is edited later. The Quick reports stay until you remove them."
      footer={<Button variant="ghost" onClick={onClose}>Close</Button>}>
      <div className="flex flex-col gap-3">
        <Field label="Folder"><input aria-label="Folder" className={inputCls} value={folder} onChange={(e) => setFolder(e.target.value)} /></Field>
        <div className="flex flex-wrap gap-2">
          <Button variant="ghost" disabled={busy || !folder.trim()} onClick={() => convert(true)}>Check</Button>
          <Button disabled={busy || !folder.trim() || !run?.dryRun} onClick={() => convert(false)} title={run?.dryRun ? undefined : 'Check first'}>Convert</Button>
          <span className="mx-2 border-l border-line" />
          <Button variant="ghost" disabled={busy || !folder.trim()} onClick={listOriginals}>Remove originals…</Button>
        </div>
        {error && <p role="alert" className="text-sm text-danger">{error}</p>}
        {run && (
          <section aria-label={run.dryRun ? 'What converting would do' : 'Converted'} className="flex flex-col gap-2">
            <p className="text-sm">{run.dryRun ? 'Converting would do this:' : 'Done:'} {Object.entries(run.counts).map(([k, n]) => `${OUTCOME[k as MigrationOutcome] ?? k}: ${n}`).join(' · ') || 'no Quick reports here'}</p>
            {run.more && <p className="text-xs text-ink-soft">There are more Quick reports than one run takes; run it again for the rest.</p>}
            <ul className="max-h-64 overflow-auto text-xs">
              {run.results.filter((r) => r.outcome !== 'already').map((r) => (
                <li key={r.path}><code>{r.path}</code>: {OUTCOME[r.outcome]}{r.message ? `. ${r.message}` : ''}</li>
              ))}
            </ul>
          </section>
        )}
        {originals && (
          <section aria-label="Remove originals" className="flex flex-col gap-2">
            {originals.message && <p role="status" className="text-sm text-[#7a5300]">{originals.message}</p>}
            {originals.removed > 0 ? <p role="status" className="text-sm">{originals.removed} Quick report{originals.removed === 1 ? '' : 's'} moved to the trash. They can be restored from there.</p> : <>
              <p className="text-sm">{originals.remove.length ? `${originals.remove.length} converted Quick report${originals.remove.length === 1 ? '' : 's'} would move to the trash:` : 'No converted Quick reports to remove here.'}</p>
              <ul className="max-h-48 overflow-auto text-xs">
                {originals.remove.map((r) => <li key={r.path}><code>{r.path}</code> → <code>{r.target}</code>{r.schedules.length ? ` · scheduled: ${r.schedules.join(', ')}` : ''}</li>)}
              </ul>
              {scheduled.length > 0 && (
                <p role="alert" className="text-sm text-danger">
                  {scheduled.length === 1 ? 'One of them is' : `${scheduled.length} of them are`} still scheduled. Those schedules stop running when the Quick report is in the trash; schedule its converted report instead.
                </p>
              )}
              {originals.kept.length > 0 && <p className="text-xs text-ink-soft">Kept: {originals.kept.map((k) => `${k.path} (${k.reason})`).join('; ')}</p>}
              {originals.remove.length > 0 && <Button variant="danger" disabled={busy} onClick={removeOriginals}>Move {originals.remove.length} to the trash</Button>}
            </>}
          </section>
        )}
      </div>
    </Modal>
  );
}
