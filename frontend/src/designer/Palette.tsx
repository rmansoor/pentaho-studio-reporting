/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Barcode, Calendar, ChartColumn, ChartLine, ChartNoAxesColumn, ChartPie, Circle, Gauge, Hash, Image, ImagePlus, Link, MessageSquareText, Minus, Paperclip, Rows3, SeparatorVertical, Shapes, Square, Table2, TextCursorInput, Type, Upload } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { Button, Field, Modal, inputCls } from '@studio/common/components/ui';
import { CHART } from './charts';
import type { DocValue, ElementTypeInfo } from './designerApi';
import { IMAGE_TYPES, MAX_IMAGE_BYTES, PALETTE_MIME, embeddedImage, imageUrl } from './paletteModel';
import { designerTexts as t } from '../i18n/designer';

const ICONS: Record<string, ReactNode> = {
  label: <Type size={16} />,
  'text-field': <TextCursorInput size={16} />,
  'number-field': <Hash size={16} />,
  'date-field': <Calendar size={16} />,
  message: <MessageSquareText size={16} />,
  content: <Image size={16} />,
  'content-field': <ImagePlus size={16} />,
  rectangle: <Square size={16} />,
  ellipse: <Circle size={16} />,
  'horizontal-line': <Minus size={16} />,
  'vertical-line': <SeparatorVertical size={16} />,
  band: <Rows3 size={16} />,
  'legacy-chart': <ChartColumn size={16} />,
  'crosstab-report': <Table2 size={16} />,
  'simple-barcodes': <Barcode size={16} />,
  'bar-sparkline': <ChartNoAxesColumn size={16} />,
  'line-sparkline': <ChartLine size={16} />,
  'pie-sparkline': <ChartPie size={16} />,
  'survey-scale': <Gauge size={16} />,
};

const TYPE_KEY = {
  label: 'types.label', 'text-field': 'types.textField', 'number-field': 'types.numberField', 'date-field': 'types.dateField', message: 'types.message',
  content: 'types.content', 'content-field': 'types.contentField', rectangle: 'types.rectangle', ellipse: 'types.ellipse',
  'horizontal-line': 'types.horizontalLine', 'vertical-line': 'types.verticalLine', band: 'types.band', [CHART]: 'types.chart', 'crosstab-report': 'types.crosstab',
  'simple-barcodes': 'types.barcode', 'bar-sparkline': 'types.barSparkline', 'line-sparkline': 'types.lineSparkline', 'pie-sparkline': 'types.pieSparkline',
  'survey-scale': 'types.surveyScale',
} as const;

/** A known element type's name in the user's language (CWBA-54); undefined for others. */
export const typeName = (name: string): string | undefined => {
  const key = (TYPE_KEY as Record<string, (typeof TYPE_KEY)[keyof typeof TYPE_KEY]>)[name];
  return key ? t(key) : undefined;
};

/** The engine's display name, readable (English names are the type names: "text-field"). */
export const typeLabel = (type: ElementTypeInfo) => {
  const known = typeName(type.name);
  if (known) return known;
  const l = type.label.replace(/-/g, ' ');
  return l.charAt(0).toUpperCase() + l.slice(1);
};

/** The palette: click inserts into the selected band, or drag an entry onto a band to place it there. */
export function Palette({ types, onInsert }: { types: ElementTypeInfo[]; onInsert: (t: ElementTypeInfo) => void }) {
  return (
    <div role="toolbar" aria-label={t('palette.insert')} className="grid grid-cols-3 gap-1 px-2">
      {types.map((type) => (
        <button key={type.name} type="button" draggable title={type.description ? t('palette.titleWithDescription', { type: typeLabel(type), description: type.description }) : t('palette.title', { type: typeLabel(type) })}
          className="flex flex-col items-center gap-0.5 rounded-md border border-transparent px-1 py-1.5 text-xs leading-tight text-ink-soft hover:border-line hover:bg-sunken hover:text-ink"
          onClick={() => onInsert(type)}
          onDragStart={(e) => { e.dataTransfer.setData(PALETTE_MIME, type.name); e.dataTransfer.effectAllowed = 'copy'; }}>
          <span aria-hidden="true">{ICONS[type.name] ?? <Shapes size={16} />}</span>
          <span className="line-clamp-2 w-full text-center">{typeLabel(type)}</span>
        </button>
      ))}
    </div>
  );
}

/** An image's source: a web address (linked) or an uploaded file (embedded in the report). */
export function ImageDialog({ open, files = [], onCancel, onChoose }: {
  open: boolean; files?: { path: string }[]; onCancel: () => void; onChoose: (value: DocValue) => void;
}) {
  const [mode, setMode] = useState<'upload' | 'url' | 'file'>('upload');
  const [path, setPath] = useState('');
  const [url, setUrl] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const reset = () => { setUrl(''); setFile(null); setPath(''); setError(null); setBusy(false); };
  const choose = async () => {
    setBusy(true);
    // RD-10.2: an image among the report's files is named by its path
    const r = mode === 'file' ? (path ? { value: path } : { error: t('image.chooseReportImage') })
      : mode === 'url' ? imageUrl(url) : file ? await embeddedImage(file) : { error: t('image.chooseFile') };
    setBusy(false);
    if ('error' in r) return setError(r.error);
    reset();
    onChoose(r.value);
  };
  return (
    <Modal open={open} onOpenChange={(o) => { if (!o) { reset(); onCancel(); } }} title={t('image.title')} width={460}
      description={t('image.description')}
      footer={<>
        <Button variant="ghost" onClick={() => { reset(); onCancel(); }}>{t('image.cancel')}</Button>
        <Button disabled={busy} onClick={() => void choose()}>{t('image.add')}</Button>
      </>}>
      <div role="radiogroup" aria-label={t('image.source')} className="mb-3 flex gap-1">
        <Button size="sm" variant={mode === 'upload' ? undefined : 'ghost'} role="radio" aria-checked={mode === 'upload'} onClick={() => { setMode('upload'); setError(null); }}><Upload size={14} /> {t('image.embed')}</Button>
        <Button size="sm" variant={mode === 'url' ? undefined : 'ghost'} role="radio" aria-checked={mode === 'url'} onClick={() => { setMode('url'); setError(null); }}><Link size={14} /> {t('image.link')}</Button>
        {files.length > 0 && <Button size="sm" variant={mode === 'file' ? undefined : 'ghost'} role="radio" aria-checked={mode === 'file'} onClick={() => { setMode('file'); setError(null); }}><Paperclip size={14} /> {t('image.reportFile')}</Button>}
      </div>
      {mode === 'file' ? (
        <Field label={t('image.reportFileLabel')} hint={t('image.reportFileHint')}>
          <select aria-label={t('image.reportFileLabel')} className={inputCls} value={path} onChange={(e) => { setPath(e.target.value); setError(null); }}>
            <option value="">{t('image.choose')}</option>
            {files.map((f) => <option key={f.path} value={f.path}>{f.path}</option>)}
          </select>
        </Field>
      ) : mode === 'upload' ? (
        <Field label={t('image.imageFile')} hint={t('image.imageFileHint', { mb: MAX_IMAGE_BYTES / (1024 * 1024) })}>
          <input type="file" accept={IMAGE_TYPES.join(',')} className="block w-full text-sm" onChange={(e) => { setFile(e.target.files?.[0] ?? null); setError(null); }} />
        </Field>
      ) : (
        <Field label={t('image.webAddress')} hint={t('image.webAddressHint')}>
          <input className={inputCls} placeholder="https://" value={url} onChange={(e) => { setUrl(e.target.value); setError(null); }}
            onKeyDown={(e) => { if (e.key === 'Enter') void choose(); }} />
        </Field>
      )}
      {error && <div role="alert" className="text-sm text-danger">{error}</div>}
    </Modal>
  );
}
