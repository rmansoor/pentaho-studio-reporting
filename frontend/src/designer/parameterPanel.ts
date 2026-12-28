/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { PanelParameter } from './designerApi';

/**
 * The parameter preview's model (RD-4.2, CWBA-252): which control a parameter shows as a viewer would see it, and the
 * values the panel sends back. Values are texts; the server converts each to its parameter's declared type.
 */
export type Control = 'dropdown' | 'list' | 'radio' | 'checkbox' | 'togglebutton' | 'textbox' | 'datepicker' | 'multi-line';

const LIST_CONTROLS: Control[] = ['dropdown', 'list', 'radio', 'checkbox', 'togglebutton'];
const isDate = (valueType: string) => /Date|Timestamp/.test(valueType);

/** The control for a parameter: its display type when it fits (a list shows choices, a plain value a field). */
export function controlFor(p: PanelParameter): Control {
  const r = (p.renderType ?? '') as Control;
  if (p.list) {
    if (!LIST_CONTROLS.includes(r)) return p.multi ? 'list' : 'dropdown';
    // radio buttons take one value; several values show as check boxes
    if (r === 'radio' && p.multi) return 'checkbox';
    return r;
  }
  if (r === 'datepicker' || (!r && isDate(p.valueType))) return 'datepicker';
  return r === 'multi-line' ? 'multi-line' : 'textbox';
}

/** The values after a choice is picked: replaced for one value, toggled for several. */
export function pick(current: string[], value: string, multi: boolean): string[] {
  if (!multi) return [value];
  return current.includes(value) ? current.filter((v) => v !== value) : [...current, value];
}

/** The day a date picker shows for a value (yyyy-MM-dd), or the text as it is. */
export function dayOf(value: string | undefined): string {
  const m = /^(\d{4}-\d{2}-\d{2})/.exec(value ?? '');
  return m ? m[1] : value ?? '';
}

/** What the panel sends for a parameter: one text, or a list for a multi-value parameter. */
export function sent(values: string[], multi: boolean): string | string[] {
  return multi ? values : values[0] ?? '';
}

/** A text field's values: one per line for a multi-value parameter. */
export function fromText(text: string, multi: boolean): string[] {
  if (!multi) return [text];
  return text.split('\n').map((s) => s.trim()).filter(Boolean);
}
