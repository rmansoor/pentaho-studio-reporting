import { PencilRuler, X } from 'lucide-react';
import { useState } from 'react';
import { Button, cx } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import { TEXTS, dataChanged, reasonText, useLanguage, type EditorMode, type QuickMode } from './quickMode';
import { ReportPreview } from './ReportPreview';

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
        <b>{dataChanged(quick) ? t.gone : t.editedTitle}</b> {t.edited}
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

/** Quick's side until it can change a .prpt: the report as it is now, with the unsaved changes made in Designer. */
export function QuickView({ doc, onDesigner }: { doc: DesignerDocument; onDesigner: () => void }) {
  const lang = useLanguage(true);
  const t = TEXTS[lang];
  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div role="status" lang={lang} className="flex items-center gap-3 border-b border-line bg-accent-soft/40 px-4 py-1.5 text-[13px]">
        <span className="flex-1">{t.preview}</span>
        <Button size="sm" variant="ghost" onClick={onDesigner}>{t.toDesigner}</Button>
      </div>
      <ReportPreview doc={doc} full onClose={onDesigner} onFull={onDesigner} />
    </div>
  );
}
