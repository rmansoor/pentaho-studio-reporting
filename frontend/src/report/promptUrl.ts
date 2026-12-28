/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { promptControl, validatePrompt } from '@studio/common/report/prompts';
import { studioUrl } from '@studio/common/lib/route';
import type { ReportFilter } from '@studio/common/lib/types';
import { reportTexts as t } from '../i18n/report';

/**
 * Prompt values in the address (CWBA-201), in the dashboards' format (studio-dashboards urlState.ts), so a report can
 * be bookmarked, shared, or opened from a dashboard link already filtered:
 *   …/xtable.view#f.territory=EMEA&f.year=2004&f.year=2005
 * A prompt is named by its id or by its label in lower case with dashes ("Order date" → order-date). "f.<prompt>="
 * with no value means All. Values are plain (what the prompt bar holds); a dashboard's typed value (d:/n:, a
 * member's "||caption" or "||k:key") is reduced to the plain value.
 *
 * Values from the address are untrusted. Each one must pass the prompt's own rules (type, required, min, max,
 * pattern: the server checks them again), and a prompt that lists its choices must list it; anything else is
 * dropped with a note. They only ever reach the query as bound values.
 */
export const PREFIX = 'f.';
/** More values than this for one prompt is not a real link. */
export const MAX_VALUES = 100;
const MAX_LENGTH = 500;
const LISTED = ['dropdown', 'list', 'radio', 'buttons', 'checkbox'];

/** "Order date" → "order-date". */
export const slug = (s: string) => s.trim().toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-+|-+$/g, '');

/** The name a prompt has in the address: its label's slug when no other prompt shares it, else its id. */
export function promptKey(f: ReportFilter, prompts: ReportFilter[]): string {
  const s = slug(f.prompt?.label || f.caption || '');
  return s && prompts.filter((p) => slug(p.prompt?.label || p.caption || '') === s).length === 1 ? s : f.id;
}

/** The prompt an address key names: its id first, then its label's slug (case does not matter). */
export function findPrompt(name: string, prompts: ReportFilter[]): ReportFilter | undefined {
  const n = name.toLowerCase();
  return prompts.find((f) => f.id === name) ?? prompts.find((f) => f.id.toLowerCase() === n) ?? prompts.find((f) => slug(f.prompt?.label || f.caption || '') === n);
}

/** A dashboard's encoded value reduced to the plain value a report prompt holds. */
export function plainValue(raw: string): string {
  const k = raw.lastIndexOf('||k:');
  if (k >= 0) return raw.slice(k + 4);
  const c = raw.lastIndexOf('||');
  const u = c >= 0 ? raw.slice(0, c) : raw;
  if (/^[dn]:/.test(u)) return u.slice(2);
  // a member name without a caption: its last [segment]
  const m = /^\[.*\]\.\[((?:[^\]]|\]\])*)\]$/.exec(u);
  if (m) return c >= 0 ? raw.slice(c + 2) : m[1].replace(/]]/g, ']');
  return c >= 0 && u.startsWith('[') ? raw.slice(c + 2) : u;
}

export interface Ignored {
  prompt: string;
  value: string;
  reason: string;
}

export interface FromAddress {
  /** Values by prompt id; [] is All. Listed prompts' values still need checkChoices. */
  values: Record<string, string[]>;
  ignored: Ignored[];
}

/** The prompt values the hash names, checked against each prompt's type and rules. Unknown names are left alone. */
export function readPromptHash(hash: string, prompts: ReportFilter[]): FromAddress {
  const hs = new URLSearchParams(hash.replace(/^#/, ''));
  const raw = new Map<ReportFilter, string[]>();
  for (const [k, v] of hs) {
    if (!k.startsWith(PREFIX)) continue;
    const f = findPrompt(k.slice(PREFIX.length), prompts);
    if (!f) continue;
    const list = raw.get(f) ?? [];
    if (v !== '') list.push(v);
    raw.set(f, list);
  }
  const values: Record<string, string[]> = {};
  const ignored: Ignored[] = [];
  for (const [f, list] of raw) {
    const label = f.prompt?.label || f.caption;
    if (list.length > MAX_VALUES) {
      ignored.push({ prompt: label, value: t('address.values', { count: list.length }), reason: t('address.tooMany') });
      continue;
    }
    const kept: string[] = [];
    // each value on its own: "required" is about the prompt as a whole, checked below
    const one = f.prompt ? { ...f, prompt: { ...f.prompt, validation: { ...f.prompt.validation, required: false } } } : f;
    for (const r of list) {
      const v = plainValue(r);
      const problem = v.length > MAX_LENGTH || /[\u0000-\u001f\u007f]/.test(v) ? t('address.notAValue') : validatePrompt(one, [v])?.replace(/^[^:]*: /, '');
      if (problem) ignored.push({ prompt: label, value: v.slice(0, 40), reason: problem });
      else if (!kept.includes(v)) kept.push(v);
    }
    const multi = !!f.prompt?.multi || ['list', 'checkbox', 'textarea'].includes(promptControl(f));
    if (!multi && kept.length > 1) {
      for (const v of kept.slice(1)) ignored.push({ prompt: label, value: v, reason: t('address.oneValue') });
      kept.length = 1;
    }
    if (!list.length && f.prompt?.validation?.required) {
      ignored.push({ prompt: label, value: t('address.all'), reason: t('address.required') });
      continue;
    }
    // every value was bad: keep the prompt's default rather than turning it into All
    if (list.length && !kept.length) continue;
    values[f.id] = kept;
  }
  return { values, ignored };
}

/** Whether a prompt offers a list of choices, which values from the address must come from. */
export const listsChoices = (f: ReportFilter) => LISTED.includes(promptControl(f)) && !!f.column;

/**
 * Drops listed prompts' values that aren't among the prompt's choices. `lookup` searches a prompt's choices for a
 * value (the metadata values service); a value counts only when a choice equals it exactly.
 */
export async function checkChoices(
  from: FromAddress,
  prompts: ReportFilter[],
  lookup: (f: ReportFilter, value: string) => Promise<string[]>,
): Promise<FromAddress> {
  const values = { ...from.values };
  const ignored = [...from.ignored];
  await Promise.all(
    Object.entries(from.values).map(async ([id, vs]) => {
      const f = prompts.find((p) => p.id === id);
      if (!f || !listsChoices(f) || !vs.length) return;
      const label = f.prompt?.label || f.caption;
      const ok = await Promise.all(vs.map((v) => lookup(f, v).then((found) => found.map(String).includes(v), () => false)));
      const kept = vs.filter((_, i) => ok[i]);
      vs.filter((_, i) => !ok[i]).forEach((v) => ignored.push({ prompt: label, value: v, reason: t('address.notAChoice', { label }) }));
      if (kept.length) values[id] = kept;
      else delete values[id];
    }),
  );
  return { values, ignored };
}

const same = (a: string[] = [], b: string[] = []) => a.length === b.length && a.every((v, i) => v === b[i]);

/**
 * The hash for these prompt values: other keys stay as they are, [] is written as "f.<prompt>=" (All). With
 * `defaults`, a prompt is written only when its value differs from its default (`defaults[id]`, else the saved
 * value), so an untouched report keeps a clean address; with null, every prompt with a value is written (a link
 * that must show the same thing later, when a formula default such as "this month" may have moved on).
 */
export function writePromptHash(hash: string, prompts: ReportFilter[], values: Record<string, string[]>, defaults: Record<string, string[]> | null): string {
  const hs = new URLSearchParams(hash.replace(/^#/, ''));
  for (const k of [...hs.keys()]) if (k.startsWith(PREFIX)) hs.delete(k);
  for (const f of prompts) {
    const vs = values[f.id] ?? (defaults ? undefined : f.values);
    if (!vs) continue;
    if (defaults ? same(vs, defaults[f.id] ?? f.values) : !vs.length && !f.values.length) continue;
    const key = PREFIX + promptKey(f, prompts);
    if (!vs.length) hs.append(key, '');
    else for (const v of vs) hs.append(key, v);
  }
  const s = hs.toString().replace(/%3A/gi, ':');
  return s ? `#${s}` : '';
}

/** The report's view address with a hash: its view perspective, or the dev page's own form when run there. */
export function reportUrl(path: string, hash: string, here: Pick<Location, 'origin' | 'pathname'> = window.location): string {
  const extra = hash.replace(/^#/, '');
  if (/\/api\/repos\//.test(here.pathname)) return `${here.origin}${studioUrl('report', path, 'view')}${extra ? `#${extra}` : ''}`;
  return `${here.origin}${here.pathname}#type=report&mode=view&path=${encodeURIComponent(path)}${extra ? `&${extra}` : ''}`;
}

/** The way back a dashboard link put in the address (CWBA-155), when it leads to a page on this server. */
export function backLink(hash: string, origin: string = window.location.origin): { href: string; title: string } | null {
  const hs = new URLSearchParams(hash.replace(/^#/, ''));
  const href = hs.get('back');
  if (!href) return null;
  try {
    const u = new URL(href);
    if (u.origin !== origin || !/^https?:$/.test(u.protocol)) return null;
  } catch {
    return null;
  }
  return { href, title: (hs.get('backTitle') || t('canvas.previousDashboard')).slice(0, 120) };
}

/** One line for the viewer about values from the address that weren't used. */
export function ignoredNote(ignored: Ignored[]): string | null {
  if (!ignored.length) return null;
  const parts = ignored.slice(0, 3).map((i) => t('address.part', { prompt: i.prompt, value: i.value, reason: i.reason })).join('; ');
  return ignored.length > 3 ? t('address.ignoredMore', { parts, count: ignored.length - 3 }) : t('address.ignored', { parts });
}
