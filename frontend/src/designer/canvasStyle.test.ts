/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerElement } from './designerApi';
import { CORE, WIZARD, chartLabel, cssFor, designText, fieldLabels, fieldOf, fontFamily, inherit, modelLabels, mqlModels, pageWidth } from './canvasStyle';

const el = (type: string, styles: Record<string, string> = {}, core: Record<string, string> = {}): DesignerElement => ({
  id: 'x', type, attributes: { [CORE]: core }, styles, attributeExpressions: {}, styleExpressions: {},
});

describe('band canvas styles (RD-1.2)', () => {
  it('draws own styles over inherited ones, at the zoom', () => {
    const report = el('master-report', { font: 'Serif', 'font-size': '12', paint: '#333333' });
    const band = el('itemband', { 'font-bold': 'true' });
    const inherited = inherit(inherit({}, report), band);
    const css = cssFor(el('label', { 'font-size': '20', alignment: 'right', 'background-color': '#ffeeee' }), inherited, 2);
    expect(css.fontSize).toBe('40px');
    expect(css.fontWeight).toBe(700);
    expect(css.fontFamily).toBe(fontFamily('Serif'));
    expect(css.color).toBe('#333333');
    expect(css.textAlign).toBe('right');
    expect(css.backgroundColor).toBe('#ffeeee');
  });

  it('CWBA-824: with no font set anywhere, draws the font the report prints in (the engine default, Serif 10 pt)', () => {
    const css = cssFor(el('label', {}), {}, 1);
    expect(css.fontFamily).toBe(fontFamily('Serif'));
    expect(css.fontSize).toBe('10px');
    const own = cssFor(el('label', { font: 'SansSerif' }), {}, 1);
    expect(own.fontFamily).toBe(fontFamily('SansSerif'));
  });

  it('draws borders and dims hidden elements', () => {
    const css = cssFor(el('rectangle', { 'border-top-width': '2', 'border-top-color': '#ff0000', 'border-top-style': 'dashed', visible: 'false' }), {}, 1);
    expect(css.borderTop).toBe('2px dashed #ff0000');
    expect(css.opacity).toBe(0.35);
  });

  it('shows design-time text, never data', () => {
    expect(designText(el('label', {}, { value: 'Invoice' }))).toBe('Invoice');
    expect(designText(el('number-field', {}, { field: 'PRICEEACH' }))).toBe('PRICEEACH');
    expect(designText(el('text-field'))).toBe('(no field)');
    expect(designText(el('message', {}, { value: '$(page) of $(totalPages)' }))).toBe('$(page) of $(totalPages)');
    expect(designText(el('content'))).toBe('image');
  });

  it('CWBA-1413: a heading that follows the model shows the field\'s name in the reader\'s language, as the report does', () => {
    const heading = (wizard: Record<string, string>) => ({ ...el('label', {}, { value: 'Lab Category' }), attributes: { [CORE]: { value: 'Lab Category' }, [WIZARD]: wizard } });
    const names = new Map([['LC_CATEGORY', 'Laborbereich']]);
    expect(designText(heading({ 'label-for': 'LC_CATEGORY', 'allow-metadata-attributes': 'true' }), names)).toBe('Laborbereich');
    // stored text: without the metadata attributes, a field the model doesn't name, or no names yet
    expect(designText(heading({ 'label-for': 'LC_CATEGORY' }), names)).toBe('Lab Category');
    expect(designText(heading({ 'label-for': 'LC_OTHER', 'allow-metadata-attributes': 'true' }), names)).toBe('Lab Category');
    expect(designText(heading({ 'label-for': 'LC_CATEGORY', 'allow-metadata-attributes': 'true' }))).toBe('Lab Category');
    expect(designText(el('label', {}, { value: 'Lab Category' }), names)).toBe('Lab Category');
  });

  it('CWBA-454: a field shows its name from the field list, else its id', () => {
    const id = 'LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM';
    const names = fieldLabels([
      { name: id, type: 'java.math.BigDecimal', source: 'table', label: 'Total Charges' },
      { name: 'REGION', type: 'java.lang.String', source: 'table', label: 'REGION' },
      { name: 'CITY', type: 'java.lang.String', source: 'table' },
    ]);
    expect(designText(el('number-field', {}, { field: id }), names)).toBe('Total Charges');
    expect(designText(el('text-field', {}, { field: 'REGION' }), names)).toBe('REGION');
    expect(designText(el('text-field', {}, { field: 'CITY' }), names)).toBe('CITY');
    expect(designText(el('number-field', {}, { field: id }))).toBe(id);
    // a label shows its own text, not a field's name
    expect(designText(el('label', {}, { value: id }), names)).toBe(id);
    // CWBA-785 R2: a message names the fields it shows; other references stay as written
    expect(designText(el('message', {}, { value: `Total: $(${id})` }), names)).toBe('Total: $(Total Charges)');
    expect(designText(el('message', {}, { value: '$(page) of $(totalPages)' }), names)).toBe('$(page) of $(totalPages)');
    expect(fieldOf(el('number-field', {}, { field: id }))).toBe(id);
    expect(fieldOf(el('label', {}, { value: id }))).toBeUndefined();
  });

  it('reads the printable width from the page definition', () => {
    const r = el('master-report');
    expect(pageWidth(r)).toBe(468);
    r.attributes[CORE]['page-definition'] = { $page: { pages: [{ imageableWidth: 770 }] } };
    expect(pageWidth(r)).toBe(770);
  });

  it('names a chart by its type (RD-8.1)', () => {
    const chart = (cls: string) => ({ ...el('legacy-chart'), attributeExpressions: { [CORE]: { value: { class: `org.pentaho.plugin.jfreereport.reportcharts.${cls}` } } } });
    expect(designText(chart('PieChartExpression'))).toBe('Pie chart');
    expect(['XYAreaLineChartExpression', 'BarLineChartExpression', 'WaterfallChartExpressions', 'ExtendedXYLineChartExpression'].map((c) => chartLabel(chart(c))))
      .toEqual(['XY Area Line chart', 'Bar Line chart', 'Waterfall chart', 'Extended XY Line chart']);
    expect(designText(el('legacy-chart'))).toBe('chart');
  });

  it('names barcodes, sparklines and survey scales, and where their value comes from (RD-8.3)', () => {
    expect(designText(el('simple-barcodes'))).toBe('barcode');
    expect(designText(el('simple-barcodes', {}, { field: 'SKU', value: '123' }))).toBe('barcode: SKU');
    expect(designText(el('simple-barcodes', {}, { value: '123' }))).toBe('barcode: 123');
    expect(designText(el('pie-sparkline', {}, { field: 'SHARE' }))).toBe('pie sparkline: SHARE');
    expect(designText({ ...el('survey-scale', {}, { field: 'A' }), attributeExpressions: { [CORE]: { value: { class: 'x.FormulaExpression' } } } })).toBe('survey scale: formula');
  });
});

describe('field names from Metadata models (CWBA-785 R2)', () => {
  const src = (mql: Record<string, unknown>) => ({ id: 's', class: 'x', label: 'Metadata', queries: [], editable: true, mql: { domain: 'steel-wheels/metadata.xmi', texts: {}, builder: {}, scripts: {}, globalScript: null, ...mql } }) as never;
  it('finds the models from the builder form and from the MQL itself', () => {
    expect(mqlModels([src({ builder: { q: { domain: 'steel-wheels/metadata.xmi', model: 'BV_INVENTORY', columns: [], filters: [], sorts: [] } } })]))
      .toEqual([{ domain: 'steel-wheels/metadata.xmi', model: 'BV_INVENTORY' }]);
    const mql = '<mql><domain_type>relational</domain_type><domain_id>steel-wheels/metadata.xmi</domain_id><model_id>BV_ORDERS</model_id></mql>';
    expect(mqlModels([src({ texts: { q: mql } }), src({ texts: { q: mql } })])).toEqual([{ domain: 'steel-wheels/metadata.xmi', model: 'BV_ORDERS' }]);
    expect(mqlModels([{ id: 's', class: 'sql', label: 'SQL', queries: [], editable: true } as never])).toEqual([]);
    expect(mqlModels(undefined)).toEqual([]);
  });
  it('names columns by their model names', () => {
    const model = { categories: [{ id: 'c', name: 'Products', columns: [{ id: 'BC_PRODUCTS_PRODUCTNAME', name: 'Product Name' }, { id: 'SAME', name: 'SAME' }] }] } as never;
    const names = modelLabels([model, undefined]);
    expect([...names]).toEqual([['BC_PRODUCTS_PRODUCTNAME', 'Product Name']]);
    expect(designText(el('text-field', {}, { field: 'BC_PRODUCTS_PRODUCTNAME' }), names)).toBe('Product Name');
  });
});
