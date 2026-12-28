/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { DesignerDocument } from './designerApi';

const sent: { url: string; body: Record<string, unknown> }[] = [];
let reply: Response;
vi.mock('@studio/common/lib/api', async (orig) => ({
  ...(await orig<typeof import('@studio/common/lib/api')>()),
  send: vi.fn(async (_m: string, url: string, init: { body: string }) => {
    sent.push({ url, body: JSON.parse(init.body) });
    return reply;
  }),
}));

const { EXPORT_FORMATS, exportReport, fileName, rememberValues } = await import('./exportApi');

const doc = (): DesignerDocument => ({
  version: 1, path: '/home/suzy/Sales.prpt', fileVersion: '7', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [],
  report: { id: 'r', type: 'master-report', attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, children: [] },
});

describe('exports of the unsaved document (RD-7.2)', () => {
  beforeEach(() => {
    sent.length = 0;
    globalThis.URL.createObjectURL = vi.fn(() => 'blob:x');
    globalThis.URL.revokeObjectURL = vi.fn();
  });

  it('offers the eight formats and names the file as the server does', () => {
    expect(EXPORT_FORMATS.map(([f]) => f)).toEqual(['pdf', 'xlsx', 'xls', 'csv', 'rtf', 'html', 'txt', 'xml']);
    expect(fileName('attachment; filename="Sales.pdf"', 'x')).toBe('Sales.pdf');
    expect(fileName(null, 'report.pdf')).toBe('report.pdf');
  });

  it("sends the whole document (never a sub-report's view) with the preview's parameter values", async () => {
    reply = new Response(new Blob(['%PDF']), { status: 200, headers: { 'Content-Disposition': 'attachment; filename="Sales.pdf"' } });
    rememberValues('/home/suzy/Sales.prpt', { Region: 'East' });
    const whole = doc();
    const view: DesignerDocument = { ...whole, report: { ...whole.report, id: 'r.1.0', type: 'sub-report' }, focus: 'r.1.0', whole };
    expect(await exportReport(view, 'pdf')).toBe('Sales.pdf');
    expect(sent[0].url).toMatch(/\/designer\/export$/);
    expect(sent[0].body).toMatchObject({ path: '/home/suzy/Sales.prpt', fileVersion: '7', format: 'pdf', values: { Region: 'East' } });
    expect((sent[0].body.document as DesignerDocument).report.id).toBe('r');
    expect('focus' in (sent[0].body.document as object)).toBe(false);
  });

  it("says what the server refused", async () => {
    reply = new Response(JSON.stringify({ error: 'Give the report\'s parameters valid values (in the preview) to export it' }), { status: 400 });
    await expect(exportReport(doc(), 'csv')).rejects.toThrow(/parameters valid values/);
  });
});
