/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { BandsSetup, type Bands } from './BandsSetup';

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

vi.mock('@studio/common/components/FileDialog', () => ({ FileDialog: () => null }));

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

const show = (bands: Bands | undefined, company: string | null) => {
  const onChange = vi.fn();
  act(() => root.render(<BandsSetup bands={bands} company={company} onChange={onChange} />));
  return onChange;
};
const button = (name: string) => [...host.querySelectorAll('button')].find((b) => b.textContent === name);
const click = (name: string) => act(() => button(name)!.click());

// CWBA-1493 (BR-15): "Company logo" in the title band, stored as a reference (companyLogo: true), not a copy
describe('BandsSetup company logo', () => {
  it('offers the company logo when the server has a brand, and choosing it clears a repository logo', () => {
    const onChange = show({ title: true, logo: '/public/old.png' }, 'Acme Analytics');
    click('Use company logo');
    expect(onChange).toHaveBeenCalledWith({ title: true, companyLogo: true, logo: undefined });
  });

  it('offers no company logo without a brand', () => {
    show({ title: true }, null);
    expect(button('Use company logo')).toBeUndefined();
    expect(host.textContent).toContain('No logo');
  });

  it('shows the brand’s name for a report that uses the company logo, and Remove clears it', () => {
    const onChange = show({ title: true, companyLogo: true }, 'Acme Analytics');
    expect(host.textContent).toContain('Company logo (Acme Analytics)');
    expect(button('Use company logo')).toBeUndefined();
    click('Remove');
    expect(onChange).toHaveBeenCalledWith({ title: true, companyLogo: undefined });
  });

  it('says so when a report uses the company logo and no brand is published', () => {
    show({ title: true, companyLogo: true }, null);
    expect(host.textContent).toContain('Company logo (none published)');
  });

  it('keeps the reference when the title band is switched off', () => {
    const onChange = show({ title: true, companyLogo: true }, 'Acme Analytics');
    act(() => (host.querySelector('[role="switch"], input[type="checkbox"]') as HTMLElement).click());
    expect(onChange).toHaveBeenCalledWith({ title: false, companyLogo: true });
  });
});
