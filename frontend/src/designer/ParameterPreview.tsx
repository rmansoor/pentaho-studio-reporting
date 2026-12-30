/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useEffect, useId, useState } from 'react';
import { cx } from '@studio/common/components/ui';
import { parametersApi, type PanelParameter, type ParameterPanel, type ReportParameter } from './designerApi';
import { controlFor, dayOf, fromText, pick, sent } from './parameterPanel';
import { elementsTexts as tx } from '../i18n/elements';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';

/**
 * The parameter preview (RD-4.2, CWBA-252): the parameter panel as a viewer will see it, for the parameter list being
 * edited. Each list's values come from its saved query (a query added since the save gets a note instead), run on the server under the data source rules with the other
 * parameters' current values, so a choice in one list updates the lists that depend on it (cascading).
 */
export function ParameterPreview({ path, fileVersion, parameters, queries = [] }: { path: string; fileVersion: string | null; parameters: ReportParameter[]; queries?: string[][] }) {
  const [values, setValues] = useState<Record<string, string | string[]>>({});
  // the viewer's values start again when the parameter list changes
  const key = JSON.stringify(parameters);
  // CWBA-1274: the names of the edited data sources' queries, so a list on a query added since the last save previews
  // with a note; only the names go, never a query's text or connection
  const named = JSON.stringify(queries);
  useEffect(() => setValues({}), [key]);
  const q = useQuery({
    queryKey: ['parameterPreview', path, fileVersion, key, named, JSON.stringify(values)],
    queryFn: ({ signal }) => parametersApi.preview({ path, parameters, values, dataSources: queries.map((q) => ({ queries: q })) }, signal),
    placeholderData: keepPreviousData, retry: false, staleTime: 10_000,
  });
  const set = (name: string, v: string | string[]) => setValues((old) => ({ ...old, [name]: v }));
  const panel = q.data;
  return (
    <section aria-label={tx('preview.label')} aria-busy={q.isFetching} className="flex flex-col gap-3">
      <p className="text-xs text-ink-soft">
        {tx('preview.intro')}
      </p>
      {q.error && <p role="alert" className="text-sm text-danger">{(q.error as Error).message}</p>}
      {q.isLoading && <p className="text-sm text-ink-soft">{tx('preview.reading')}</p>}
      {panel?.notes.map((n) => <p key={n} className="text-xs text-[#7a5300]">{n}</p>)}
      {panel && <ParameterFields panel={panel} busy={q.isFetching} onChange={set} />}
    </section>
  );
}

/** The panel's fields (also the report preview's, RD-7.1); hidden parameters are listed with their values. */
export function ParameterFields({ panel, busy = false, onChange }: { panel: ParameterPanel; busy?: boolean; onChange: (name: string, v: string | string[]) => void }) {
  const shown = panel.parameters.filter((p) => !p.hidden);
  const hidden = panel.parameters.filter((p) => p.hidden);
  return (
    <>
      {shown.length === 0 && <p className="text-sm text-ink-faint">{tx('preview.noneShown')}</p>}
      <div className={cx('flex flex-col gap-3', busy && 'opacity-70')}>
        {shown.map((p) => <Field key={p.name} p={p} onChange={(v) => onChange(p.name, v)} />)}
      </div>
      {hidden.length > 0 && (
        <p className="text-xs text-ink-faint">
          {tx('preview.hidden', { list: hidden.map((p) => `${p.name} = ${p.value.join(', ') || tx('preview.none')}${p.error ? ` (${p.error})` : ''}`).join('; ') })}
        </p>
      )}
    </>
  );
}

function Field({ p, onChange }: { p: PanelParameter; onChange: (v: string | string[]) => void }) {
  const control = controlFor(p);
  const choices = p.choices ?? [];
  // unique on the page, which also has the other open reports
  const id = `pp-${useId()}`;
  const choose = (value: string) => onChange(sent(pick(p.value, value, p.multi), p.multi));
  const horizontal = p.layout === 'horizontal';
  let body;
  if (control === 'dropdown') {
    body = (
      <select id={id} aria-label={p.label} className={input} value={p.value[0] ?? ''} onChange={(e) => onChange(e.target.value)}>
        {(!p.mandatory || p.value.length === 0) && <option value="">{p.mandatory ? tx('preview.choose') : tx('preview.none')}</option>}
        {choices.map((c, i) => <option key={i} value={c.value ?? ''}>{c.label ?? c.value ?? ''}</option>)}
      </select>
    );
  } else if (control === 'list') {
    body = (
      <select id={id} aria-label={p.label} multiple={p.multi} size={Math.max(2, Math.min(20, Number(p.visibleItems) || 5))} className={cx(input, 'h-auto py-1')}
        value={p.multi ? p.value : p.value[0] ?? ''}
        onChange={(e) => onChange(p.multi ? [...e.target.selectedOptions].map((o) => o.value) : e.target.value)}>
        {choices.map((c, i) => <option key={i} value={c.value ?? ''}>{c.label ?? c.value ?? ''}</option>)}
      </select>
    );
  } else if (control === 'radio' || control === 'checkbox') {
    body = (
      <div role={control === 'radio' ? 'radiogroup' : 'group'} aria-label={p.label} className={cx('flex gap-x-4 gap-y-1 text-sm', horizontal ? 'flex-row flex-wrap' : 'flex-col')}>
        {choices.map((c, i) => (
          <label key={i} className="flex items-center gap-1">
            <input type={control} name={id} checked={p.value.includes(c.value ?? '')} onChange={() => choose(c.value ?? '')} /> {c.label ?? c.value}
          </label>
        ))}
      </div>
    );
  } else if (control === 'togglebutton') {
    body = (
      <div role="group" aria-label={p.label} className={cx('flex gap-1', horizontal ? 'flex-row flex-wrap' : 'flex-col items-start')}>
        {choices.map((c, i) => {
          const on = p.value.includes(c.value ?? '');
          return (
            <button key={i} type="button" aria-pressed={on} onClick={() => choose(c.value ?? '')}
              className={cx('rounded-md border px-2 py-1 text-sm', on ? 'border-accent bg-accent-soft font-medium text-accent-strong' : 'border-line bg-surface hover:bg-sunken')}>
              {c.label ?? c.value}
            </button>
          );
        })}
      </div>
    );
  } else {
    body = <TextField p={p} control={control} id={id} onChange={onChange} />;
  }
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-xs font-medium text-ink-soft">{p.label}{p.mandatory && <span className="text-danger"> *</span>}</label>
      {body}
      {p.list && p.more && <p className="text-xs text-ink-faint">{tx('preview.firstOnly', { count: choices.length })}</p>}
      {p.list && !p.note && choices.length === 0 && <p className="text-xs text-ink-faint">{tx('preview.noValues')}</p>}
      {p.note && <p className="text-xs text-[#7a5300]">{p.note}</p>}
      {p.error && <p role="alert" className="text-xs text-danger">{p.error}</p>}
    </div>
  );
}

/** A text field sends its value when it is left or Enter is pressed (not on every key). */
function TextField({ p, control, id, onChange }: { p: PanelParameter; control: string; id: string; onChange: (v: string | string[]) => void }) {
  const shown = control === 'datepicker' ? dayOf(p.value[0]) : p.multi ? p.value.join('\n') : p.value[0] ?? '';
  const [text, setText] = useState(shown);
  useEffect(() => setText(shown), [shown]);
  const commit = (t: string) => {
    if (t !== shown) onChange(sent(fromText(t, p.multi), p.multi));
  };
  if (control === 'multi-line' || p.multi) {
    return <textarea id={id} aria-label={p.label} rows={3} className={cx(input, 'h-auto py-1')} value={text} onChange={(e) => setText(e.target.value)} onBlur={(e) => commit(e.target.value)} />;
  }
  return (
    <input id={id} aria-label={p.label} type={control === 'datepicker' ? 'date' : 'text'} className={input} value={text}
      onChange={(e) => { setText(e.target.value); if (control === 'datepicker') commit(e.target.value); }}
      onBlur={(e) => commit(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter') commit((e.target as HTMLInputElement).value); }} />
  );
}
