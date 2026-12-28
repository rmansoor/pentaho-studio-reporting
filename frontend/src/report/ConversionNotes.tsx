/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { conversionApi } from './conversion';
import { reportEditorsTexts as t } from '../i18n/reportEditors';

/** What a .prpt made from the saved Quick report won't keep, and what is different to edit (CWBA-262), shown before it is made. */
export function ConversionNotes({ path, onRead }: { path: string; onRead?: () => void }) {
  const [notes, setNotes] = useState<string[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let on = true;
    setNotes(null);
    setError(null);
    conversionApi.notes(path).then(
      (n) => {
        if (!on) return;
        setNotes(n);
        onRead?.();
      },
      (e: unknown) => on && setError(e instanceof Error ? e.message : String(e)),
    );
    return () => {
      on = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [path]);
  if (error) return <p role="alert" className="text-danger">{t('notes.failed', { error })}</p>;
  if (!notes) return <p className="text-ink-soft">{t('notes.checking')}</p>;
  if (!notes.length) return <p className="text-ink-soft">{t('notes.allCarries')}</p>;
  return (
    <div>
      <p className="mb-1 font-medium text-ink">{t('notes.before')}</p>
      <ul className="list-disc space-y-1 pl-5 text-ink-soft">{notes.map((n) => <li key={n}>{n}</li>)}</ul>
    </div>
  );
}
