/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DesignerDocument } from './designerApi';
import { currentLocale } from '@studio/common/lib/i18n';
import { bundleBase, cleanName, isBundle, type BundleFile } from './resources';
import { propertiesTexts as t } from '../i18n/properties';

/**
 * The report's texts per language (RD-10.3, CWBA-269), as Report Designer keeps them: resource bundles in the report,
 * one .properties file a language (Inventory.properties, Inventory_de.properties). Resource labels, fields and
 * messages name a bundle (resource-identifier) and a key; the report prints the key's text in the reader's language,
 * from the language's file, or else from the bundle's default file. The next save writes the changed files
 * (BundleTexts on the server).
 */

/** A language part of a file name, or a preview's language: de, de_AT, pt_BR. */
export const LOCALE_RE = /^[a-z]{2,3}(_[A-Z]{2})?$/;
const PROPERTIES = '.properties';

/** The language of a bundle file: '' for the default file, else the part after the bundle's name (de, de_AT). */
export function localeOf(path: string): string {
  return path.slice(bundleBase(path).length, -PROPERTIES.length).replace(/^_/, '');
}

/** The report's bundles by name, each with its files: the default file first, then the languages in order. */
export function bundles(files: BundleFile[]): Map<string, BundleFile[]> {
  const out = new Map<string, BundleFile[]>();
  for (const f of files.filter(isBundle)) {
    const base = bundleBase(f.path);
    out.set(base, [...(out.get(base) ?? []), f]);
  }
  for (const [base, list] of out) out.set(base, list.sort((a, b) => localeOf(a.path).localeCompare(localeOf(b.path))));
  return new Map([...out].sort(([a], [b]) => a.localeCompare(b)));
}

/** The languages the report has texts in, for the preview. */
export function languages(files: BundleFile[]): string[] {
  return [...new Set(files.filter(isBundle).map((f) => localeOf(f.path)).filter(Boolean))].sort();
}

/** A language's name for people, in the user's language: German (de), German (Austria) (de_AT). */
export function languageName(tag: string): string {
  if (!tag) return t('texts.default');
  try {
    const name = new Intl.DisplayNames([currentLocale()], { type: 'language' }).of(tag.replace('_', '-'));
    return name && name !== tag.replace('_', '-') ? `${name} (${tag})` : tag;
  } catch {
    return tag;
  }
}

/** The keys of a bundle: the default file's in its order, then keys only a language has. */
export function keysOf(files: BundleFile[]): string[] {
  const out: string[] = [];
  for (const f of files) for (const k of Object.keys(f.texts ?? {})) if (!out.includes(k)) out.push(k);
  return out;
}

/** The text a key shows in a language: the language's own, or else what the report falls back to. */
export function textOf(files: BundleFile[], key: string, locale = ''): string | undefined {
  const own = files.find((f) => localeOf(f.path) === locale)?.texts?.[key];
  if (own !== undefined || !locale) return own;
  const lang = locale.split('_')[0];
  return (lang !== locale ? files.find((f) => localeOf(f.path) === lang)?.texts?.[key] : undefined)
    ?? files.find((f) => localeOf(f.path) === '')?.texts?.[key];
}

/** A file's entry with new texts, which the next save writes. */
function written(f: BundleFile, texts: Record<string, string>): BundleFile {
  return { path: f.path, mimeType: 'text/plain', size: f.size, texts };
}

/**
 * The files with a key's text set in one file. An empty text in a language's file removes the key there, so the
 * default text shows; the default file keeps an empty text.
 */
export function setText(files: BundleFile[], path: string, key: string, text: string): BundleFile[] {
  return files.map((f) => {
    if (f.path !== path) return f;
    const texts = { ...(f.texts ?? {}) };
    if (text === '' && localeOf(path) !== '') delete texts[key];
    else texts[key] = text;
    return written(f, texts);
  });
}

/** Why a key can't be added to a bundle, or null. */
export function keyProblem(key: string, files: BundleFile[]): string | null {
  if (!key.trim()) return t('texts.enterKey');
  // eslint-disable-next-line no-control-regex
  if (key !== key.trim() || /[\u0000-\u001f\u007f]/.test(key)) return t('texts.keySpaces');
  if (key.length > 200) return t('texts.keyMax', { max: 200 });
  if (keysOf(files).includes(key)) return t('texts.keyExists', { key });
  return null;
}

/** As the server lists them (by code point). */
const byPath = (a: BundleFile, b: BundleFile) => (a.path < b.path ? -1 : a.path > b.path ? 1 : 0);

/** The files with a new key in the bundle's default file (made when the bundle has none). */
export function addKey(all: BundleFile[], base: string, key: string, text: string): BundleFile[] {
  const path = `${base}${PROPERTIES}`;
  const next = all.some((f) => f.path === path) ? all : [...all, { path, mimeType: 'text/plain', size: -1, texts: {} }];
  return setText(next, path, key, text).sort(byPath);
}

/** The files without a key in any file of the bundle. */
export function removeKey(all: BundleFile[], base: string, key: string): BundleFile[] {
  return all.map((f) => {
    if (!isBundle(f) || bundleBase(f.path) !== base || !f.texts || !(key in f.texts)) return f;
    const texts = { ...f.texts };
    delete texts[key];
    return written(f, texts);
  });
}

/** The files with an empty file for a language, or why it can't be added. */
export function addLanguage(all: BundleFile[], base: string, locale: string): BundleFile[] | { error: string } {
  if (!LOCALE_RE.test(locale)) return { error: t('texts.languageCode') };
  const path = `${base}_${locale}${PROPERTIES}`;
  if (all.some((f) => f.path === path)) return { error: t('texts.languageExists', { language: languageName(locale) }) };
  return [...all, { path, mimeType: 'text/plain', size: -1, texts: {} }].sort(byPath);
}

/** The files with a new, empty bundle and its name, or why it can't be made. */
export function addBundle(all: BundleFile[], name: string): { files: BundleFile[]; base: string } | { error: string } {
  if (!name.trim()) return { error: t('texts.enterBundle') };
  const base = cleanName(name.trim().replace(/\.properties$/i, '')).replace(/\./g, '_');
  if (bundles(all).has(base)) return { error: t('texts.bundleExists', { name: base }) };
  return { base, files: [...all, { path: `${base}${PROPERTIES}`, mimeType: 'text/plain', size: -1, texts: {} }].sort(byPath) };
}

/** The bundles elements can name, for the key picker: from the document as edited. */
export function bundlesOf(doc: Pick<DesignerDocument, 'resources' | 'whole'>): Map<string, BundleFile[]> {
  return bundles(doc.whole?.resources ?? doc.resources ?? []);
}

const RESOURCE_TYPES = new Set(['resource-label', 'resource-message', 'resource-field']);
const CORE_NS = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

/**
 * The key picker: what a property of resource elements can be picked from. Their bundle (resource-identifier) from
 * the report's bundles; the key of a resource label (value) from the keys of its bundle, each with its default text.
 * A resource message's value is a text with $(field) and key references, so it gets no list; a resource field's key
 * comes from the data.
 */
export function keyChoices(selected: { type: string; attributes: Record<string, Record<string, unknown> | undefined> }[],
  namespace: string | undefined, name: string, all: Map<string, BundleFile[]>): { suggestions: string[]; labels: Record<string, string> } | null {
  if (namespace !== CORE_NS || !selected.length || !selected.every((e) => RESOURCE_TYPES.has(e.type))) return null;
  if (name === 'resource-identifier') {
    const names = [...all.keys()];
    return names.length ? { suggestions: names, labels: Object.fromEntries(names.map((n) => [n, t('texts.files', { count: (all.get(n) ?? []).length })])) } : null;
  }
  if (name !== 'value' || !selected.every((e) => e.type === 'resource-label')) return null;
  const ids = new Set(selected.map((e) => e.attributes[CORE_NS]?.['resource-identifier']));
  const files = ids.size === 1 ? all.get(String([...ids][0])) : undefined;
  if (!files) return null;
  const keys = keysOf(files);
  return keys.length ? { suggestions: keys, labels: Object.fromEntries(keys.map((k) => [k, textOf(files, k) ?? ''])) } : null;
}
