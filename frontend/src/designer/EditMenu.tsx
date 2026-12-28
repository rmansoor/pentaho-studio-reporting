/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ClipboardPaste, Copy, CopyPlus, Paintbrush, Pencil, Scissors, Trash2 } from 'lucide-react';
import { useEffect, useRef } from 'react';
import { Button, Menu, toast } from '@studio/common/components/ui';
import { copyClip, copyable, parseClip, pasteFormatOps, pasteOps, recalled, remember, type Clip } from './clipboard';
import type { DesignerDocument, DesignerElement, DesignerMetadata } from './designerApi';
import { insertTarget } from './paletteModel';
import { find } from './subreports';
import type { Op, Edited } from './ops';
import { designerTexts as t } from '../i18n/designer';

const mod = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl+';

/**
 * Copy, cut, paste, duplicate, paste format and delete (RD-1.7, CWBA-236): the actions, their keys (and the browser's
 * copy, cut and paste, which reach the system clipboard), and an Edit menu.
 */
export function useClipboard({ doc, selection, setSelection, edit, md, duplicateOffset }: {
  doc: DesignerDocument;
  selection: string[];
  setSelection: (ids: string[]) => void;
  edit: (op: Op) => Edited;
  md?: DesignerMetadata;
  duplicateOffset: number;
}) {
  const parentOf = (id: string): DesignerElement | null => {
    const walk = (e: DesignerElement): DesignerElement | null => {
      for (const c of e.children ?? []) {
        if (c.id === id) return e;
        const f = walk(c);
        if (f) return f;
      }
      return null;
    };
    return walk(doc.report);
  };

  const copy = (): Clip | null => {
    const c = copyClip(doc, selection);
    if (!c) toast(t('edit.selectToCopy'), 'error');
    else remember(c);
    return c;
  };
  const remove = (els: DesignerElement[]) => {
    if (!els.length) return false;
    const back = parentOf(els[0].id)?.id ?? 'r';
    if (edit({ kind: 'batch', ops: els.map((e) => ({ kind: 'delete', id: e.id })) }) !== false) setSelection([back]);
    return true;
  };
  const cut = () => {
    const c = copy();
    if (c) remove(c.elements);
  };
  const pasteClip = (clip: Clip, band: DesignerElement, offset?: { x: number; y: number }) => {
    const r = pasteOps(clip, doc, band, offset);
    if (r.refused.length) toast(t('edit.notPasted', { reasons: r.refused.join('; ') }), 'error');
    if (!r.ops.length) return;
    if (edit({ kind: 'batch', ops: r.ops }) === false) return;
    if (r.notes.length) toast(`${r.notes.join('. ')}.`);
    setSelection(r.ids);
    if (r.missingFields.length) {
      toast(t('edit.missingFields', { count: r.missingFields.length, fields: r.missingFields.join(', ') }), 'error');
    }
  };
  const paste = (text?: string | null) => {
    const parsed = parseClip(text ?? recalled());
    if ('error' in parsed) return toast(parsed.error, 'error');
    const band = insertTarget(doc.report, selection[selection.length - 1] ?? 'r');
    if (!band) return toast(t('edit.selectBandToPaste'), 'error');
    pasteClip(parsed.clip, band);
  };
  const duplicate = () => {
    const els = copyable(doc.report, selection);
    if (!els.length) return toast(t('edit.selectToDuplicate'), 'error');
    // each next to itself, in its own band, as one undo step
    const ops: Op[] = [];
    const ids: string[] = [];
    const refused: string[] = [];
    const byParent = new Map<DesignerElement, DesignerElement[]>();
    for (const e of els) {
      const p = parentOf(e.id)!;
      byParent.set(p, [...(byParent.get(p) ?? []), e]);
    }
    for (const [band, list] of byParent) {
      const r = pasteOps({ kind: 'pentaho-report-elements', version: 1, source: doc.path, elements: list }, doc, band, { x: duplicateOffset, y: duplicateOffset });
      ops.push(...r.ops);
      ids.push(...r.ids);
      refused.push(...r.refused);
    }
    if (refused.length) toast(t('edit.notDuplicated', { reasons: refused.join('; ') }), 'error');
    if (ops.length && edit({ kind: 'batch', ops }) !== false) setSelection(ids);
  };
  const pasteFormat = (text?: string | null) => {
    const parsed = parseClip(text ?? recalled());
    if ('error' in parsed) return toast(parsed.error, 'error');
    const targets = copyable(doc.report, selection);
    if (!targets.length) return toast(t('edit.selectToFormat'), 'error');
    const ops = pasteFormatOps(parsed.clip.elements[0], targets, md);
    if (ops.length) edit({ kind: 'batch', ops });
  };
  const del = () => {
    // RD-9.1: crosstabs are below a band's elements
    const crosstabs = selection.filter((id) => find(doc.report, id)?.crosstab);
    if (crosstabs.length) {
      const ids = [...crosstabs, ...copyable(doc.report, selection).map((e) => e.id)];
      if (edit({ kind: 'batch', ops: ids.map((id) => ({ kind: 'delete' as const, id })) }) !== false) setSelection([doc.report.id]);
      return;
    }
    if (!remove(copyable(doc.report, selection))) toast(t('edit.selectToDelete'), 'error');
  };

  // keys and the browser's clipboard events, while the canvas (not a field or a dialog) has the focus
  const formatNext = useRef(false);
  const live = useRef({ copy, cut, paste, pasteFormat, duplicate, del });
  live.current = { copy, cut, paste, pasteFormat, duplicate, del };
  useEffect(() => {
    const busy = (t: EventTarget | null) => {
      const el = t as HTMLElement | null;
      return !!el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable || !!el.closest?.('[role=dialog],[role=menu]'));
    };
    const onCopy = (e: ClipboardEvent) => {
      if (busy(e.target)) return;
      const c = e.type === 'cut' ? (live.current.cut(), recalled()) : (live.current.copy() && recalled());
      if (c && e.clipboardData) {
        e.clipboardData.setData('text/plain', c);
        e.preventDefault();
      }
    };
    const onPaste = (e: ClipboardEvent) => {
      if (busy(e.target)) return;
      e.preventDefault();
      const text = e.clipboardData?.getData('text/plain') || null;
      if (formatNext.current) {
        formatNext.current = false;
        live.current.pasteFormat(text);
      } else live.current.paste(text);
    };
    const onKey = (e: KeyboardEvent) => {
      if (busy(e.target)) return;
      const k = e.key.toLowerCase();
      if ((e.ctrlKey || e.metaKey) && k === 'd') {
        e.preventDefault();
        live.current.duplicate();
      } else if ((e.ctrlKey || e.metaKey) && e.shiftKey && k === 'v') {
        formatNext.current = true; // the paste event that follows carries the system clipboard
      } else if ((e.key === 'Delete' || e.key === 'Backspace') && !e.ctrlKey && !e.metaKey) {
        e.preventDefault();
        live.current.del();
      }
    };
    document.addEventListener('copy', onCopy);
    document.addEventListener('cut', onCopy);
    document.addEventListener('paste', onPaste);
    window.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('copy', onCopy);
      document.removeEventListener('cut', onCopy);
      document.removeEventListener('paste', onPaste);
      window.removeEventListener('keydown', onKey);
    };
  }, []);
  return { copy, cut, paste, duplicate, pasteFormat, del };
}

export function EditMenu({ actions, has }: { actions: ReturnType<typeof useClipboard>; has: boolean }) {
  return (
    <Menu trigger={<Button size="sm" variant="ghost" aria-label={t('edit.menu')}><Pencil size={15} /> {t('edit.menu')}</Button>} items={[
      { label: t('edit.cut'), icon: <Scissors size={14} />, hint: `${mod}X`, disabled: !has, onSelect: actions.cut },
      { label: t('edit.copy'), icon: <Copy size={14} />, hint: `${mod}C`, disabled: !has, onSelect: () => { const c = actions.copy(); if (c) void navigator.clipboard?.writeText(JSON.stringify(c)).catch(() => undefined); } },
      { label: t('edit.paste'), icon: <ClipboardPaste size={14} />, hint: `${mod}V`, onSelect: () => actions.paste() },
      { label: t('edit.duplicate'), icon: <CopyPlus size={14} />, hint: `${mod}D`, disabled: !has, onSelect: actions.duplicate },
      { label: t('edit.pasteFormat'), icon: <Paintbrush size={14} />, hint: `${mod}⇧V`, disabled: !has, onSelect: () => actions.pasteFormat() },
      { separator: true },
      { label: t('edit.delete'), icon: <Trash2 size={14} />, hint: 'Del', disabled: !has, onSelect: actions.del, danger: true },
    ]} />
  );
}
