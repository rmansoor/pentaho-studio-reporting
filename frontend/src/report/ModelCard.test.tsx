/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ModelCard } from './ReportApp';

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

let host: HTMLDivElement;
let root: Root;
beforeEach(() => {
  host = document.createElement('div');
  document.body.appendChild(host);
  root = createRoot(host);
});
afterEach(() => {
  act(() => root.unmount());
  host.remove();
});

const card = (description: string | undefined) => {
  act(() => root.render(<ModelCard model={{ domain: 'regional-sales.xmi', model: 'MODEL_1', name: 'Regional sales', description }} onPick={vi.fn()} />));
  return host.querySelector('button')!;
};

// Usability review D4/R4: an empty description stays empty, and generated ids never stand in for one
describe('ModelCard', () => {
  it('shows a real description, in full on hover', () => {
    const b = card('Sales by region and quarter, refreshed nightly');
    expect(b.textContent).toBe('Regional salesSales by region and quarter, refreshed nightly');
    expect(b.title).toBe('Regional sales\nSales by region and quarter, refreshed nightly');
  });

  it.each([[undefined], [''], ['  '], ['MODEL_1'], ['BM_MODEL'], ['regional-sales.xmi'], ['Regional sales']])('shows no description for %j', (d) => {
    const b = card(d);
    expect(b.textContent).toBe('Regional sales');
    expect(b.title).toBe('Regional sales');
  });
});
