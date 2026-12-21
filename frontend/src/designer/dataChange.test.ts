import { describe, expect, it } from 'vitest';
import { changesData } from './dataChange';
import type { DesignerDocument, DesignerElement } from './designerApi';

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });

describe('what changes a report’s data (CWBA-384)', () => {
  const sub = el('s', 'sub-report', { query: 'b', inputMappings: [] });
  const doc = { path: '/a.prpt', report: el('r', 'master-report', { query: 'a', dataSources: [], children: [el('h', 'report-header', { children: [el('l', 'label')], subreports: [sub] })] }) } as unknown as DesignerDocument;

  it('a query, a sub-report’s parameters, and adding or removing a sub-report, also inside a batch', () => {
    expect(changesData(doc, { kind: 'data', id: 'r', dataSources: [], query: 'c' })).toBe(true);
    expect(changesData(doc, { kind: 'mappings', id: 's', inputMappings: [{ name: 'x', alias: 'x' }], exportMappings: [] })).toBe(true);
    expect(changesData(doc, { kind: 'batch', ops: [{ kind: 'subreports', band: 'h', subreports: [] }] })).toBe(true);
  });

  it('not the layout, the same data again, or an edit that can’t be made', () => {
    expect(changesData(doc, { kind: 'rename', id: 'l', name: 'n' })).toBe(false);
    expect(changesData(doc, { kind: 'data', id: 'r', dataSources: [], query: 'a' })).toBe(false);
    expect(changesData(doc, { kind: 'data', id: 'gone', dataSources: [], query: 'c' })).toBe(false);
  });
});
