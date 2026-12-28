/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { resetLanguage } from '@studio/common/lib/i18n';
import { md } from '../designer/charts.fixture';
import { DesignerApp } from '../designer/DesignerApp';
import { designerApi, fieldsApi, layoutApi, metadataApi, type DesignerDocument, type DesignerElement } from '../designer/designerApi';

/* CWBA-54: the Report Designer screen in German and Simplified Chinese. */

vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open = true, title, children, footer }: { open?: boolean; title: string; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog" aria-label={title}>{children}{footer}</div> : null),
  Menu: () => null, Pop: () => null, PointMenu: () => null,
}));
vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

const el = (id: string, type: string, more: Partial<DesignerElement> = {}): DesignerElement => ({ id, type, attributes: {}, styles: {}, attributeExpressions: {}, styleExpressions: {}, ...more });
const doc = (path: string): DesignerDocument => ({ version: 1, path, fileVersion: '1', lastModified: 1, bundle: [], opaqueValues: 0, parameters: [], report: el('r', 'master-report', { name: path, children: [el('r.0', 'report-header', { children: [] })] }) });

let root: ReturnType<typeof createRoot> | null = null;
let host: HTMLElement | null = null;

afterEach(async () => {
  if (root) await act(async () => root!.unmount());
  host?.remove();
  root = host = null;
  vi.restoreAllMocks();
  resetLanguage('en');
});

async function show(language: string) {
  resetLanguage(language);
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  Element.prototype.scrollIntoView ??= () => {};
  vi.spyOn(designerApi, 'document').mockImplementation(async (p) => doc(p));
  vi.spyOn(metadataApi, 'get').mockResolvedValue(md);
  vi.spyOn(layoutApi, 'stored').mockResolvedValue({ bands: {}, elements: {} } as never);
  vi.spyOn(layoutApi, 'edited').mockResolvedValue({ bands: {}, elements: {} } as never);
  vi.spyOn(fieldsApi, 'get').mockResolvedValue({ fields: [], notes: [] });
  window.history.replaceState(null, '', '/?type=designer&path=%2Fa.prpt');
  host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
  await act(async () => root!.render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><DesignerApp /></QueryClientProvider>));
  await act(async () => { await new Promise((r) => setTimeout(r, 20)); });
  return host;
}

const buttons = (h: HTMLElement) => [...h.querySelectorAll('button')].map((b) => b.textContent?.trim());

describe('the Report Designer in the user’s language (CWBA-54)', () => {
  it('shows German texts', async () => {
    const h = await show('de-DE');
    expect(buttons(h)).toEqual(expect.arrayContaining(['Speichern', 'Vorschau']));
    expect(buttons(h)).not.toContain('Preview');
    expect(h.querySelector('aside[aria-label="Struktur"]')).not.toBeNull();
    expect(document.documentElement.lang).toBe('de');
  });

  it('shows Simplified Chinese texts', async () => {
    const h = await show('zh-CN');
    expect(buttons(h)).toEqual(expect.arrayContaining(['保存', '预览']));
    expect(buttons(h)).not.toContain('Save');
    expect(h.querySelector('aside[aria-label="结构"]')).not.toBeNull();
  });
});
