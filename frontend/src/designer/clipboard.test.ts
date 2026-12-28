/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement, DesignerMetadata } from './designerApi';
import { CLIP_KIND, MAX_CLIP_CHARS, MAX_ELEMENTS, copyClip, copyable, parseClip, pasteFormatOps, pasteOps, type Clip } from './clipboard';
import { chartOf } from './charts';
import { chart as P, chartElement } from './charts.fixture';
import { History } from './ops';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const el = (id: string, type: string, children?: DesignerElement[], extra: Partial<DesignerElement> = {}): DesignerElement => ({
  id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}), ...extra,
});
const docOf = (path: string, kids: DesignerElement[], fields: string[] = []): DesignerDocument => ({
  version: 1, path, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0,
  parameters: fields.map((name) => ({ name, class: 'java.lang.String', valueType: null, mandatory: false })),
  report: el('r', 'master-report', [el('r.0', 'report-header', kids), el('r.1', 'itemband', [])]),
});
const fx = { class: 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression', properties: { formula: '=[AMOUNT] > 0' } };

function source() {
  return docOf('/a.prpt', [
    el('r.0.0', 'text-field', undefined, { name: 'amount', styles: { x: '10', y: '4', 'font-size': '14' }, attributes: { [CORE]: { field: 'AMOUNT' } }, styleExpressions: { visible: fx } }),
    el('r.0.1', 'band', [el('r.0.1.0', 'label', undefined, { attributes: { [CORE]: { value: 'Total' } } })], { styles: { x: '200' } }),
    el('r.0.2', 'content', undefined, { attributes: { [CORE]: { value: { $embedded: 'logo.png' } } } }),
    el('r.0.3', 'content', undefined, { attributes: { [CORE]: { value: { $resource: 'resources/logo.png' } } } }),
    el('r.0.4', 'legacy-chart', undefined, { readOnly: 'charts (RD-8)' }),
    el('r.0.5', 'content', undefined, { attributes: { [CORE]: { value: { $embed: { name: 'a.png', mimeType: 'image/png', data: 'iVBORw0KGgo=' } } } } }),
  ]);
}
const clipOf = (ids: string[]) => copyClip(source(), ids)!;
const allIds = (e: DesignerElement): string[] => [e.id, ...(e.children ?? []).flatMap(allIds)];

describe('copy', () => {
  it('takes the outermost selected elements in bands, with their contents', () => {
    expect(copyable(source().report, ['r.0.1', 'r.0.1.0', 'r.0', 'r']).map((e) => e.id)).toEqual(['r.0.1']);
    expect(copyClip(source(), ['r'])).toBeNull();
  });
});

describe('paste', () => {
  it('pastes new elements (new ids at every depth), keeping values, styles and expressions', () => {
    const target = docOf('/b.prpt', [], ['AMOUNT']);
    const r = pasteOps(clipOf(['r.0.0', 'r.0.1']), target, target.report.children![1]);
    expect(r.refused).toEqual([]);
    const inserted = r.ops.map((o) => (o.kind === 'insert' ? o.element : null)!);
    expect(inserted.flatMap(allIds).every((id) => id.startsWith('new:'))).toBe(true);
    expect(inserted.flatMap(allIds).some((id) => id.startsWith('r.'))).toBe(false);
    expect(inserted[0]).toMatchObject({ type: 'text-field', name: 'amount', styles: { x: '10', y: '4', 'font-size': '14' }, attributes: { [CORE]: { field: 'AMOUNT' } }, styleExpressions: { visible: fx } });
    const h = new History(target);
    h.do({ kind: 'batch', ops: r.ops });
    expect(h.doc.report.children![1].children!.map((c) => c.id)).toEqual(r.ids);
    h.undo();
    expect(h.dirty).toBe(false);
  });

  it("flags a message's fields too", () => {
    const src = docOf('/a.prpt', [el('m', 'message', undefined, { attributes: { [CORE]: { value: 'Dear $(NAME), you owe $(AMOUNT, number, #,##0)' } } })]);
    const target = docOf('/b.prpt', [], ['NAME']);
    expect(pasteOps(copyClip(src, ['m'])!, target, target.report.children![1]).missingFields).toEqual(['AMOUNT']);
  });

  it('flags fields the report doesn\'t use yet', () => {
    const r = pasteOps(clipOf(['r.0.0']), docOf('/b.prpt', []), docOf('/b.prpt', []).report.children![1]);
    expect(r.missingFields).toEqual(['AMOUNT']);
    expect(pasteOps(clipOf(['r.0.0']), docOf('/b.prpt', [], ['AMOUNT']), docOf('/b.prpt', []).report.children![1]).missingFields).toEqual([]);
  });

  it('refuses images embedded in a report, and image files of another report', () => {
    const other = docOf('/b.prpt', []);
    const r = pasteOps(clipOf(['r.0.2', 'r.0.3', 'r.0.5']), other, other.report.children![1]);
    expect(r.refused).toHaveLength(2);
    expect(r.refused[0]).toMatch(/embedded in a report/);
    expect(r.refused[1]).toMatch(/file inside the other report/);
    // an upload not yet saved carries its bytes: pasted, and checked again by the server
    expect(r.ops).toHaveLength(1);
    // in the same report the file is there
    const same = source();
    expect(pasteOps(clipOf(['r.0.3']), same, same.report.children![1]).refused).toEqual([]);
  });

  it('refuses read-only types, as on insert', () => {
    const other = docOf('/b.prpt', []);
    expect(pasteOps(clipOf(['r.0.4']), other, other.report.children![1]).refused[0]).toMatch(/can't be added on the web/);
    const sneaky: Clip = { kind: CLIP_KIND, version: 1, source: '/x', elements: [el('z', 'sub-report')] };
    expect(pasteOps(sneaky, other, other.report.children![1]).refused).toHaveLength(1);
  });

  it('pastes barcodes, sparklines and survey scales (RD-8.3)', () => {
    const other = docOf('/b.prpt', []);
    const types = ['simple-barcodes', 'bar-sparkline', 'line-sparkline', 'pie-sparkline', 'survey-scale'];
    const clip: Clip = { kind: CLIP_KIND, version: 1, source: '/x', elements: types.map((t, i) => el(`z${i}`, t, undefined, { attributes: { [CORE]: { field: 'SKU' } } })) };
    const p = pasteOps(clip, other, other.report.children![1]);
    expect(p.refused).toEqual([]);
    expect(p.ops).toHaveLength(5);
    expect(p.missingFields).toEqual(['SKU']);
  });

  it('duplicates beside the original', () => {
    const d = source();
    const r = pasteOps(clipOf(['r.0.0']), d, d.report.children![0], { x: 10, y: 10 });
    expect(r.ops[0]).toMatchObject({ kind: 'insert', parent: 'r.0', element: { styles: { x: '20', y: '14' } } });
  });
});

describe('clipboard text from outside the designer', () => {
  const text = (o: unknown) => JSON.stringify(o);
  it('is size-capped and must be report elements', () => {
    expect(parseClip('x'.repeat(MAX_CLIP_CHARS + 1))).toEqual({ error: 'The clipboard holds too much to paste' });
    expect('error' in parseClip('hello')).toBe(true);
    expect('error' in parseClip(text({ kind: 'other', version: 1, elements: [] }))).toBe(true);
    expect('error' in parseClip(text({ kind: CLIP_KIND, version: 2, elements: [el('a', 'label')] }))).toBe(true);
    expect('error' in parseClip(null)).toBe(true);
  });

  it('is rebuilt from known parts only', () => {
    const r = parseClip(text({ kind: CLIP_KIND, version: 1, source: '/a', elements: [{ ...el('a', 'label'), extra: 'x', __proto__: { p: 1 }, styles: { x: '1' } }] }));
    expect('clip' in r && r.clip.elements[0]).toEqual({ id: 'a', type: 'label', attributes: {}, styles: { x: '1' }, attributeExpressions: {}, styleExpressions: {} });
  });

  it('refuses bad shapes, sub-reports, too many or too deep elements', () => {
    const bad = [
      { type: 'Label; drop' },
      { ...el('a', 'label'), attributes: { [CORE]: { value: 5 } } },
      { ...el('a', 'label'), styleExpressions: { visible: { properties: {} } } },
      { ...el('a', 'label'), subreports: [] },
      { ...el('a', 'label'), children: 'x' },
    ];
    for (const b of bad) expect('error' in parseClip(text({ kind: CLIP_KIND, version: 1, elements: [b] })), JSON.stringify(b)).toBe(true);
    expect('error' in parseClip(text({ kind: CLIP_KIND, version: 1, elements: Array.from({ length: MAX_ELEMENTS + 1 }, (_, i) => el(`e${i}`, 'label')) }))).toBe(true);
    let deep = el('d', 'band', []);
    for (let i = 0; i < 12; i++) deep = el(`d${i}`, 'band', [deep]);
    expect('error' in parseClip(text({ kind: CLIP_KIND, version: 1, elements: [deep] }))).toBe(true);
  });

  it('round-trips what the designer copies', () => {
    const c = clipOf(['r.0.0', 'r.0.1']);
    expect(parseClip(JSON.stringify(c))).toEqual({ clip: c });
  });
});

describe('paste format', () => {
  const md: DesignerMetadata = { locale: 'en', elements: [
    { name: 'text-field', label: 'Text field', hidden: false, container: false, styles: ['font-size', 'paint', 'x', 'min-width'] },
    { name: 'label', label: 'Label', hidden: false, container: false, styles: ['font-size'] },
  ] };
  it("copies the styles each target has, never position or size, and the format string to the same type", () => {
    const src = el('s', 'text-field', undefined, { styles: { 'font-size': '14', paint: '#ff0000', x: '10', 'min-width': '100' }, attributes: { [CORE]: { 'format-string': '#,##0' } } });
    const t1 = el('t1', 'text-field', undefined, { styles: { x: '50', 'font-size': '14' } });
    const t2 = el('t2', 'label');
    expect(pasteFormatOps(src, [t1, t2], md)).toEqual([
      { kind: 'style', id: 't1', name: 'paint', value: '#ff0000' },
      { kind: 'attribute', id: 't1', ns: CORE, name: 'format-string', value: '#,##0' },
      { kind: 'style', id: 't2', name: 'font-size', value: '14' },
    ]);
  });
});

describe('charts (RD-8.2)', () => {
  const from = (props: Record<string, unknown> = {}) => {
    const c = chartElement();
    Object.assign((c.attributeExpressions[CORE].value as { properties: Record<string, unknown> }).properties, props);
    return docOf('/a.prpt', [{ ...c, id: 'r.0.0' }, el('r.0.1', 'band', [{ ...structuredClone(c), id: 'r.0.1.0' }])]);
  };
  const into = (path: string, fields: string[] = ['Sales']) => docOf(path, [], fields);
  const pasted = (src: DesignerDocument, target: DesignerDocument, id = 'r.0.0') => {
    // through the clipboard's text, as another tab or application would hand it over
    const parsed = parseClip(JSON.stringify(copyClip(src, [id])));
    if ('error' in parsed) throw new Error(parsed.error);
    const r = pasteOps(parsed.clip, target, target.report.children![1]);
    const top = r.ops.map((o) => (o.kind === 'insert' ? o.element : null)!)[0];
    return { ...r, chart: chartOf(top.type === 'band' ? top.children![0] : top)! };
  };

  it('copies a chart with its data, as a new element', () => {
    const src = from({ expressionMap: { class: 'java.util.LinkedHashMap', $map: {} } });
    const r = pasted(src, into('/b.prpt'));
    expect([r.refused, r.notes, r.missingFields]).toEqual([[], [], []]);
    expect(r.ids[0]).toMatch(/^new:/);
    expect(r.chart.primary).toEqual(chartOf(src.report.children![0].children![0])!.primary);
    expect(r.chart.chart).toEqual({ class: P('PieChartExpression'), properties: { titleText: 'Sales', showLegend: 'true' } });
  });

  it("never brings a chart's script, to another report, its own, or inside a band", () => {
    const src = from({ postProcessingScript: 'return chart;', postProcessingLanguage: 'beanshell' });
    for (const [path, id] of [['/b.prpt', 'r.0.0'], ['/a.prpt', 'r.0.0'], ['/b.prpt', 'r.0.1']]) {
      const r = pasted(src, into(path), id);
      expect(r.ops).toHaveLength(1);
      expect(JSON.stringify(r.ops)).not.toMatch(/postProcessing|return chart/);
      expect(r.notes).toEqual([expect.stringMatching(/without its script/)]);
    }
    // the chart it was copied from keeps it
    expect(JSON.stringify(src)).toContain('return chart;');
  });

  it("leaves out formulas and another report's image file, and says so", () => {
    const formulas = pasted(from({ expressionMap: { class: 'java.util.LinkedHashMap', $map: { titleText: { $expression: { class: 'x' } } } } }), into('/b.prpt'));
    expect(formulas.notes).toEqual([expect.stringMatching(/without the formulas on titleText/)]);
    expect(formulas.chart.chart.properties).not.toHaveProperty('expressionMap');
    // RD-8.4: a formula the web may set comes along; one on an image doesn't
    const F = 'org.pentaho.reporting.engine.classic.core.function.FormulaExpression';
    const kept = pasted(from({ expressionMap: { class: 'java.util.LinkedHashMap', $map: {
      titleText: { $expression: { class: F, properties: { formula: '=[Region]' } } },
      backgroundImage: { $expression: { class: F, properties: { formula: '="file:///etc/x"' } } } } } }), into('/b.prpt'));
    expect(kept.notes).toEqual([expect.stringMatching(/without the formulas on backgroundImage/)]);
    expect(kept.chart.chart.properties!.expressionMap).toEqual({ class: 'java.util.LinkedHashMap', $map: { titleText: { $expression: { class: F, properties: { formula: '=[Region]' } } } } });
    for (const image of ['resources/image0.png', 'file:///etc/x.png', { $resource: 'x' }]) {
      const r = pasted(from({ backgroundImage: image }), into('/b.prpt'));
      expect(r.notes).toEqual([expect.stringMatching(/without its background image/)]);
      expect(r.chart.chart.properties).not.toHaveProperty('backgroundImage');
    }
    // its own report has the file; a web address is checked by the server
    expect(pasted(from({ backgroundImage: 'resources/image0.png' }), into('/a.prpt')).chart.chart.properties!.backgroundImage).toBe('resources/image0.png');
    expect(pasted(from({ backgroundImage: 'https://example.com/a.png' }), into('/b.prpt')).chart.chart.properties!.backgroundImage).toBe('https://example.com/a.png');
  });

  it('names the fields the other report may not have', () => {
    expect(pasted(from(), into('/b.prpt', [])).missingFields).toEqual(['Sales']);
  });
});
