import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls, toast } from '@studio/common/components/ui';
import { pluginApi, postJson } from '@studio/common/lib/api';
import { safeName } from '@studio/common/lib/export';
import type { ReportSpec } from '@studio/common/lib/types';
import { exportReport } from './render';

/** Where the copy goes by default: next to the .xtable, same name. */
export const prptPathFor = (xtablePath: string) => xtablePath.replace(/\.xtable$/i, '') + '.prpt';

/**
 * CWBA-91: save the report as a Pentaho Report Designer file (.prpt). The copy is one-way: Studio keeps editing
 * the .xtable, and changes made in Report Designer don't come back.
 */
export function PrptDialog({ open, onClose, path, dirty, run, params }: { open: boolean; onClose: () => void; path: string | null; dirty: boolean; run: ReportSpec; params: Record<string, string[]> }) {
  const [target, setTarget] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open && path) setTarget(prptPathFor(path));
  }, [open, path]);

  const save = async () => {
    setBusy(true);
    try {
      const r = await postJson<{ path: string; metadataEmbedded: boolean; note?: string | null }>(`${pluginApi('report')}/report/save-prpt`, { file: run, params, path: target, sourcePath: path });
      toast(`Saved ${r.path}${r.metadataEmbedded ? '' : `. ${r.note ?? ''}`}`);
      onClose();
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };
  const invalid = !/^\/.+\.prpt$/i.test(target.trim());

  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title="Save a copy for Report Designer"
      description="Creates a Pentaho Report Designer file (.prpt) from this report."
      width={560}
      footer={
        <>
          <Button variant="ghost" onClick={() => exportReport('prpt', run, params, safeName(run.title)).catch((e) => toast((e as Error).message, 'error'))}>Download instead</Button>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" disabled={!path || dirty || invalid || busy} onClick={save}>{busy ? 'Saving…' : 'Save copy'}</Button>
        </>
      }
    >
      <div className="space-y-3 text-sm">
        <p className="rounded-md border border-line bg-sunken p-3 text-ink-soft">
          <b className="text-ink">This is a one-way copy.</b> Studio keeps editing <code>{path ?? 'this report'}</code>; changes you make in Report Designer stay in the .prpt and don't come back to Studio. Saving again replaces the copy.
        </p>
        {!path || dirty ? (
          <p className="text-danger">Save the report first. The copy is made from the saved report and goes next to it.</p>
        ) : (
          <Field label="Save as">
            <input className={inputCls} value={target} onChange={(e) => setTarget(e.target.value)} aria-label="Repository path of the .prpt copy" />
          </Field>
        )}
        <p className="text-ink-faint">The copy uses the same metadata model and prompts, runs in the Pentaho report viewer, and opens in Report Designer 11.</p>
      </div>
    </Modal>
  );
}
