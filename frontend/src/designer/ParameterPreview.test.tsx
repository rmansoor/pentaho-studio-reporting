/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { parametersApi, type PanelParameter, type ReportParameter } from './designerApi';
import { ParameterPreview } from './ParameterPreview';

// Product Sales: products follow the product line (the server runs the lists; here it is stubbed)
const PRODUCTS: Record<string, [string, string][]> = {
  'Classic Cars': [['S10_1949', '1952 Alpine Renault 1300'], ['S10_4757', '1972 Alfa Romeo GTA']],
  Motorcycles: [['S10_1678', '1969 Harley Davidson Ultimate Chopper'], ['S10_2016', '1996 Moto Guzzi 1100i']],
};
const base = { hidden: false, mandatory: true, multi: false, valueType: 'java.lang.String', visibleItems: null, list: true } as const;

function stub(values: Record<string, string | string[]>): PanelParameter[] {
  const line = (values.PROD_LINE as string) ?? 'Classic Cars';
  const products = PRODUCTS[line] ?? [];
  const code = (values.PROD_CODE as string) ?? 'S10_1949';
  return [
    { ...base, name: 'PROD_LINE', label: 'Line', renderType: 'togglebutton', layout: 'horizontal', value: [line], choices: Object.keys(PRODUCTS).map((v) => ({ value: v, label: v })) },
    { ...base, name: 'PROD_CODE', label: 'Product', renderType: 'list', layout: null, value: [code], choices: products.map(([value, label]) => ({ value, label })),
      ...(products.some(([v]) => v === code) ? {} : { error: `${code} isn't one of the choices` }) },
  ];
}

describe('parameter preview panel (RD-4.2)', () => {
  let root: ReturnType<typeof createRoot> | null = null;
  afterEach(() => {
    act(() => root?.unmount());
    root = null;
    vi.restoreAllMocks();
  });

  it("follows Product Sales' cascade: a new line reloads the products with it", async () => {
    const calls: Record<string, string | string[]>[] = [];
    vi.spyOn(parametersApi, 'preview').mockImplementation(async (req) => {
      calls.push(req.values);
      return { parameters: stub(req.values), notes: [] };
    });
    const el = document.createElement('div');
    document.body.appendChild(el);
    const client = new QueryClient();
    const params: ReportParameter[] = [{ name: 'PROD_LINE', class: 'x', valueType: 'java.lang.String', mandatory: false }];
    await act(async () => {
      root = createRoot(el);
      root.render(<QueryClientProvider client={client}><ParameterPreview path="/p.prpt" fileVersion="1" parameters={params} /></QueryClientProvider>);
    });
    await vi.waitFor(() => expect(el.querySelectorAll('option').length).toBe(2));
    expect([...el.querySelectorAll('option')].map((o) => o.textContent)).toEqual(['1952 Alpine Renault 1300', '1972 Alfa Romeo GTA']);
    const moto = [...el.querySelectorAll('button')].find((b) => b.textContent === 'Motorcycles')!;
    expect(el.querySelector('button[aria-pressed="true"]')!.textContent).toBe('Classic Cars');
    await act(async () => moto.click());
    await vi.waitFor(() => expect([...el.querySelectorAll('option')].map((o) => o.textContent)).toEqual(['1969 Harley Davidson Ultimate Chopper', '1996 Moto Guzzi 1100i']));
    expect(calls.at(-1)).toEqual({ PROD_LINE: 'Motorcycles' });
    expect(el.querySelector('[role="alert"]')!.textContent).toBe("S10_1949 isn't one of the choices");
    expect(el.querySelector('button[aria-pressed="true"]')!.textContent).toBe('Motorcycles');
  });

  it('sends only the names of the edited queries, and shows the note of a list on a query not saved yet (CWBA-1274)', async () => {
    const sent: unknown[] = [];
    vi.spyOn(parametersApi, 'preview').mockImplementation(async (req) => {
      sent.push(req.dataSources);
      return { parameters: [{ ...base, name: 'Year', label: 'Year', renderType: 'dropdown', layout: null, value: [], choices: [],
        note: 'The values come from Years, a query added since the report was saved; they show here once the report is saved' }], notes: [] };
    });
    const el = document.createElement('div');
    document.body.appendChild(el);
    const params: ReportParameter[] = [{ name: 'Year', class: 'x', valueType: 'java.lang.Integer', mandatory: false }];
    await act(async () => {
      root = createRoot(el);
      root.render(<QueryClientProvider client={new QueryClient()}><ParameterPreview path="/p.prpt" fileVersion="1" parameters={params} queries={[['Query 1', 'Years']]} /></QueryClientProvider>);
    });
    await vi.waitFor(() => expect(el.textContent).toContain('a query added since the report was saved'));
    expect(sent[0]).toEqual([{ queries: ['Query 1', 'Years'] }]);
    expect(el.querySelector('[role="alert"]')).toBeNull();
  });
});
