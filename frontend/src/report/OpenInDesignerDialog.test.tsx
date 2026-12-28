/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, type ReactNode } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { OpenInDesignerDialog } from './OpenInDesignerDialog';
import { conversionApi } from './conversion';

// Radix's dialog brings its own React here; the dialog's content and footer are what is tested
vi.mock('@studio/common/components/ui', async (original) => ({
  ...(await original<typeof import('@studio/common/components/ui')>()),
  Modal: ({ open, children, footer }: { open: boolean; children: ReactNode; footer?: ReactNode }) => (open ? <div role="dialog">{children}{footer}</div> : null),
}));

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

const notes = vi.spyOn(conversionApi, 'notes');
const convert = vi.spyOn(conversionApi, 'convert');
const go = vi.fn();
const PATH = '/home/suzy/Sales.xtable';
let host: HTMLDivElement;
let root: Root;

const show = (dirty = false) => act(async () => root.render(<OpenInDesignerDialog open onClose={() => {}} path={PATH} dirty={dirty} go={go} />));
const button = () => [...document.querySelectorAll('button')].find((b) => b.textContent!.startsWith('Convert'))!;
const text = () => document.querySelector('[role="dialog"]')!.textContent!;

beforeEach(() => {
  notes.mockReset();
  convert.mockReset();
  go.mockReset();
  host = document.body.appendChild(document.createElement('div'));
  root = createRoot(host);
});
afterEach(() => {
  act(() => root.unmount());
  host.remove();
});

describe('open a Quick report in the Report Designer (CWBA-262)', () => {
  it("says what won't carry over before it can convert, then opens the new report", async () => {
    let answer: (n: string[]) => void = () => {};
    notes.mockReturnValue(new Promise((r) => { answer = r; }));
    await show();
    expect(text()).toContain('This is one-way.');
    expect(button().disabled).toBe(true);
    await act(async () => answer(['The logo is copied in.']));
    expect(text()).toContain("Before you convert");
    expect(text()).toContain('The logo is copied in.');
    expect(convert).not.toHaveBeenCalled();
    expect(button().disabled).toBe(false);

    convert.mockResolvedValue({ path: '/home/suzy/Sales.prpt' });
    await act(async () => button().click());
    expect(convert).toHaveBeenCalledExactlyOnceWith(PATH, '/home/suzy/Sales.prpt');
    expect(go).toHaveBeenCalledExactlyOnceWith('/pentaho/api/repos/studio-reporting/reporting.new?type=designer&path=%2Fhome%2Fsuzy%2FSales.prpt');
  });

  it('stays open with the reason when the file is already there', async () => {
    notes.mockResolvedValue([]);
    await show();
    expect(text()).toContain('Everything in this report carries over.');
    convert.mockRejectedValue(new Error('A file with that name is already there'));
    await act(async () => button().click());
    expect(text()).toContain('A file with that name is already there');
    expect(button().disabled).toBe(false);
    expect(go).not.toHaveBeenCalled();
  });

  it('converts nothing while the report has unsaved changes', async () => {
    await show(true);
    expect(text()).toContain('Save the report first.');
    expect(button().disabled).toBe(true);
    expect(notes).not.toHaveBeenCalled();
  });

  it("doesn't convert when what is lost can't be worked out", async () => {
    notes.mockRejectedValue(new Error('No such report'));
    await show();
    expect(text()).toContain("couldn't be worked out: No such report");
    expect(button().disabled).toBe(true);
  });
});
