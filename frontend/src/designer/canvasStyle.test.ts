import { describe, expect, it } from 'vitest';
import type { DesignerElement } from './designerApi';
import { CORE, chartLabel, cssFor, designText, fieldLabels, fieldOf, fontFamily, inherit, pageWidth } from './canvasStyle';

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
    // labels and messages show their own text, not a field's name
    expect(designText(el('label', {}, { value: id }), names)).toBe(id);
    expect(designText(el('message', {}, { value: `$(${id})` }), names)).toBe(`$(${id})`);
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
