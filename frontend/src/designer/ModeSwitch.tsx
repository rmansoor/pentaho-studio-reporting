import { PencilRuler, X } from 'lucide-react';
import { useState } from 'react';
import { Button, Modal, cx } from '@studio/common/components/ui';
import type { QuickEdit } from './quickChanges';
import { TEXTS, dataChanged, reasonText, useLanguage, type EditorMode, type QuickMode } from './quickMode';

/** Quick | Designer (CWBA-383): switches at any time, without a question and without converting. */
export function ModeSwitch({ mode, onChange }: { mode: EditorMode; onChange: (m: EditorMode) => void }) {
  const t = TEXTS[useLanguage(true)];
  return (
    <div role="group" aria-label={t.modes} className="mr-2 flex shrink-0 rounded-md border border-line bg-sunken p-0.5 text-xs">
      {(['quick', 'designer'] as const).map((m) => (
        <button key={m} type="button" aria-pressed={m === mode} className={cx('rounded px-3 py-1 font-medium', m === mode ? 'bg-surface text-ink shadow-sm' : 'text-ink-soft hover:text-ink')} onClick={() => onChange(m)}>{t[m]}</button>
      ))}
    </div>
  );
}

const SHOWN = 3;

/** The saved report's layout was changed by hand: what to do, and what was changed. */
export function EditedBanner({ quick }: { quick: QuickMode }) {
  const lang = useLanguage(true);
  const [hidden, setHidden] = useState(false);
  if (hidden) return null;
  const t = TEXTS[lang];
  const texts = quick.reasons.map((r) => reasonText(r, lang));
  return (
    <div role="status" lang={lang} className="flex items-start gap-3 border-b border-line bg-accent-soft/40 px-4 py-2 text-[13px]">
      <PencilRuler size={16} className="mt-0.5 shrink-0" aria-hidden="true" />
      <div className="min-w-0 flex-1">
        <b>{dataChanged(quick) ? t.gone : t.editedTitle}</b> {!dataChanged(quick) && t.edited}
        <details className="text-xs text-ink-soft">
          <summary className="cursor-pointer">{t.why}</summary>
          <ul className="list-disc pl-5">
            {texts.slice(0, SHOWN).map((x, i) => <li key={i}>{x}</li>)}
            {texts.length > SHOWN && <li>{t.more(texts.length - SHOWN)}</li>}
          </ul>
        </details>
      </div>
      <button aria-label={t.dismiss} className="shrink-0 text-ink-soft" onClick={() => setHidden(true)}><X size={16} /></button>
    </div>
  );
}

/** What a Quick change would lose of what was done in Designer: the author decides before it counts. */
export function LostDialog({ lost, onAnswer }: { lost: QuickEdit[] | null; onAnswer: (goOn: boolean) => void }) {
  const lang = useLanguage(true);
  const t = TEXTS[lang];
  return (
    <Modal open={!!lost} onOpenChange={(o) => { if (!o) onAnswer(false); }} title={t.lostTitle} width={480}
      footer={<><Button variant="ghost" onClick={() => onAnswer(false)}>{t.keep}</Button><Button variant="primary" onClick={() => onAnswer(true)}>{t.goOn}</Button></>}>
      <div lang={lang} className="text-sm">
        <p className="mb-1">{t.lostText}</p>
        <ul className="list-disc pl-5">{lost?.map((x, i) => <li key={i}>{reasonText(x, lang)}</li>)}</ul>
      </div>
    </Modal>
  );
}

/** Before the first change of a Quick report's data: from then on Quick can't be used (CWBA-384). */
export function DataDialog({ open, onAnswer }: { open: boolean; onAnswer: (goOn: boolean) => void }) {
  const lang = useLanguage(true);
  const t = TEXTS[lang];
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onAnswer(false); }} title={t.dataTitle} width={480}
      footer={<><Button variant="ghost" onClick={() => onAnswer(false)}>{t.keep}</Button><Button variant="primary" onClick={() => onAnswer(true)}>{t.goOn}</Button></>}>
      <p lang={lang} className="text-sm">{t.dataText}</p>
    </Modal>
  );
}

/** Above Quick's side of a report whose layout was edited by hand. */
export function QuickNote() {
  const lang = useLanguage(true);
  return <div role="status" lang={lang} className="border-b border-line bg-accent-soft/40 px-4 py-1.5 text-[13px]"><b>{TEXTS[lang].editedTitle}</b> {TEXTS[lang].inQuick}</div>;
}
