/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Modal, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import { QUICK, QUICK_KINDS, numericField, quickOps, scopes, type QuickKind } from './quickFunctions';
import { propertiesTexts as t } from '../i18n/properties';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';

/**
 * RD-5.3 (CWBA-256): add a total for a number field: which function, and for which group or the whole report. The
 * function and the field showing it come as one undo step (see quickFunctions).
 */
export function QuickFunctionDialog({ doc, elementId, onClose, edit, onAdded }: {
  doc: DesignerDocument;
  elementId: string | null;
  onClose: () => void;
  edit: (op: Op) => Edited;
  onAdded?: (name: string) => void;
}) {
  const options = scopes(doc);
  const [kind, setKind] = useState<QuickKind>('sum');
  const [scope, setScope] = useState('');
  useEffect(() => {
    if (elementId) {
      setKind('sum');
      // the innermost group first: the total a column usually wants
      const groups = options.filter((o) => o.key !== 'report');
      setScope(groups.at(-1)?.key ?? 'report');
    }
  }, [elementId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!elementId) return null;
  const el = findEl(doc, elementId);
  const field = numericField(el);
  const apply = () => {
    const r = quickOps(doc, elementId, kind, scope);
    if ('error' in r) return toast(r.error, 'error');
    if (edit({ kind: 'batch', ops: r.ops }) !== false) {
      onAdded?.(r.name);
      onClose();
    }
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={field ? t('total.title', { field }) : t('total.titleNoField')} width={460}
      description={QUICK[kind].where === 'footer' ? t('total.inFooter') : t('total.inDetails')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply} disabled={!field}>{t('common.add')}</Button></>}>
      <div className="flex flex-col gap-3">
        <label className={label}>{t('total.function')}
          <select aria-label={t('total.function')} className={input} value={kind} onChange={(e) => setKind(e.target.value as QuickKind)}>
            {QUICK_KINDS.map((k) => <option key={k} value={k}>{t(`total.kinds.${k}`)}</option>)}
          </select>
        </label>
        <label className={label}>{QUICK[kind].where === 'footer' ? t('total.for') : t('total.startingAgain')}
          <select aria-label={t('total.for')} className={input} value={scope} onChange={(e) => setScope(e.target.value)}>
            {options.map((o) => <option key={o.key} value={o.key}>{o.label}</option>)}
          </select>
        </label>
      </div>
    </Modal>
  );
}

function findEl(doc: DesignerDocument, id: string) {
  const walk = (e: DesignerDocument['report']): DesignerDocument['report'] | undefined =>
    e.id === id ? e : (e.children ?? []).map(walk).find(Boolean);
  return walk(doc.report);
}
