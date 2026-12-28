/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DesignerDocument, DesignerElement, DesignerMetadata } from './designerApi';
import { History } from './ops';
import { editorFor, hexOf, inherited, linkReason, parse, rows, setOps, shared, showLength, type Row } from './properties';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const HTML = 'http://reporting.pentaho.org/namespaces/engine/attributes/html';
const el = (id: string, type: string, styles: Record<string, string> = {}, children?: DesignerElement[]): DesignerElement => ({ id, type, attributes: {}, styles, attributeExpressions: {}, styleExpressions: {}, ...(children ? { children } : {}) });

const md: DesignerMetadata = {
  locale: 'en',
  styles: [
    { name: 'font-size', label: 'font-size', group: 'font', groupOrder: 100, order: 20, type: 'java.lang.Integer', inheritable: true },
    { name: 'font', label: 'font-family', group: 'font', groupOrder: 100, order: 10, type: 'java.lang.String', inheritable: true, suggestions: ['Serif', 'SansSerif'] },
    { name: 'paint', label: 'text-color', group: 'text', groupOrder: 200, order: 40, type: 'java.awt.Color', inheritable: true },
    { name: 'alignment', label: 'h-align', group: 'text', groupOrder: 200, order: 10, type: 'org.pentaho.reporting.engine.classic.core.ElementAlignment', values: ['left', 'center', 'right', 'justify'] },
    { name: 'font-bold', label: 'bold', group: 'font', groupOrder: 100, order: 30, type: 'java.lang.Boolean', inheritable: true },
    { name: 'min-width', label: 'min-width', group: 'size & position', groupOrder: 300, type: 'java.lang.Float' },
    { name: 'word-spacing', label: 'word-spacing', group: 'text', groupOrder: 200, type: 'java.lang.Float', wholeNumbers: true, expert: true },
    { name: 'stroke', label: 'stroke', group: 'border', groupOrder: 400, type: 'java.awt.Stroke' },
    { name: 'vertical-text-alignment', label: 'v-text-align', group: 'text', groupOrder: 200, order: 30, type: 'x', values: ['top'], notSaved: "Report files don't keep this style" },
    { name: 'hidden-key', label: 'h', type: 'java.lang.String', hidden: true },
  ],
  elements: [
    { name: 'label', label: 'Label', hidden: false, container: false, styles: ['font', 'font-size', 'paint', 'alignment', 'font-bold', 'min-width', 'word-spacing', 'hidden-key', 'vertical-text-alignment'],
      attributes: [
        { namespace: CORE, name: 'value', label: 'value', type: 'java.lang.String', role: 'Content' },
        { namespace: CORE, name: 'name', label: 'name', type: 'java.lang.String' },
        { namespace: HTML, name: 'onclick', label: 'onclick', type: 'java.lang.String', restricted: true, restrictedReason: 'Puts raw HTML or script into the HTML output' },
        { namespace: 'http://reporting.pentaho.org/namespaces/engine/attributes/internal', name: 'x', label: 'x', type: 'java.lang.Object' },
      ] },
    { name: 'text-field', label: 'Text field', hidden: false, container: false, styles: ['font', 'font-size', 'paint', 'stroke'],
      attributes: [{ namespace: CORE, name: 'field', label: 'field', type: 'java.lang.String', role: 'Field' }] },
  ],
} as unknown as DesignerMetadata;

const row = (r: Row[], name: string) => r.find((x) => x.name === name)!;

describe('the rows', () => {
  it('come from the metadata in its groups, with a typed editor each', () => {
    const { styles, attributes } = rows(md, [el('a', 'label')], false);
    expect(styles.map((s) => s.name)).toEqual(['font', 'font-size', 'font-bold', 'alignment', 'vertical-text-alignment', 'paint', 'min-width']);
    expect(styles.map((s) => s.editor)).toEqual(['text', 'number', 'boolean', 'choice', 'choice', 'color', 'length']);
    expect(row(styles, 'vertical-text-alignment').readOnly).toMatch(/don't keep/);
    expect(attributes.map((a) => [a.name, a.editor, !!a.readOnly])).toEqual([['onclick', 'text', true], ['value', 'longtext', false]]);
    expect(rows(md, [el('a', 'label')], true).styles.map((s) => s.name)).toContain('word-spacing');
  });

  it('for several elements, are the keys every selected type has', () => {
    const { styles, attributes } = rows(md, [el('a', 'label'), el('b', 'text-field')], false);
    expect(styles.map((s) => s.name).sort()).toEqual(['font', 'font-size', 'paint']);
    expect(attributes).toEqual([]);
  });

  it("types the engine's editors can't show here are read-only", () => {
    expect(editorFor({ name: 'stroke', label: 'stroke', type: 'java.awt.Stroke' }, 'stroke')).toBe('readonly');
    // RD-11.1: a table of contents' levels are typed as field names separated by commas; other lists stay read-only
    expect(editorFor({ name: 'group-fields', label: 'group-fields', type: '[Ljava.lang.String;' }, 'group-fields')).toBe('text');
    expect(editorFor({ name: 'other', label: 'other', type: '[Ljava.lang.String;' }, 'other')).toBe('readonly');
    expect(row(rows(md, [el('b', 'text-field')], false).styles, 'stroke').readOnly).toBeTruthy();
  });

  it('a sparkline takes its value from a formula, not typed text (RD-8.3)', () => {
    const value = { namespace: CORE, name: 'value', label: 'value', type: 'java.lang.Object', role: 'Content', computed: true, expert: true };
    const type = (name: string) => ({ name, label: name, hidden: false, container: false, styles: [], attributes: [value] });
    const more = { ...md, elements: [type('pie-sparkline'), type('survey-scale'), type('legacy-chart')] } as unknown as DesignerMetadata;
    const [r] = rows(more, [el('a', 'pie-sparkline'), el('b', 'survey-scale')], false).attributes;
    expect(r).toMatchObject({ name: 'value', editor: 'readonly' });
    expect(r.readOnly).toBeUndefined();
    expect(r.formulaOnly).toContain('formula');
    expect(rows(more, [el('c', 'legacy-chart')], true).attributes).toEqual([]);
    expect(rows(more, [el('a', 'pie-sparkline'), el('c', 'legacy-chart')], true).attributes).toEqual([]);
  });
});

describe('values', () => {
  const styles = rows(md, [el('a', 'label')], true).styles;
  it('are checked by type before they go to the server', () => {
    expect(parse(row(styles, 'min-width'), '120')).toEqual({ value: '120' });
    expect(parse(row(styles, 'min-width'), '50%')).toEqual({ value: '-50' });
    expect('error' in parse(row(styles, 'min-width'), '150%')).toBe(true);
    expect('error' in parse(row(styles, 'min-width'), '-3')).toBe(true);
    expect('error' in parse(row(styles, 'min-width'), '12px')).toBe(true);
    expect(parse(row(styles, 'font-size'), '14')).toEqual({ value: '14' });
    expect('error' in parse(row(styles, 'font-size'), '14.5')).toBe(true);
    expect('error' in parse(row(styles, 'word-spacing'), '2.5')).toBe(true);
    expect(parse(row(styles, 'paint'), '#336699')).toEqual({ value: '#336699' });
    expect('error' in parse(row(styles, 'paint'), 'rgb(1,2,3)')).toBe(true);
    expect('error' in parse(row(styles, 'alignment'), 'sideways')).toBe(true);
    expect('error' in parse(row(styles, 'font-bold'), 'maybe')).toBe(true);
    expect(parse(row(styles, 'font'), '')).toEqual({ value: undefined });
  });

  it('show lengths as points or percentages, and colours for the picker', () => {
    expect([showLength('120.0'), showLength('-50'), showLength(undefined)]).toEqual(['120', '50%', '']);
    expect([hexOf('#ABCDEF'), hexOf('black'), hexOf(undefined)]).toEqual(['#abcdef', '#000000', '#000000']);
  });
});

describe('editing several elements', () => {
  it('shows a shared value or that they differ, and sets each one in one undo step', () => {
    const a = el('a', 'label', { 'font-size': '10' });
    const b = el('b', 'label', { 'font-size': '12' });
    const fs = row(rows(md, [a, b], false).styles, 'font-size');
    expect(shared([a, b], fs)).toEqual({ value: '10', mixed: true });
    const doc: DesignerDocument = { version: 1, path: '/x', fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', {}, [el('r.0', 'report-header', {}, [a, b])]) };
    const h = new History(doc);
    h.do({ kind: 'batch', ops: setOps([a, b], fs, '14') });
    expect(h.doc.report.children![0].children!.map((e) => e.styles['font-size'])).toEqual(['14', '14']);
    h.undo();
    expect(h.dirty).toBe(false);
    expect(setOps([a, b], fs, '10')).toHaveLength(1); // a already has it
  });
});

describe('inherited values', () => {
  it('come from the nearest band (or the report) that sets the style', () => {
    const report = el('r', 'master-report', { 'font-size': '9' }, [el('r.0', 'report-header', { font: 'Serif' }, [el('r.0.0', 'band', {}, [el('x', 'label')])])]);
    expect(inherited(report, 'x', 'font')).toMatchObject({ value: 'Serif', from: { id: 'r.0' } });
    expect(inherited(report, 'x', 'font-size')).toMatchObject({ value: '9', from: { id: 'r' } });
    expect(inherited(report, 'x', 'paint')).toBeNull();
  });
});

describe('link targets (review of #49)', () => {
  it('allows web, mail, paths and anchors, and refuses script schemes however written', () => {
    for (const ok of ['https://example.com', 'mailto:a@b.c', '/pentaho/x', 'r.prpt?a=1', '#top', '']) expect(linkReason(ok), ok).toBeNull();
    for (const bad of ['javascript:alert(1)', ' JaVaScRiPt:x', 'java\tscript:x', '\u0000javascript:x', '\u200bjavascript:x', 'jav&#x09;ascript:x', '&#106;avascript:x', 'javascript&colon;x', 'vbscript:x', 'data:text/html,x', 'file:///etc/passwd']) {
      expect(linkReason(bad), JSON.stringify(bad)).not.toBeNull();
    }
    const row = { kind: 'style', key: 's:href-target', name: 'href-target', info: { name: 'href-target', label: 'href-target', type: 'java.lang.String' }, editor: 'text' } as Row;
    expect('error' in parse(row, 'javascript:alert(1)')).toBe(true);
    expect(parse(row, 'https://example.com')).toEqual({ value: 'https://example.com' });
  });
});
