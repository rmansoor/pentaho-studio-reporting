/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import type { DesignerElement } from './designerApi';
import { DRILL_TYPES, linkOf, linkOps, linkReason, type LinkKind, type LinkSpec } from './links';
import type { Op, Edited } from './ops';
import { propertiesTexts as t } from '../i18n/properties';

const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';
const label = 'flex flex-col gap-1 text-xs text-ink-soft';
const KINDS: LinkKind[] = ['none', 'report', 'url', 'formula'];

/**
 * RD-7.3 (CWBA-261): an element's link: a drill-down to a report or Studio content with parameters from the row
 * (fields or formulas), a fixed web address, or a formula; its tooltip and the window it opens in.
 */
export function LinkDialog({ el, fields, open, edit, onClose }: { el: DesignerElement; fields: string[]; open: boolean; edit: (op: Op) => Edited; onClose: () => void }) {
  const [spec, setSpec] = useState<LinkSpec>(() => linkOf(el));
  const [browse, setBrowse] = useState(false);
  useEffect(() => {
    if (open) setSpec(linkOf(el));
  }, [open, el]);
  if (!open) return null;
  const set = (patch: Partial<LinkSpec>) => setSpec({ ...spec, ...patch });
  const apply = () => {
    const why = linkReason(spec);
    if (why) return toast(why, 'error');
    const ops = linkOps(el, spec);
    if (!ops.length) return onClose();
    if (edit({ kind: 'batch', ops }) !== false) onClose();
  };
  const windowChoice = ['', '_blank', '_parent', '_top'].includes(spec.window) ? spec.window : 'named';
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={t('link.title')} width={640}
      description={t('link.description')}
      footer={<><Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button><Button onClick={apply}>{t('common.apply')}</Button></>}>
      <div className="flex flex-col gap-3">
        <fieldset className="flex flex-wrap gap-x-4 gap-y-1 text-sm"><legend className="mb-1 text-xs text-ink-soft">{t('link.goesTo')}</legend>
          {KINDS.map((k) => <label key={k} className="flex items-center gap-1"><input type="radio" name="link-kind" checked={spec.kind === k} onChange={() => set({ kind: k })} /> {t(`link.kinds.${k}`)}</label>)}
        </fieldset>
        {spec.kind === 'report' && (
          <>
            <div className={label}>{t('link.target')}
              <div className="flex gap-1">
                <input aria-label={t('link.targetLabel')} className={cx(input, 'font-mono text-[12px]')} value={spec.path} placeholder="/public/Steel Wheels/Reports/Inventory.prpt" onChange={(e) => set({ path: e.target.value })} />
                <Button size="sm" variant="ghost" onClick={() => setBrowse(true)}>{t('link.browse')}</Button>
              </div>
            </div>
            <div className={label}>{t('link.parameters')}
              <table className="w-full text-sm">
                <tbody>
                  {spec.params.map((p, i) => (
                    <tr key={i}>
                      <td className="pr-1"><input aria-label={t('link.paramName', { n: i + 1 })} className={input} value={p.name} placeholder={t('link.paramExample')} onChange={(e) => set({ params: spec.params.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)) })} /></td>
                      <td className="pr-1"><input aria-label={t('link.paramValue', { n: i + 1 })} list="link-fields" className={cx(input, 'font-mono text-[12px]')} value={p.value} placeholder="[REGION]" onChange={(e) => set({ params: spec.params.map((x, j) => (j === i ? { ...x, value: e.target.value } : x)) })} /></td>
                      <td><button aria-label={t('link.removeParam', { n: i + 1 })} className="rounded p-1 text-ink-faint hover:text-danger" onClick={() => set({ params: spec.params.filter((_, j) => j !== i) })}><Trash2 size={13} /></button></td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <datalist id="link-fields">{fields.map((f) => <option key={f} value={`[${f}]`} />)}</datalist>
              <div><Button size="sm" variant="ghost" onClick={() => set({ params: [...spec.params, { name: '', value: '' }] })}><Plus size={13} /> {t('link.parameter')}</Button></div>
              <span className="text-xs text-ink-faint">{t('link.valueHint')}</span>
            </div>
          </>
        )}
        {spec.kind === 'url' && (
          <label className={label}>{t('link.webAddress')}<input aria-label={t('link.webAddress')} className={cx(input, 'font-mono text-[12px]')} value={spec.url} placeholder="https://example.com/orders" onChange={(e) => set({ url: e.target.value })} /></label>
        )}
        {spec.kind === 'formula' && (
          <label className={label}>{t('link.formula')}<input aria-label={t('link.formulaLabel')} className={cx(input, 'font-mono text-[12px]')} value={spec.formula} placeholder='="https://example.com/?id=" & [ID]' onChange={(e) => set({ formula: e.target.value })} />
            <span className="text-xs text-ink-faint">{t('link.formulaHint')}</span>
          </label>
        )}
        {spec.kind !== 'none' && (
          <div className="grid grid-cols-2 gap-3">
            <label className={label}>{t('link.tooltip')}<input aria-label={t('link.tooltip')} className={input} value={spec.title} onChange={(e) => set({ title: e.target.value })} /></label>
            <label className={label}>{t('link.opensIn')}
              <select aria-label={t('link.opensIn')} className={input} value={windowChoice} onChange={(e) => set({ window: e.target.value === 'named' ? 'report' : e.target.value })}>
                <option value="">{t('link.sameWindow')}</option>
                <option value="_blank">{t('link.newWindow')}</option>
                <option value="_parent">{t('link.parentFrame')}</option>
                <option value="_top">{t('link.wholeWindow')}</option>
                <option value="named">{t('link.namedWindow')}</option>
              </select>
            </label>
            {windowChoice === 'named' && <label className={label}>{t('link.windowName')}<input aria-label={t('link.windowName')} className={input} value={spec.window} onChange={(e) => set({ window: e.target.value })} /></label>}
          </div>
        )}
      </div>
      <FileDialog open={browse} onOpenChange={setBrowse} mode="open" extensions={DRILL_TYPES} title={t('link.browseTitle')}
        onChoose={(p) => { setBrowse(false); set({ path: p }); }} />
    </Modal>
  );
}
