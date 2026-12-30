/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { ArrowDown, ArrowUp, Plus, X } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Button, ErrorBox, Modal, Spinner, cx, toast } from '@studio/common/components/ui';
import { designerApi, fieldsApi, type DesignerDocument, type ReportField } from './designerApi';
import {
  STEPS, blocked, formatsFor, moved, placeable, request, unplaced,
  type Alignment, type WizardAnswers, type WizardField, type WizardGroup, type WizardStep,
} from './wizard';
import { elementsTexts as tx } from '../i18n/elements';

const KEEP = '';
const ALIGNMENTS: Alignment[] = ['left', 'center', 'right', 'justify'];

/**
 * The report wizard (RD-12.2, CWBA-272), as Report Designer's: look, data, layout, format. It works on the saved
 * report and replaces its layout with the one it makes, so unsaved changes have to be saved first; the report keeps
 * its data sources and parameters. The made report is saved, and the designer opens it again.
 */
export function WizardDialog({ open, doc, dirty, onClose, onDone }: {
  open: boolean; doc: DesignerDocument; dirty: boolean; onClose: () => void; onDone: () => void;
}) {
  const queries = [...new Set((doc.report.dataSources ?? []).flatMap((s) => s.queries))];
  const first = (): WizardAnswers => ({ query: doc.report.query && queries.includes(doc.report.query) ? doc.report.query : queries[0] ?? '', groups: [], fields: [] });
  const [step, setStep] = useState<WizardStep>('look');
  const [a, setA] = useState<WizardAnswers>(first);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open) {
      setStep('look');
      setA(first());
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const templates = useQuery({ queryKey: ['designerTemplates'], queryFn: designerApi.templates, enabled: open });
  const options = useQuery({ queryKey: ['wizardOptions'], queryFn: designerApi.wizardOptions, enabled: open, staleTime: Infinity });
  const fields = useQuery({
    queryKey: ['wizardFields', doc.path, doc.fileVersion, a.query], queryFn: ({ signal }) => fieldsApi.get(doc.path, signal, a.query),
    enabled: open && !!a.query && (step === 'layout' || step === 'format'), staleTime: 60_000,
  });
  const listed: ReportField[] | undefined = fields.data?.fields;
  const typeOf = (name: string) => listed?.find((f) => f.name === name)?.type;
  const labelOf = (name: string) => listed?.find((f) => f.name === name)?.label;
  const at = STEPS.findIndex((s) => s.id === step);
  const why = blocked(step, a, listed) ?? (step === 'layout' && fields.data?.error ? fields.data.error : null);

  const set = (change: Partial<WizardAnswers>) => setA((x) => ({ ...x, ...change }));
  const setGroup = (i: number, g: Partial<WizardGroup>) => set({ groups: a.groups.map((x, j) => (j === i ? { ...x, ...g } : x)) });
  const setField = (i: number, f: Partial<WizardField>) => set({ fields: a.fields.map((x, j) => (j === i ? { ...x, ...f } : x)) });

  const finish = async () => {
    setBusy(true);
    try {
      await designerApi.wizard(doc, request(a));
      toast(tx('wizard.made'));
      onDone();
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };

  const input = 'h-7 w-full rounded border border-line bg-canvas px-1.5 text-xs text-ink';
  const list = (title: string, items: { field: string }[], key: 'groups' | 'fields') => (
    <div className="flex-1">
      <h3 className="mb-1 text-xs font-semibold text-ink-soft">{title}</h3>
      <ul aria-label={title} className="min-h-24 rounded border border-line text-sm">
        {items.map((x, i) => (
          <li key={x.field} className="flex items-center gap-1 border-b border-line px-2 py-1 last:border-0">
            <span className="flex-1 truncate">{x.field}</span>
            <Button size="sm" variant="ghost" aria-label={tx('wizard.moveUp', { field: x.field })} disabled={i === 0} onClick={() => set({ [key]: moved(a[key] as { field: string }[], i, -1) })}><ArrowUp size={13} /></Button>
            <Button size="sm" variant="ghost" aria-label={tx('wizard.moveDown', { field: x.field })} disabled={i === items.length - 1} onClick={() => set({ [key]: moved(a[key] as { field: string }[], i, 1) })}><ArrowDown size={13} /></Button>
            <Button size="sm" variant="ghost" aria-label={tx('wizard.remove', { field: x.field })} onClick={() => set({ [key]: (a[key] as { field: string }[]).filter((_, j) => j !== i) })}><X size={13} /></Button>
          </li>
        ))}
      </ul>
    </div>
  );

  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={tx('wizard.title')} width={760}
      description={tx('wizard.description')}
      footer={<>
        <Button variant="ghost" onClick={onClose}>{tx('wizard.cancel')}</Button>
        <Button variant="ghost" disabled={at === 0} onClick={() => setStep(STEPS[at - 1].id)}>{tx('wizard.back')}</Button>
        {at < STEPS.length - 1
          ? <Button variant="primary" disabled={!!why} title={why ?? undefined} onClick={() => setStep(STEPS[at + 1].id)}>{tx('wizard.next')}</Button>
          : <Button variant="primary" disabled={!!why || busy || dirty} title={dirty ? tx('wizard.saveFirst') : why ?? undefined} onClick={() => void finish()}>{tx('wizard.make')}</Button>}
      </>}>
      <ol aria-label={tx('wizard.stepsLabel')} className="mb-3 flex gap-2 text-xs">
        {STEPS.map((s, i) => <li key={s.id} aria-current={s.id === step ? 'step' : undefined} className={cx('rounded-full px-2 py-0.5', s.id === step ? 'bg-accent text-accent-ink' : i < at ? 'bg-accent-soft' : 'bg-sunken text-ink-soft')}>{i + 1}. {tx(`wizard.steps.${s.id}`)}</li>)}
      </ol>
      {dirty && <p className="mb-2 text-xs text-ink-soft">{tx('wizard.dirty')}</p>}

      {step === 'look' && (
        <div role="radiogroup" aria-label={tx('wizard.steps.look')} className="grid max-h-[50vh] grid-cols-2 gap-2 overflow-auto">
          {[{ id: KEEP, name: tx('wizard.ownLook') }, ...(templates.data?.templates ?? [])].map((t) => (
            <button key={t.id} type="button" role="radio" aria-checked={(a.template ?? KEEP) === t.id} onClick={() => set({ template: t.id || undefined })}
              className={cx('rounded-lg border p-3 text-left text-sm', (a.template ?? KEEP) === t.id ? 'border-accent bg-accent-soft/40' : 'border-line hover:border-accent')}>
              {t.name}
            </button>
          ))}
          {templates.isLoading && <Spinner label={tx('wizard.readingTemplates')} />}
        </div>
      )}

      {step === 'data' && (queries.length === 0
        ? <p className="text-sm text-ink-soft">{tx('wizard.noQueries')}</p>
        : (
          <label className="flex items-center gap-2 text-sm">{tx('wizard.query')}
            <select aria-label={tx('wizard.query')} className="h-8 rounded-md border border-line bg-surface px-2 text-sm" value={a.query}
              onChange={(e) => set({ query: e.target.value, groups: [], fields: [] })}>
              {queries.map((q) => <option key={q} value={q}>{q}</option>)}
            </select>
          </label>
        ))}

      {step === 'layout' && (fields.isLoading ? <Spinner label={tx('wizard.readingFields')} /> : fields.error ? <ErrorBox error={fields.error} /> : (
        <div className="flex gap-3">
          <div className="flex-1">
            <h3 className="mb-1 text-xs font-semibold text-ink-soft">{tx('wizard.fields')}</h3>
            <ul aria-label={tx('wizard.fields')} className="max-h-[45vh] min-h-24 overflow-auto rounded border border-line text-sm">
              {unplaced(listed ?? [], a).map((f) => (
                <li key={f.name} className="flex items-center gap-1 border-b border-line px-2 py-1 last:border-0">
                  <span className="flex-1 truncate" title={f.type}>{f.label ?? f.name}</span>
                  <Button size="sm" variant="ghost" aria-label={tx('wizard.groupBy', { field: f.name })} onClick={() => set({ groups: [...a.groups, { field: f.name }] })}><Plus size={13} /> {tx('wizard.group')}</Button>
                  <Button size="sm" variant="ghost" aria-label={tx('wizard.show', { field: f.name })} onClick={() => set({ fields: [...a.fields, { field: f.name }] })}><Plus size={13} /> {tx('wizard.detail')}</Button>
                </li>
              ))}
            </ul>
            {listed && placeable(listed).length === 0 && <p className="mt-1 text-xs text-ink-soft">{tx('wizard.noColumns')}</p>}
          </div>
          {list(tx('wizard.groups'), a.groups, 'groups')}
          {list(tx('wizard.details'), a.fields, 'fields')}
        </div>
      ))}

      {step === 'format' && (
        <div className="max-h-[55vh] overflow-auto text-xs">
          {a.groups.length > 0 && (
            <table className="mb-3 w-full" aria-label={tx('wizard.groupFormats')}>
              <thead><tr className="text-left text-ink-soft"><th className="py-1">{tx('wizard.group')}</th><th>{tx('wizard.label')}</th><th>{tx('wizard.totalsLabel')}</th></tr></thead>
              <tbody>
                {a.groups.map((g, i) => (
                  <tr key={g.field} className="border-t border-line">
                    <td className="py-1 pr-2">{g.field}</td>
                    <td className="pr-2"><input aria-label={tx('wizard.groupLabelOf', { field: g.field })} className={input} placeholder={labelOf(g.field) ?? g.field} value={g.label ?? ''} onChange={(e) => setGroup(i, { label: e.target.value })} /></td>
                    <td><input aria-label={tx('wizard.totalsLabelOf', { field: g.field })} className={input} value={g.totalsLabel ?? ''} onChange={(e) => setGroup(i, { totalsLabel: e.target.value })} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <table className="w-full" aria-label={tx('wizard.fieldFormats')}>
            <thead><tr className="text-left text-ink-soft"><th className="py-1">{tx('wizard.field')}</th><th>{tx('wizard.label')}</th><th>{tx('wizard.format')}</th><th>{tx('wizard.total')}</th><th>{tx('wizard.align')}</th><th>{tx('wizard.width')}</th><th title={tx('wizard.changesOnlyTitle')}>{tx('wizard.changesOnly')}</th></tr></thead>
            <tbody>
              {a.fields.map((f, i) => {
                const formats = formatsFor(typeOf(f.field));
                return (
                  <tr key={f.field} className="border-t border-line">
                    <td className="py-1 pr-2">{f.field}</td>
                    <td className="pr-2"><input aria-label={tx('wizard.labelOf', { field: f.field })} className={input} placeholder={labelOf(f.field) ?? f.field} value={f.label ?? ''} onChange={(e) => setField(i, { label: e.target.value })} /></td>
                    <td className="pr-2">
                      <input aria-label={tx('wizard.formatOf', { field: f.field })} className={input} list={formats.length ? `wizard-formats-${i}` : undefined} value={f.format ?? ''} onChange={(e) => setField(i, { format: e.target.value })} />
                      {formats.length > 0 && <datalist id={`wizard-formats-${i}`}>{formats.map((x) => <option key={x} value={x} />)}</datalist>}
                    </td>
                    <td className="pr-2">
                      <select aria-label={tx('wizard.totalOf', { field: f.field })} className={input} value={f.aggregation ?? ''} onChange={(e) => setField(i, { aggregation: e.target.value || undefined })}>
                        <option value="">{tx('wizard.none')}</option>
                        {(options.data?.aggregations ?? []).map((o) => <option key={o.class} value={o.class}>{o.label}</option>)}
                      </select>
                    </td>
                    <td className="pr-2">
                      <select aria-label={tx('wizard.alignmentOf', { field: f.field })} className={input} value={f.alignment ?? ''} onChange={(e) => setField(i, { alignment: (e.target.value || undefined) as Alignment | undefined })}>
                        <option value="">{tx('wizard.automatic')}</option>
                        {ALIGNMENTS.map((x) => <option key={x} value={x}>{tx(`wizard.alignments.${x}`)}</option>)}
                      </select>
                    </td>
                    <td className="pr-2"><input aria-label={tx('wizard.widthOf', { field: f.field })} inputMode="numeric" className={cx(input, 'w-16')} placeholder={tx('wizard.auto')} value={f.width ?? ''}
                      onChange={(e) => setField(i, { width: e.target.value.trim() ? Number(e.target.value) : undefined })} /></td>
                    <td className="text-center"><input type="checkbox" aria-label={tx('wizard.onlyChangesOf', { field: f.field })} checked={!!f.onlyChanging} onChange={(e) => setField(i, { onlyChanging: e.target.checked })} /></td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {why && step !== 'look' && <p role="status" className="mt-2 text-xs text-ink-soft">{why}</p>}
    </Modal>
  );
}
