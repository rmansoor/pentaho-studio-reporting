/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { getJson, pluginApi, postJson } from '@studio/common/lib/api';
import type { CalcError } from '@studio/common/lib/types';
import type { FormulaCatalog, FormulaCheck } from '@studio/common/report/FormulaPanel';

/** A quick report's formula functions and checks (FormulaResource), as the shared formula panel takes them (CWBA-382). */
export interface FnInfo {
  name: string;
  category: string;
  description: string;
  params: { name: string; optional: boolean }[];
  repeat: boolean;
}

export function toCatalog(list: FnInfo[]): FormulaCatalog {
  const by = new Map<string, FormulaCatalog['categories'][number]>();
  for (const f of list) {
    if (!by.has(f.category)) by.set(f.category, { name: f.category, functions: [] });
    by.get(f.category)!.functions.push({ name: f.name, description: f.description, repeats: f.repeat, parameters: f.params.map((p) => ({ name: p.name, mandatory: !p.optional })) });
  }
  return { count: list.length, categories: [...by.values()] };
}

/** The service counts from 1 in the formula without the spaces around it; the panel from 0 in what is typed. */
export function toCheck(formula: string, r: { ok: boolean } & Partial<CalcError>): FormulaCheck {
  if (r.ok) return { ok: true };
  const start = r.column ? r.column - 1 + formula.length - formula.trimStart().length : undefined;
  return { ok: false, error: { message: `${r.message ?? 'Invalid formula'}${r.column ? ` (position ${r.column})` : ''}`, start } };
}

export const quickFormulas = {
  functions: () => getJson<FnInfo[]>(`${pluginApi('report')}/formula/functions`).then(toCatalog),
  check: (formula: string, fields: string[], signal?: AbortSignal) =>
    postJson<{ ok: boolean } & Partial<CalcError>>(`${pluginApi('report')}/formula/validate`, { formula, fields }, signal).then((r) => toCheck(formula, r)),
};
