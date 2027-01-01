/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { currentLocale } from '@studio/common/lib/i18n';
import type { ModelRef } from '@studio/common/lib/types';
import { DESIGNER_API, sendJson } from './designerApi';
import type { AssistantAnswer } from './assistantDraft';

/** The report assistant (CWBA-1007): off until an administrator turns it on, and only with an AI provider set. */
export interface AssistantStatus { available: boolean; enabled: boolean; providerReady: boolean; canUse: boolean; admin: boolean }
export interface ScheduledSummaryRow {
  lineage: string;
  name: string;
  owner: string;
  path: string;
  summary: boolean;
  groupNames: boolean;
}

export interface ScheduledSummaries {
  dailyCap: number;
  usedToday: number;
  schedules: ScheduledSummaryRow[];
}

export interface AssistantSettingsView {
  enabled: boolean;
  updatedBy: string | null;
  updatedAt: number;
  provider: { provider: string; label: string | null; model: string | null; ready: boolean } | null;
  problem: string | null;
}
export interface AuditEntry {
  at: number; user: string; data: string; request: string; outcome: string; detail: string | null;
  calls: number; inputTokens: number; outputTokens: number; provider: string | null;
}
export interface AuditPage { entries: AuditEntry[]; matching: number; kept: number }
/** CWBA-1008: a formula written, explained or fixed; "unfixed" when the report engine refused it twice (not offered). */
export type FormulaAnswer =
  | { action: 'formula'; formula: string; explanation: string }
  | { action: 'unfixed'; formula: string; explanation: string; error: { message: string; start?: number; end?: number } }
  | { action: 'explain'; explanation: string }
  | { action: 'ask'; question: string };
export type FormulaMode = 'write' | 'explain' | 'fix';
/** CWBA-1010: a query written, explained or fixed; "unchecked" when it failed the read-only rules or named tables the connection doesn't show, twice. */
export type SqlAnswer =
  | { action: 'sql'; sql: string; explanation: string }
  | { action: 'unchecked'; sql: string; explanation: string; error: string }
  | { action: 'explain'; explanation: string }
  | { action: 'ask'; question: string };
/** CWBA-1009: one proposed parameter, as the server checked it against the stored report. */
export interface ProposedParameter {
  name: string;
  label: string;
  type: 'text' | 'number' | 'date';
  multi: boolean;
  mandatory: boolean;
  /** The query column whose values the viewer chooses from; null for a typed value. */
  values: string | null;
  default: string | null;
  defaultFormula: string | null;
  filter: { column: string; op: '=' | '>=' | '<=' | 'in' } | null;
}
/** "unchecked": the proposal failed the server's checks twice; it is shown with what's wrong and not offered. */
export type ParameterAnswer =
  | { action: 'parameters'; parameters: ProposedParameter[]; explanation: string }
  | { action: 'unchecked'; parameters: ProposedParameter[]; explanation: string; errors: string[] }
  | { action: 'ask'; question: string };
/** CWBA-1015: a field a quick report's formula may name: its name in brackets, and words the author sees. */
export interface QuickFormulaField {
  name: string;
  label?: string;
  type?: string;
  from: 'report' | 'calculated' | 'model';
  description?: string;
}
export interface DraftReply { answer: AssistantAnswer; data?: { domain: string; model: string } }

const API = `${DESIGNER_API}/assistant`;

/**
 * CWBA-1415: the console's language, sent with every assistant request so the model answers in it. Without it the
 * model guessed the author's language from field names and answered in Spanish, Russian or German.
 */
const language = () => ({ language: currentLocale() });

export const assistantApi = {
  status: () => sendJson<AssistantStatus>('GET', `${API}/status`),
  /** A draft on `data`, or on data the assistant picks from what the author may read; `previous` to change one. */
  draft: (request: string, data: Pick<ModelRef, 'domain' | 'model'> | null, previous?: unknown, signal?: AbortSignal) =>
    sendJson<DraftReply>('POST', `${API}/draft`, { request, ...language(), ...(data ? { data: { domain: data.domain, model: data.model } } : {}), ...(previous ? { previous } : {}) }, signal),
  /** The fields are the stored report's at `path`, read on the server as the author; never sent from here. */
  formula: (mode: FormulaMode, path: string, request: string, formula: string, signal?: AbortSignal) =>
    sendJson<{ answer: FormulaAnswer }>('POST', `${API}/formula`, { mode, path, ...language(), ...(request.trim() ? { request: request.trim() } : {}), ...(formula.trim() ? { formula } : {}) }, signal),
  /**
   * CWBA-1015: for a quick report's calculated column. A quick report may not be saved yet, so its fields are sent:
   * names and words only (no values), the ones the author already sees in the dialog.
   */
  quickFormula: (mode: FormulaMode, fields: QuickFormulaField[], request: string, formula: string, signal?: AbortSignal) =>
    sendJson<{ answer: FormulaAnswer }>('POST', `${API}/quick-formula`, { mode, fields, ...language(), ...(request.trim() ? { request: request.trim() } : {}), ...(formula.trim() ? { formula } : {}) }, signal),
  /** CWBA-1009: parameters for the stored report at `path` (its fields read on the server, as the author). */
  parameters: (path: string, request: string, signal?: AbortSignal) =>
    sendJson<{ answer: ParameterAnswer }>('POST', `${API}/parameters`, { path, request: request.trim(), ...language() }, signal),
  /** CWBA-1010: the stored source `source` of the report at `path`; its tables are read on the server, as the author. `error` is the author's own test error, for fix. */
  /** CWBA-1448: {parameters} are the report's parameter names as the editor has them, saved or not (names only). */
  sql: (mode: FormulaMode, path: string, source: string, request: string, sql: string, error: string | null, parameters: string[], signal?: AbortSignal) =>
    sendJson<{ answer: SqlAnswer }>('POST', `${API}/sql`, {
      mode, path, source, ...language(), ...(request.trim() ? { request: request.trim() } : {}), ...(sql.trim() ? { sql } : {}), ...(error ? { error: error.slice(0, 500) } : {}),
      parameters,
    }, signal),
  settings: () => sendJson<AssistantSettingsView>('GET', `${API}/settings`),
  turn: (enabled: boolean) => sendJson<AssistantSettingsView>('PUT', `${API}/settings`, { enabled }),
  summaries: () => sendJson<ScheduledSummaries>('GET', `${API}/summaries`),
  saveSummaries: (dailyCap: number, schedules: { lineage: string; groupNames: boolean }[]) =>
    sendJson<ScheduledSummaries>('PUT', `${API}/summaries`, { dailyCap, schedules }),
  audit: (offset: number, user: string) => sendJson<AuditPage>('GET', `${API}/audit?offset=${offset}${user ? `&user=${encodeURIComponent(user)}` : ''}`),
};
