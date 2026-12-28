/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Lock, PencilRuler, X } from 'lucide-react';
import { useState } from 'react';
import { Button, Modal, Spinner, cx } from '@studio/common/components/ui';
import type { QuickEdit } from './quickChanges';
import { quickTexts as t } from '../i18n/quick';
import { dataChanged, reasonText, type EditorMode, type QuickMode } from './quickMode';

/** Quick | Designer (CWBA-383): switches at any time, without a question and without converting. */
export function ModeSwitch({ mode, onChange }: { mode: EditorMode; onChange: (m: EditorMode) => void }) {
  return (
    <div role="group" aria-label={t('modes')} className="mr-2 flex shrink-0 rounded-md border border-line bg-sunken p-0.5 text-xs">
      {(['quick', 'designer'] as const).map((m) => (
        <button key={m} type="button" aria-pressed={m === mode} className={cx('rounded px-3 py-1 font-medium', m === mode ? 'bg-surface text-ink shadow-sm' : 'text-ink-soft hover:text-ink')} onClick={() => onChange(m)}>{t(m)}</button>
      ))}
    </div>
  );
}

const SHOWN = 3;

/** The saved report's layout was changed by hand: what to do, and what was changed. */
export function EditedBanner({ quick }: { quick: QuickMode }) {
  const [hidden, setHidden] = useState(false);
  if (hidden) return null;
  const texts = quick.reasons.map((r) => reasonText(r));
  return (
    <div role="status" className="flex items-start gap-3 border-b border-line bg-accent-soft/40 px-4 py-2 text-[13px]">
      <PencilRuler size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
      <div className="min-w-0 flex-1">
        <b>{dataChanged(quick) ? t('gone') : t('editedTitle')}</b> {!dataChanged(quick) && t('edited')}
        <details className="text-xs text-ink-soft">
          <summary className="cursor-pointer">{t('why')}</summary>
          <ul className="list-disc pl-5">
            {texts.slice(0, SHOWN).map((x, i) => <li key={i}>{x}</li>)}
            {texts.length > SHOWN && <li>{t('more', { count: texts.length - SHOWN })}</li>}
          </ul>
        </details>
      </div>
      <button aria-label={t('dismiss')} className="shrink-0 text-ink-soft" onClick={() => setHidden(true)}><X size={16} /></button>
    </div>
  );
}

/** What a Quick change would lose of what was done in Designer: the author decides before it counts. */
export function LostDialog({ lost, onAnswer }: { lost: QuickEdit[] | null; onAnswer: (goOn: boolean) => void }) {
  return (
    <Modal open={!!lost} onOpenChange={(o) => { if (!o) onAnswer(false); }} title={t('lostTitle')} width={480}
      footer={<><Button variant="ghost" onClick={() => onAnswer(false)}>{t('keep')}</Button><Button variant="primary" onClick={() => onAnswer(true)}>{t('goOn')}</Button></>}>
      <div className="text-sm">
        <p className="mb-1">{t('lostText')}</p>
        <ul className="list-disc pl-5">{lost?.map((x, i) => <li key={i}>{reasonText(x)}</li>)}</ul>
      </div>
    </Modal>
  );
}

/** Before the first change of a Quick report's data: from then on Quick can't be used (CWBA-384). */
export function DataDialog({ open, onAnswer }: { open: boolean; onAnswer: (goOn: boolean) => void }) {
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onAnswer(false); }} title={t('dataTitle')} width={480}
      footer={<><Button variant="ghost" onClick={() => onAnswer(false)}>{t('keep')}</Button><Button variant="primary" onClick={() => onAnswer(true)}>{t('goOn')}</Button></>}>
      <p className="text-sm">{t('dataText')}</p>
    </Modal>
  );
}

/** Quick on a layout edited by hand (3b): what can be changed here, and the two ways on. */
export function LimitedBanner({ onDesigner, onRebuild }: { onDesigner: () => void; onRebuild: () => void }) {
  return (
    <div role="status" className="flex items-center gap-3 border-b border-line bg-accent-soft/40 px-4 py-1.5 text-[13px]">
      <PencilRuler size={16} className="shrink-0" aria-hidden="true" />
      <span className="min-w-0 flex-1">{t('limited')}</span>
      <Button size="sm" variant="ghost" onClick={onDesigner}>{t('openDesigner')}</Button>
      <Button size="sm" variant="ghost" onClick={onRebuild}>{t('rebuild')}</Button>
    </div>
  );
}

/** CWBA-903: Quick for a user who may read the report but not change it. */
export function QuickReadOnlyBanner() {
  return (
    <div role="status" className="flex items-center gap-3 border-b border-line bg-accent-soft/40 px-4 py-1.5 text-[13px]">
      <Lock size={16} className="shrink-0" aria-hidden="true" />
      <span className="min-w-0 flex-1">{t('readOnly')}</span>
    </div>
  );
}

/** The first hand edit of a layout Quick made (3a): what that means, and a way back. */
export function HandEditBanner({ edit, onUndo, onKeep }: { edit: { code: 'added' | 'deleted' | 'moved'; name: string }; onUndo: () => void; onKeep: () => void }) {
  return (
    <div role="status" className="flex items-start gap-3 border-b border-line bg-accent-soft/40 px-4 py-2 text-[13px]">
      <PencilRuler size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
      <div className="min-w-0 flex-1"><b>{t('nowEdited')}</b> {t(`did.${edit.code}`, { name: edit.name })} {t('nowText')}</div>
      <Button size="sm" variant="ghost" onClick={onUndo}>{t(`undoIt.${edit.code}`)}</Button>
      <Button size="sm" variant="ghost" onClick={onKeep}>{t('keepIt')}</Button>
    </div>
  );
}

/** "Rebuild the layout?" (3c): what is lost, what stays; the answer counts only when the author agrees. */
export function RebuildDialog({ lost, onAnswer }: { lost: QuickEdit[] | 'asking' | null; onAnswer: (goOn: boolean) => void }) {
  const list = Array.isArray(lost) ? lost : null;
  return (
    <Modal open={!!lost} onOpenChange={(o) => { if (!o) onAnswer(false); }} title={t('rebuildTitle')} width={520}
      footer={<><Button variant="ghost" onClick={() => onAnswer(false)}>{t('cancel')}</Button><Button variant="primary" disabled={!list} onClick={() => onAnswer(true)}>{t('rebuildGo')}</Button></>}>
      <div className="space-y-3 text-sm">
        <p>{t('rebuildText')}</p>
        {!list ? <Spinner label={t('rebuilding')} /> : <>
          <div><b>{t('youLose')}</b>
            {list.length ? <ul className="list-disc pl-5">{list.map((x, i) => <li key={i}>{reasonText(x)}</li>)}</ul> : <p className="text-ink-soft">{t('nothingLost')}</p>}
          </div>
          <div><b>{t('youKeep')}</b><ul className="list-disc pl-5">{(['fields', 'look'] as const).map((x) => <li key={x}>{t(`keepList.${x}`)}</li>)}</ul></div>
          <p className="text-ink-soft">{t('rebuildUndo')}</p>
        </>}
      </div>
    </Modal>
  );
}
