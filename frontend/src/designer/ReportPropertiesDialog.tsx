/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import type { DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import {
  CORE, ENCODINGS, OUTPUT_TYPES, PAPERS, PROPERTY_KEYS, type Orientation, type PageSetup, type ReportProperties, type Unit,
  fromUnit, pageOf, pageOp, pageReason, paperName, propertyOps, propertyReason, toUnit,
} from './reportSettings';
import { propertiesTexts as t } from '../i18n/properties';

type Tab = 'general' | 'output' | 'page';
type Field = 'title' | 'author' | 'description' | 'subject' | 'keywords';
const FIELDS: readonly string[] = ['title', 'author', 'description', 'subject', 'keywords'];
const fieldLabel = (k: Field) => t(`report.fields.${k}`);
/** The output types' labels; PDF, Excel and CSV are names. */
const OUTPUT_LABEL: Record<string, 'ask' | 'htmlPaged' | 'htmlSingle' | 'rtf' | 'text'> = {
  '': 'ask', 'table/html;page-mode=page': 'htmlPaged', 'table/html;page-mode=stream': 'htmlSingle', 'table/rtf;page-mode=flow': 'rtf', 'pageable/text': 'text',
};
const input = 'h-8 w-full rounded-md border border-line bg-surface px-2 text-sm text-ink';

/**
 * Report properties (RD-2.6, CWBA-244): Report Designer's Report Properties and Page Setup in one dialog. General:
 * title, author, description, subject, keywords. Output: the preferred output (and whether it is locked) and the HTML
 * and CSV encodings. Page: paper (a preset or a custom size), orientation and margins, within the server's bounds.
 * Applying makes one undo step; the save sends it.
 */
export function ReportPropertiesDialog({ open, doc, edit, onClose }: {
  open: boolean; doc: DesignerDocument; edit: (op: Op) => Edited; onClose: () => void;
}) {
  const report = doc.report;
  const [tab, setTab] = useState<Tab>('general');
  const [props, setProps] = useState<ReportProperties>({});
  const [output, setOutput] = useState('');
  const [lock, setLock] = useState(false);
  const [page, setPage] = useState<PageSetup | null>(null);
  const [unit, setUnit] = useState<Unit>('in');
  const core = report.attributes[CORE] ?? {};
  useEffect(() => {
    if (!open) return;
    setProps({ ...(doc.properties ?? {}) });
    setOutput(typeof core['preferred-output-type'] === 'string' ? core['preferred-output-type'] : '');
    setLock(core['lock-preferred-output-type'] === 'true');
    setPage(pageOf(report));
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps

  const original = pageOf(report);
  const pageChanged = !!page && !!original && JSON.stringify(page) !== JSON.stringify(original);
  const pageWhy = page && pageChanged ? pageReason(page) : null;
  const propWhy = PROPERTY_KEYS.map((k) => [k, propertyReason(k, props[k] ?? '')] as const).find(([, w]) => w);

  const applyAll = () => {
    if (propWhy) { setTab(propWhy[0].endsWith('Encoding') ? 'output' : 'general'); toast(t('common.labelError', { label: FIELDS.includes(propWhy[0]) ? fieldLabel(propWhy[0] as Field) : t('report.encoding'), error: propWhy[1] }), 'error'); return; }
    if (pageWhy) { setTab('page'); toast(pageWhy, 'error'); return; }
    const ops: Op[] = [...propertyOps(doc, props)];
    const attr = (name: string, value: string | undefined) => {
      const now = core[name];
      if ((typeof now === 'string' ? now : undefined) !== value) ops.push({ kind: 'attribute', id: report.id, ns: CORE, name, value });
    };
    attr('preferred-output-type', output || undefined);
    attr('lock-preferred-output-type', lock ? 'true' : undefined);
    if (page && pageChanged) ops.push(pageOp(report, page));
    if (!ops.length || edit(ops.length === 1 ? ops[0] : { kind: 'batch', ops }) !== false) onClose();
  };

  const len = (k: keyof PageSetup, label: string) => (
    <label className="flex flex-col gap-1 text-xs text-ink-soft">{label}
      <input type="number" step="any" aria-label={label} className={input} value={page ? toUnit(page[k] as number, unit) : ''}
        onChange={(e) => page && setPage({ ...page, [k]: e.target.value === '' ? Number.NaN : fromUnit(Number(e.target.value), unit) })} />
    </label>
  );
  const swapped = page && page.orientation !== 'portrait';
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) onClose(); }} title={t('report.title')} width={620}
      description={t('report.description')}
      footer={<>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button onClick={applyAll}>{t('common.apply')}</Button>
      </>}>
      <div role="tablist" aria-label={t('report.title')} className="mb-3 flex gap-1 border-b border-line">
        {(['general', 'output', 'page'] as const).map((k) => (
          <button key={k} role="tab" aria-selected={tab === k} onClick={() => setTab(k)}
            className={cx('-mb-px border-b-2 px-2 py-1 text-xs font-semibold', tab === k ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
            {t(`report.${k}`)}
          </button>
        ))}
      </div>
      {tab === 'general' && (
        <div className="flex flex-col gap-2">
          {(['title', 'author', 'subject', 'keywords'] as const).map((k) => (
            <label key={k} className="flex flex-col gap-1 text-xs text-ink-soft">{fieldLabel(k)}
              <input aria-label={fieldLabel(k)} className={input} maxLength={500} value={props[k] ?? ''} onChange={(e) => setProps({ ...props, [k]: e.target.value })} />
            </label>
          ))}
          <label className="flex flex-col gap-1 text-xs text-ink-soft">{fieldLabel('description')}
            <textarea aria-label={fieldLabel('description')} rows={4} maxLength={10_000} className={cx(input, 'h-auto py-1')} value={props.description ?? ''} onChange={(e) => setProps({ ...props, description: e.target.value })} />
          </label>
        </div>
      )}
      {tab === 'output' && (
        <div className="flex flex-col gap-3">
          <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('report.preferredOutput')}
            <select aria-label={t('report.preferredOutput')} className={input} value={output} onChange={(e) => setOutput(e.target.value)}>
              {OUTPUT_TYPES.map(([v, l]) => <option key={v} value={v}>{v in OUTPUT_LABEL ? t(`report.outputs.${OUTPUT_LABEL[v]}`) : l}</option>)}
              {output && !OUTPUT_TYPES.some(([v]) => v === output) && <option value={output}>{output}</option>}
            </select>
          </label>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={lock} disabled={!output} onChange={(e) => setLock(e.target.checked)} /> {t('report.lock')}</label>
          {(['htmlEncoding', 'csvEncoding'] as const).map((k) => (
            <label key={k} className="flex flex-col gap-1 text-xs text-ink-soft">{t(`report.${k}`)}
              <select aria-label={t(`report.${k}`)} className={input} value={props[k] ?? ''} onChange={(e) => setProps({ ...props, [k]: e.target.value })}>
                <option value="">{t('report.serverDefault')}</option>
                {ENCODINGS.map((x) => <option key={x} value={x}>{x}</option>)}
                {props[k] && !ENCODINGS.includes(props[k]!) && <option value={props[k]}>{t('report.fromDesigner', { value: props[k] })}</option>}
              </select>
            </label>
          ))}
          <p className="text-xs text-ink-faint">{t('report.timeZones')}</p>
        </div>
      )}
      {tab === 'page' && (
        page === null
          ? <p className="text-sm text-ink-soft">{t('report.severalPages')}</p>
          : page && (
            <div className="flex flex-col gap-3">
              <div className="grid grid-cols-3 gap-2">
                <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('report.paper')}
                  <select aria-label={t('report.paper')} className={input} value={paperName(page)} onChange={(e) => {
                    const p = PAPERS.find((x) => x.name === e.target.value);
                    if (p) setPage({ ...page, width: p.width, height: p.height });
                  }}>
                    {PAPERS.map((p) => <option key={p.name} value={p.name}>{p.name}</option>)}
                    <option value="Custom">{t('report.custom')}</option>
                  </select>
                </label>
                <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('report.orientation')}
                  <select aria-label={t('report.orientation')} className={input} value={page.orientation} onChange={(e) => setPage({ ...page, orientation: e.target.value as Orientation })}>
                    <option value="portrait">{t('report.portrait')}</option>
                    <option value="landscape">{t('report.landscape')}</option>
                    <option value="reverse-landscape">{t('report.reverseLandscape')}</option>
                  </select>
                </label>
                <label className="flex flex-col gap-1 text-xs text-ink-soft">{t('report.units')}
                  <select aria-label={t('report.units')} className={input} value={unit} onChange={(e) => setUnit(e.target.value as Unit)}>
                    <option value="in">{t('report.inches')}</option><option value="mm">{t('report.millimetres')}</option><option value="pt">{t('report.points')}</option>
                  </select>
                </label>
              </div>
              <div className="grid grid-cols-2 gap-2">{len('width', t('report.paperWidth'))}{len('height', t('report.paperHeight'))}</div>
              <div className="grid grid-cols-4 gap-2">{len('top', t('report.topMargin'))}{len('bottom', t('report.bottomMargin'))}{len('left', t('report.leftMargin'))}{len('right', t('report.rightMargin'))}</div>
              <p className="text-xs text-ink-faint">{t(swapped ? 'report.sizesTurned' : 'report.sizes')}</p>
              {pageWhy && <p role="alert" className="text-xs text-danger">{pageWhy}</p>}
            </div>
          )
      )}
    </Modal>
  );
}
