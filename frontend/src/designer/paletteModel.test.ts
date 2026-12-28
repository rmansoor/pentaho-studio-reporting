/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement, DesignerMetadata, ElementTypeInfo } from './designerApi';
import { History } from './ops';
import { CORE, embeddedImage, imageUrl, insertOp, insertTarget, paletteElement, paletteOf, previewSrc } from './paletteModel';

const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});

const report = el('r', 'master-report', [
  el('r.0', 'report-header', [el('r.0.0', 'label'), el('r.0.1', 'band', [el('r.0.1.0', 'text-field')])]),
  el('r.1', 'relational-group', [el('r.1.0', 'group-header', [])]),
  el('r.2', 'page-footer', [el('r.2.0', 'legacy-chart', undefined, { readOnly: 'charts (RD-8)' })]),
  el('r.3', 'report-footer', [el('r.3.0', 'band', [el('r.3.0.0', 'label')], { readOnly: 'inside' })]),
]);

const type = (name: string, order: number, defaults: ElementTypeInfo['defaults'] = { attributes: {}, styles: { 'min-width': '100.0', 'min-height': '20.0' } }): ElementTypeInfo =>
  ({ name, label: name, hidden: false, container: name === 'band', insertable: true, paletteOrder: order, defaults });

describe('palette', () => {
  it('lists the insertable types in palette order', () => {
    const md: DesignerMetadata = { locale: 'en', elements: [type('ellipse', 8), { name: 'itemband', label: 'itemband', hidden: true, container: true }, type('label', 0)] };
    expect(paletteOf(md).map((t) => t.name)).toEqual(['label', 'ellipse']);
  });

  it('makes a new element with the defaults, the drop point and a value, sharing nothing with the metadata', () => {
    const t = type('label', 0, { attributes: { [CORE]: { value: 'Label' } }, styles: { 'min-width': '100.0', 'min-height': '20.0' } });
    const a = paletteElement(t, { x: 12.6, y: -3 });
    expect(a.id.startsWith('new:')).toBe(true);
    expect(a.styles).toEqual({ 'min-width': '100.0', 'min-height': '20.0', x: '13', y: '0' });
    expect(a.attributes[CORE].value).toBe('Label');
    a.attributes[CORE].value = 'changed';
    expect(t.defaults!.attributes[CORE].value).toBe('Label');
    const img = paletteElement(type('content', 5), undefined, 'https://example.com/a.png');
    expect(img.attributes[CORE].value).toBe('https://example.com/a.png');
    expect(img.styles.x).toBeUndefined();
    expect(paletteElement(type('band', 11)).children).toEqual([]);
  });

  it('inserts into the selected band, or the band around the selected element', () => {
    expect(insertTarget(report, 'r.0')?.id).toBe('r.0');
    expect(insertTarget(report, 'r.0.0')?.id).toBe('r.0');
    expect(insertTarget(report, 'r.0.1.0')?.id).toBe('r.0.1');
    expect(insertTarget(report, 'r.1.0')?.id).toBe('r.1.0');
  });

  it('has nowhere to insert for the report, a group, or a read-only part', () => {
    expect(insertTarget(report, 'r')).toBeNull();
    expect(insertTarget(report, 'r.1')).toBeNull();
    expect(insertTarget(report, 'r.3.0.0')).toBeNull();
    // a read-only element sits in an editable band: that band takes the new element
    expect(insertTarget(report, 'r.2.0')?.id).toBe('r.2');
  });

  it('is one undoable step that puts the element last in its band', () => {
    const doc: DesignerDocument = { version: 1, report, parameters: [], bundle: [], opaqueValues: 0, path: '/x.prpt', fileVersion: '1', lastModified: 1 };
    const h = new History(doc);
    const band = insertTarget(report, 'r.0.0')!;
    const added = paletteElement(type('ellipse', 8), { x: 5, y: 5 });
    const after = h.do(insertOp(band, added));
    expect(after.report.children![0].children!.map((c) => c.id)).toEqual(['r.0.0', 'r.0.1', added.id]);
    expect(h.dirty).toBe(true);
    expect(h.undo().report.children![0].children!.map((c) => c.id)).toEqual(['r.0.0', 'r.0.1']);
    expect(h.dirty).toBe(false);
  });
});

describe('images', () => {
  it('links only http and https addresses', () => {
    expect(imageUrl(' https://example.com/logo.png ')).toEqual({ value: 'https://example.com/logo.png' });
    for (const bad of ['file:/etc/passwd', 'jar:file:/x!/a.png', 'logo.png', 'javascript:alert(1)', 'http://']) {
      expect('error' in imageUrl(bad), bad).toBe(true);
    }
  });

  it('embeds PNG, JPEG and GIF uploads up to 5 MB, and previews them', async () => {
    const png = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10])], 'logo.png', { type: 'image/png' });
    const r = await embeddedImage(png);
    expect(r).toEqual({ value: { $embed: { name: 'logo.png', mimeType: 'image/png', data: 'iVBORw0KGgo=' } } });
    const e = el('x', 'content', undefined, { attributes: { [CORE]: { value: (r as { value: { $embed: object } }).value } } });
    expect(previewSrc(e)).toBe('data:image/png;base64,iVBORw0KGgo=');
    expect(previewSrc(el('y', 'content', undefined, { attributes: { [CORE]: { value: 'https://example.com/a.png' } } }))).toBeNull();
    expect('error' in (await embeddedImage(new File(['<svg/>'], 'a.svg', { type: 'image/svg+xml' })))).toBe(true);
    expect('error' in (await embeddedImage(new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'big.png', { type: 'image/png' })))).toBe(true);
  });
});
