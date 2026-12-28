/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { bands, designerUrl, isDesignerUrl, openFromUrl, points, type DesignerElement } from './designerApi';

const el = (type: string, children: DesignerElement[] = [], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id: type, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children, ...extra,
});

describe('web Report Designer shell (RD-0.4)', () => {
  it('opens several reports from the address, only .prpt files, one in front', () => {
    const url = designerUrl(['/public/a.prpt', '/public/b.prpt'], '/public/b.prpt');
    const search = url.slice(url.indexOf('?'));
    expect(isDesignerUrl(search)).toBe(true);
    expect(openFromUrl(search)).toEqual({ paths: ['/public/a.prpt', '/public/b.prpt'], active: '/public/b.prpt' });
    expect(openFromUrl('?type=designer&path=/x.xtable&path=relative.prpt&path=/ok.prpt&path=/ok.prpt')).toEqual({ paths: ['/ok.prpt'], active: '/ok.prpt' });
    expect(openFromUrl('?type=designer&path=/a.prpt&active=/other.prpt').active).toBe('/a.prpt');
    expect(isDesignerUrl('?type=report')).toBe(false);
  });

  it('lists the bands in layout order, groups opened up', () => {
    const report = el('master-report', [
      el('page-header'),
      el('report-header'),
      el('relational-group', [el('group-header'), el('group-data-body', [el('details-header'), el('itemband'), el('no-data-band')]), el('group-footer')], { fields: ['CUSTOMERNUMBER'] }),
      el('report-footer'),
      el('page-footer'),
      el('watermark'),
    ]);
    expect(bands(report).map((b) => b.label)).toEqual(['Page Header', 'Report Header', 'Group Header', 'Details Header', 'Details', 'No Data', 'Group Footer', 'Report Footer', 'Page Footer', 'Watermark']);
    expect(bands(report).find((b) => b.label === 'Group Header')?.group).toBe('CUSTOMERNUMBER');
  });

  it('reads point values', () => {
    expect(points('12.5')).toBe(12.5);
    expect(points({ $opaque: 'x' })).toBeNull();
    expect(points(undefined)).toBeNull();
  });
});
