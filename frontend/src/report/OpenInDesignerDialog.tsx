/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls } from '@studio/common/components/ui';
import { designerUrl } from '../designer/designerApi';
import { ConversionNotes } from './ConversionNotes';
import { conversionApi, isPrptPath, prptPathFor } from './conversion';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/**
 * CWBA-262: converts the saved Quick report to a new Report Designer report and opens it in the web Report Designer.
 * One way, and the dialog says what won't carry over before anything is written. The Quick report stays as it is.
 */
export function OpenInDesignerDialog({ open, onClose, path, dirty, go = (url) => window.location.assign(url) }: {
  open: boolean;
  onClose: () => void;
  path: string | null;
  dirty: boolean;
  go?: (url: string) => void;
}) {
  const [target, setTarget] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** The notes were on screen: converting waits for them. */
  const [read, setRead] = useState(false);
  useEffect(() => {
    if (!open) return;
    setError(null);
    setRead(false);
    if (path) setTarget(prptPathFor(path));
  }, [open, path]);
  const ready = !!path && !dirty;

  const convert = async () => {
    setBusy(true);
    setError(null);
    try {
      go(designerUrl([(await conversionApi.convert(path!, target.trim())).path]));
    } catch (e) {
      setError((e as Error).message);
      setBusy(false);
    }
  };

  return (
    <Modal open={open} onOpenChange={(o) => !o && onClose()} title={t('designer.title')} description={t('designer.description')} width={600}
      footer={<><Button onClick={onClose}>{t('common.cancel')}</Button><Button variant="primary" disabled={!ready || !read || busy || !isPrptPath(target)} onClick={convert}>{busy ? t('designer.converting') : t('designer.convertOpen')}</Button></>}>
      <div className="space-y-3 text-sm">
        <p className="rounded-md border border-line bg-sunken p-3 text-ink-soft">
          <b className="text-ink">{t('designer.oneWay')}</b> {t('designer.oneWayText')}
        </p>
        {!ready ? (
          <p className="text-danger">{t('designer.saveFirst')}</p>
        ) : (
          <>
            {open && <ConversionNotes path={path} onRead={() => setRead(true)} />}
            <Field label={t('designer.newReport')}>
              <input className={inputCls} value={target} onChange={(e) => setTarget(e.target.value)} aria-label={t('designer.pathLabel')} />
            </Field>
          </>
        )}
        {error && <p role="alert" className="text-danger">{error}</p>}
      </div>
    </Modal>
  );
}
