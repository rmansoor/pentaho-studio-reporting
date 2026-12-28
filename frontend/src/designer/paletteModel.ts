/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { CROSSTAB } from './crosstab';
import type { DesignerElement, DesignerMetadata, DocValue, ElementTypeInfo } from './designerApi';
import { CONTAINERS, lockedBy, newElement, type Op } from './ops';
import { designerTexts as tx } from '../i18n/designer';

/**
 * The palette (RD-1.3, CWBA-232): the element types the engine's metadata marks insertable, each with Report
 * Designer's insert defaults (100 x 20 pt, then the type's own design-time defaults), computed on the server from the
 * engine so the web and the desktop designer insert the same element.
 */

export const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
/** What a palette drag carries (the type's name). */
export const PALETTE_MIME = 'application/x-pentaho-palette';
/** The largest image the designer embeds (ImageValues.MAX_BYTES on the server). */
export const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
export const IMAGE_TYPES = ['image/png', 'image/jpeg', 'image/gif'];

export function paletteOf(md: DesignerMetadata): ElementTypeInfo[] {
  const types = md.elements.filter((e) => e.insertable && e.defaults).sort((a, b) => (a.paletteOrder ?? 0) - (b.paletteOrder ?? 0));
  // RD-9.1: a crosstab goes below a band's elements, not among them, so it has no defaults of its own
  return md.aggregations ? [...types, { name: CROSSTAB, label: 'crosstab', description: tx('types.crosstabDescription'), hidden: false, container: false }] : types;
}

/** A new element of a palette type with its defaults, at a position in its band (points), with an optional value. */
export function paletteElement(t: ElementTypeInfo, at?: { x: number; y: number }, value?: DocValue): DesignerElement {
  const attributes = structuredClone(t.defaults?.attributes ?? {});
  if (value !== undefined) (attributes[CORE] ??= {}).value = value;
  const styles: Record<string, DocValue> = { ...(t.defaults?.styles ?? {}) };
  if (at) {
    styles.x = String(Math.max(0, Math.round(at.x)));
    styles.y = String(Math.max(0, Math.round(at.y)));
  }
  return newElement(t.name, { attributes, styles });
}

/**
 * Where a click on the palette inserts: the selected band, or the band the selected element is in (Report Designer
 * inserts into the selected band). Null when nothing selected can take elements.
 */
export function insertTarget(report: DesignerElement, selected: string): DesignerElement | null {
  const path = pathTo(report, selected);
  for (let i = path.length - 1; i >= 0; i--) {
    const e = path[i];
    if (CONTAINERS.has(e.type)) return lockedBy(report, e.id) ? null : e;
  }
  return null;
}

function pathTo(root: DesignerElement, id: string): DesignerElement[] {
  if (root.id === id) return [root];
  for (const c of [...(root.children ?? []), ...(root.subreports ?? [])]) {
    const p = pathTo(c, id);
    if (p.length) return [root, ...p];
  }
  return [];
}

/** The insert operation: the element goes last in its band, so it is drawn on top. */
export function insertOp(band: DesignerElement, el: DesignerElement): Op {
  return { kind: 'insert', parent: band.id, index: band.children?.length ?? 0, element: el };
}

/** Image types the designer asks for a source first (a picture needs one to show anything). */
export const needsImage = (type: string) => type === 'content';

/** A web address for an image, or why it can't be one (the server checks again). */
export function imageUrl(text: string): { value: string } | { error: string } {
  const t = text.trim();
  try {
    const u = new URL(t);
    if ((u.protocol === 'http:' || u.protocol === 'https:') && u.hostname) return { value: t };
  } catch {
    /* not an address */
  }
  return { error: tx('image.badAddress') };
}

/** An uploaded image as the value the server embeds in the report, or why it can't be embedded. */
export async function embeddedImage(file: File): Promise<{ value: DocValue } | { error: string }> {
  if (!IMAGE_TYPES.includes(file.type)) return { error: tx('image.badType') };
  if (file.size > MAX_IMAGE_BYTES) return { error: tx('image.tooLarge', { mb: MAX_IMAGE_BYTES / (1024 * 1024) }) };
  const bytes = new Uint8Array(await file.arrayBuffer());
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return { value: { $embed: { name: file.name, mimeType: file.type, data: btoa(bin) } } };
}

/** An image element's picture, when the browser can show it without fetching anything: an upload not yet saved. */
export function previewSrc(el: DesignerElement): string | null {
  const v = el.attributes[CORE]?.value;
  if (typeof v !== 'object' || !v || !('$embed' in v)) return null;
  const e = v.$embed as { mimeType?: string; data?: string };
  return e.mimeType && e.data && IMAGE_TYPES.includes(e.mimeType) ? `data:${e.mimeType};base64,${e.data}` : null;
}
