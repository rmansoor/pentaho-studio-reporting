/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement } from './designerApi';
import { History } from './ops';
import { label } from './StructurePanel';
import { CORE } from './paletteModel';
import { bundleBase, cleanName, embeddedImages, freePath, imageFiles, upload, usersOf, withFile, type BundleFile } from './resources';

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const PNG = Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=='), (c) => c.charCodeAt(0));
const png = (name = 'logo.png') => new File([PNG], name, { type: 'image/png' });
const file = (path: string): BundleFile => ({ path, mimeType: path.endsWith('.properties') ? 'text/plain' : 'image/png', size: 10 });

function doc(children: DesignerElement[], resources: BundleFile[] = []): DesignerDocument {
  return {
    version: 1, path: '/home/a.prpt', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], resources,
    report: el('r', 'master-report', { children: [el('r.0', 'report-header', { children })] }),
  };
}

describe('report files (RD-10.2)', () => {
  it('names a new image under images/ and a resource bundle at the top', async () => {
    const img = await upload(png('My Logo!.png'), 'My Logo!.png');
    expect(img).toMatchObject({ path: 'images/My_Logo_.png', mimeType: 'image/png', size: PNG.length });
    expect((img as BundleFile).$embed?.data).toBe(btoa(String.fromCharCode(...PNG)));
    const props = await upload(new File(['title=Sales\n'], 'Texts_de.properties'), 'Texts_de.properties');
    expect(props).toMatchObject({ path: 'Texts_de.properties', mimeType: 'text/plain' });
    // a repository download has no type: the name gives it
    expect(await upload(new Blob([PNG]), 'logo.png')).toMatchObject({ path: 'images/logo.png', mimeType: 'image/png' });
  });

  it('refuses other files, and a replacement of another kind', async () => {
    expect(await upload(new File(['<svg/>'], 'x.svg', { type: 'image/svg+xml' }), 'x.svg')).toHaveProperty('error');
    expect(await upload(new File(['x'], 'x.html', { type: 'text/html' }), 'x.html')).toHaveProperty('error');
    expect(await upload(png(), 'logo.png', 'Texts.properties')).toHaveProperty('error');
    expect(await upload(png(), 'logo.png', 'images/photo.jpg')).toHaveProperty('error');
    expect(await upload(png('new.png'), 'new.png', 'images/logo.png')).toMatchObject({ path: 'images/logo.png' });
  });

  it('keeps names plain and free', () => {
    expect(cleanName('../../etc/passwd')).toBe('etc_passwd');
    expect(cleanName('a b.c')).toBe('a_b.c');
    expect(freePath([file('images/logo.png'), file('images/logo-2.png')], 'images/logo.png')).toBe('images/logo-3.png');
    expect(withFile([file('b.properties')], file('a.properties')).map((f) => f.path)).toEqual(['a.properties', 'b.properties']);
  });

  it('knows which elements keep a file', () => {
    const files = [file('images/logo.png'), file('Texts.properties'), file('Texts_de.properties'), file('Other.properties')];
    const d = doc([
      el('r.0.0', 'content', { name: 'Logo', attributes: { [CORE]: { value: 'images/logo.png' } } }),
      el('r.0.1', 'resource-label', { name: 'Title', attributes: { [CORE]: { 'resource-identifier': 'Texts', value: 'title' } } }),
    ], files);
    const [logo, title] = d.report.children![0].children!;
    expect(usersOf(d, files[0], files)).toEqual([label(logo)]);
    // a bundle's file can go while another file of the bundle stays
    expect(usersOf(d, files[1], files)).toEqual([]);
    expect(usersOf(d, files[1], [files[1]])).toEqual([label(title)]);
    expect(usersOf(d, files[3], files)).toEqual([]);
    expect(bundleBase('Texts_de_AT.properties')).toBe('Texts');
    expect(imageFiles(d).map((f) => f.path)).toEqual(['images/logo.png']);
  });

  it('lists images embedded in an element', () => {
    const d = doc([
      el('r.0.0', 'content', { name: 'Old', attributes: { [CORE]: { value: { $embedded: 'old.png' } } } }),
      el('r.0.1', 'content', { name: 'New', attributes: { [CORE]: { value: { $embed: { name: 'new.png', mimeType: 'image/png', data: 'x' } } } } }),
      el('r.0.2', 'content', { name: 'Linked', attributes: { [CORE]: { value: 'https://example.com/a.png' } } }),
    ]);
    const [old, fresh] = d.report.children![0].children!;
    expect(embeddedImages(d)).toEqual([
      { id: 'r.0.0', label: label(old), name: 'old.png', pending: false },
      { id: 'r.0.1', label: label(fresh), name: 'new.png', pending: true },
    ]);
  });

  it('changes the files as one undo step', () => {
    const h = new History(doc([], [file('Texts.properties')]));
    h.do({ kind: 'resources', resources: [] });
    expect(h.doc.resources).toEqual([]);
    h.undo();
    expect(h.doc.resources?.map((f) => f.path)).toEqual(['Texts.properties']);
  });
});
