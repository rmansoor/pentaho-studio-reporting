/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument, DesignerElement, DocValue } from './designerApi';
import { CORE, IMAGE_TYPES, MAX_IMAGE_BYTES } from './paletteModel';
import { label } from './StructurePanel';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * The report's own files (RD-10.2, CWBA-268): images that elements name by their path, and resource bundles
 * (.properties) that resource labels read. They are saved inside the report and carried over by every save, as Report
 * Designer keeps them. A new or replaced file travels with the next save as an upload ($embed); a file left out of
 * the list is deleted by it. The server checks them again (BundleResources).
 */
export interface BundleFile {
  path: string;
  mimeType: string;
  /** Bytes; -1 when unknown. */
  size: number;
  /** A new file, or new bytes for this path, sent with the next save. */
  $embed?: { name: string; mimeType: string; data: string };
  /** RD-10.3: a resource bundle's keys and texts, in the file's order; changed ones are written by the next save. */
  texts?: Record<string, string>;
  /** RD-10.1: a style file's rules (styles.ts); changed ones are written by the next save. */
  rules?: import('./styles').StyleRule[];
}

export const IMAGES = 'images/';
export const MAX_FILES = 100;
export const MAX_PROPERTIES_BYTES = 1024 * 1024;
const PROPERTIES = '.properties';
/** RD-10.1: a style file, as Report Designer saves one. */
export const STYLE_FILE = '.prptstyle';
const IMAGE_EXT: Record<string, string> = { 'image/png': '.png', 'image/jpeg': '.jpg', 'image/gif': '.gif' };

export const isImage = (f: Pick<BundleFile, 'path'>) => /\.(png|jpe?g|gif)$/i.test(f.path);
export const isBundle = (f: Pick<BundleFile, 'path'>) => f.path.endsWith(PROPERTIES);
export const isStyleFile = (f: Pick<BundleFile, 'path'>) => f.path.endsWith(STYLE_FILE);
export const fileName = (path: string) => path.substring(path.lastIndexOf('/') + 1);

/** A resource bundle's name as resource labels give it: the file name without locale and extension. */
export function bundleBase(path: string): string {
  return path.slice(0, -PROPERTIES.length).replace(/_[a-z]{2,3}(_[A-Z]{2})?(_[A-Za-z0-9]+)?$/, '');
}

/** A name the server accepts: letters, digits, '.', '_' and '-', starting with a letter or digit. */
export function cleanName(name: string): string {
  const n = name.replace(/[^A-Za-z0-9_.-]/g, '_').replace(/\.{2,}/g, '.').replace(/^[^A-Za-z0-9]+/, '');
  return (n || 'file').slice(0, 100);
}

export function sizeText(bytes: number): string {
  if (bytes < 0) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

async function base64(blob: Blob): Promise<string> {
  const bytes = new Uint8Array(await blob.arrayBuffer());
  let bin = '';
  for (let i = 0; i < bytes.length; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(bin);
}

/** The type of an image by its name, for files whose type the browser doesn't give (a repository download). */
export function imageType(name: string, type: string): string {
  if (IMAGE_TYPES.includes(type)) return type;
  const ext = name.toLowerCase().match(/\.(png|jpe?g|gif)$/)?.[1];
  return ext === 'png' ? 'image/png' : ext === 'gif' ? 'image/gif' : ext ? 'image/jpeg' : type;
}

/**
 * A file chosen to add (no {@code path}) or to replace the file at {@code path}, as the list entry the save sends,
 * or why it can't be.
 */
export async function upload(file: Blob, name: string, path?: string): Promise<BundleFile | { error: string }> {
  const bundle = name.toLowerCase().endsWith(PROPERTIES);
  const style = name.toLowerCase().endsWith(STYLE_FILE);
  if (style || (path && isStyleFile({ path }))) {
    if (!style || (path && !isStyleFile({ path }))) return { error: t('files.styleReplace') };
    if (file.size > MAX_PROPERTIES_BYTES) return { error: t('files.tooLarge', { size: `${MAX_PROPERTIES_BYTES / 1024} KB` }) };
    return { path: path ?? cleanName(name), mimeType: 'text/xml', size: file.size, $embed: { name, mimeType: 'text/xml', data: await base64(file) } };
  }
  const type = bundle ? 'text/plain' : imageType(name, file.type);
  if (!bundle && !IMAGE_TYPES.includes(type)) return { error: t('files.chooseKind') };
  if (path && isBundle({ path }) !== bundle) return { error: t(bundle ? 'files.imageWithImage' : 'files.bundleWithBundle') };
  if (path && !bundle && !path.toLowerCase().endsWith(IMAGE_EXT[type]) && !(type === 'image/jpeg' && /\.jpe?g$/i.test(path))) {
    return { error: t('files.sameType', { name: fileName(path) }) };
  }
  const max = bundle ? MAX_PROPERTIES_BYTES : MAX_IMAGE_BYTES;
  if (file.size > max) return { error: t('files.tooLarge', { size: max >= 1024 * 1024 ? `${max / (1024 * 1024)} MB` : `${max / 1024} KB` }) };
  let target = path;
  if (!target) {
    const clean = cleanName(name);
    target = bundle ? clean : IMAGES + (/\.(png|jpe?g|gif)$/i.test(clean) ? clean : clean + IMAGE_EXT[type]);
  }
  return { path: target, mimeType: type, size: file.size, $embed: { name, mimeType: type, data: await base64(file) } };
}

/** The list with a file added, or the file at its path replaced. */
export function withFile(files: BundleFile[], f: BundleFile): BundleFile[] {
  const i = files.findIndex((x) => x.path === f.path);
  return i < 0 ? [...files, f].sort((a, b) => a.path.localeCompare(b.path)) : files.map((x, j) => (j === i ? f : x));
}

/** A path for a new file that isn't taken: logo.png, then logo-2.png... */
export function freePath(files: BundleFile[], path: string): string {
  if (!files.some((f) => f.path === path)) return path;
  const dot = path.lastIndexOf('.');
  const [stem, ext] = dot > path.lastIndexOf('/') ? [path.slice(0, dot), path.slice(dot)] : [path, ''];
  for (let n = 2; ; n++) if (!files.some((f) => f.path === `${stem}-${n}${ext}`)) return `${stem}-${n}${ext}`;
}

function walk(e: DesignerElement, visit: (e: DesignerElement) => void) {
  visit(e);
  for (const c of e.children ?? []) walk(c, visit);
}

/**
 * The elements that keep a file from being deleted: those naming its path, and for the last file of a resource
 * bundle, those reading the bundle.
 */
export function usersOf(doc: DesignerDocument, file: BundleFile, files: BundleFile[]): string[] {
  const base = isBundle(file) ? bundleBase(file.path) : null;
  const lastOfBundle = base !== null && !files.some((f) => f !== file && isBundle(f) && bundleBase(f.path) === base);
  const out: string[] = [];
  const whole = doc.whole ?? doc;
  if (isStyleFile(file) && whole.stylesheet?.reference === file.path) out.push(t('files.stylesheet'));
  walk(whole.report, (e) => {
    const hit = Object.entries(e.attributes ?? {}).some(([, attrs]) => Object.entries(attrs ?? {}).some(([name, v]) => {
      if (v === file.path) return true;
      if (typeof v === 'object' && v && '$resource' in v && (v as { $resource: unknown }).$resource === file.path) return true;
      return lastOfBundle && name === 'resource-identifier' && v === base;
    }));
    if (hit) out.push(label(e));
  });
  return out;
}

/** Images embedded in one element each: they belong to the element and are replaced there. */
export function embeddedImages(doc: DesignerDocument): { id: string; label: string; name: string; pending: boolean }[] {
  const out: { id: string; label: string; name: string; pending: boolean }[] = [];
  walk(doc.report, (e) => {
    const v = e.attributes?.[CORE]?.value as DocValue | undefined;
    if (typeof v !== 'object' || !v) return;
    if ('$embedded' in v) out.push({ id: e.id, label: label(e), name: String((v as { $embedded: unknown }).$embedded) || 'image', pending: false });
    else if ('$embed' in v) out.push({ id: e.id, label: label(e), name: String((v as { $embed: { name?: string } }).$embed.name ?? 'image'), pending: true });
  });
  return out;
}

/** The images among the report's files, for an image element to show. */
export const imageFiles = (doc: DesignerDocument) => (doc.whole?.resources ?? doc.resources ?? []).filter(isImage);
