/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls, toast } from '@studio/common/components/ui';
import { pluginApi, postJson } from '@studio/common/lib/api';
import { safeName } from '@studio/common/lib/export';
import type { ReportSpec } from '@studio/common/lib/types';
import { ConversionNotes } from './ConversionNotes';
import { isPrptPath, prptPathFor } from './conversion';
import { exportReport } from './render';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** Stands for the path in a text, so the path can be shown as code wherever the language puts it. */
const MARK = '\u0000';
const withCode = (text: string, path: string) => {
  const [before, after = ''] = text.split(MARK);
  return <>{before}<code>{path}</code>{after}</>;
};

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
      toast(`${t('prpt.saved', { path: r.path })}${r.note ? `. ${r.note}` : ''}`);
      onClose();
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };
  const invalid = !isPrptPath(target);

  return (
    <Modal
      open={open}
      onOpenChange={(o) => !o && onClose()}
      title={t('prpt.title')}
      description={t('prpt.description')}
      width={560}
      footer={
        <>
          <Button variant="ghost" onClick={() => exportReport('prpt', run, params, safeName(run.title)).catch((e) => toast((e as Error).message, 'error'))}>{t('prpt.downloadInstead')}</Button>
          <Button onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="primary" disabled={!path || dirty || invalid || busy} onClick={save}>{busy ? t('prpt.saving') : t('prpt.saveCopy')}</Button>
        </>
      }
    >
      <div className="space-y-3 text-sm">
        <p className="rounded-md border border-line bg-sunken p-3 text-ink-soft">
          <b className="text-ink">{t('prpt.oneWay')}</b> {withCode(t('prpt.oneWayText', { path: MARK }), path ?? t('prpt.thisReport'))}
        </p>
        {!path || dirty ? (
          <p className="text-danger">{t('prpt.saveFirst')}</p>
        ) : (
          <Field label={t('prpt.saveAs')}>
            <input className={inputCls} value={target} onChange={(e) => setTarget(e.target.value)} aria-label={t('prpt.pathLabel')} />
          </Field>
        )}
        {open && path && !dirty && <ConversionNotes path={path} />}
        <p className="text-ink-faint">{t('prpt.note')}</p>
      </div>
    </Modal>
  );
}
