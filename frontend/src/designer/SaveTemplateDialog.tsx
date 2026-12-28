/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Field, Modal, inputCls, toast } from '@studio/common/components/ui';
import { ApiError } from '@studio/common/lib/api';
import { designerApi } from './designerApi';
import { elementsTexts as t } from '../i18n/elements';

/**
 * Save as template (RD-12.1, CWBA-271): the saved report, copied into the repository's templates folder, where New ›
 * Report offers it. Only the saved state is copied, so unsaved changes have to be saved first; a template of the same
 * name is replaced only after asking.
 */
export function SaveTemplateDialog({ open, path, dirty, onClose }: { open: boolean; path: string; dirty: boolean; onClose: () => void }) {
  const [name, setName] = useState('');
  const [exists, setExists] = useState(false);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (!open) return;
    setName(path.split('/').pop()!.replace(/\.prpt$/i, ''));
    setExists(false);
  }, [open, path]);

  const save = async () => {
    setBusy(true);
    try {
      await designerApi.saveTemplate(path, name.trim(), exists);
      toast(t('template.saved', { name: name.trim() }));
      onClose();
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) setExists(true);
      else toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('template.title')} width={460}
      description={t('template.description')}
      footer={<>
        <Button variant="ghost" onClick={onClose}>{t('template.cancel')}</Button>
        <Button variant="primary" disabled={busy || dirty || !name.trim()} onClick={() => void save()}>{exists ? t('template.replace') : t('template.save')}</Button>
      </>}>
      {dirty && <p role="alert" className="mb-2 text-sm text-danger">{t('template.dirty')}</p>}
      <Field label={t('template.name')}>
        <input className={inputCls} aria-label={t('template.name')} value={name} maxLength={100}
          onChange={(e) => { setName(e.target.value); setExists(false); }} onKeyDown={(e) => { if (e.key === 'Enter' && !dirty) void save(); }} />
      </Field>
      {exists && <p role="alert" className="mt-2 text-sm text-ink-soft">{t('template.exists', { name: name.trim() })}</p>}
    </Modal>
  );
}
