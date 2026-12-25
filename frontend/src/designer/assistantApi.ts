import type { ModelRef } from '@studio/common/lib/types';
import { DESIGNER_API, sendJson } from './designerApi';
import type { AssistantAnswer } from './assistantDraft';

/** The report assistant (CWBA-1007): off until an administrator turns it on, and only with an AI provider set. */
export interface AssistantStatus { available: boolean; enabled: boolean; providerReady: boolean; canUse: boolean; admin: boolean }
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
export interface DraftReply { answer: AssistantAnswer; data?: { domain: string; model: string } }

const API = `${DESIGNER_API}/assistant`;

export const assistantApi = {
  status: () => sendJson<AssistantStatus>('GET', `${API}/status`),
  /** A draft on `data`, or on data the assistant picks from what the author may read; `previous` to change one. */
  draft: (request: string, data: Pick<ModelRef, 'domain' | 'model'> | null, previous?: unknown, signal?: AbortSignal) =>
    sendJson<DraftReply>('POST', `${API}/draft`, { request, ...(data ? { data: { domain: data.domain, model: data.model } } : {}), ...(previous ? { previous } : {}) }, signal),
  /** The fields are the stored report's at `path`, read on the server as the author; never sent from here. */
  formula: (mode: FormulaMode, path: string, request: string, formula: string, signal?: AbortSignal) =>
    sendJson<{ answer: FormulaAnswer }>('POST', `${API}/formula`, { mode, path, ...(request.trim() ? { request: request.trim() } : {}), ...(formula.trim() ? { formula } : {}) }, signal),
  settings: () => sendJson<AssistantSettingsView>('GET', `${API}/settings`),
  turn: (enabled: boolean) => sendJson<AssistantSettingsView>('PUT', `${API}/settings`, { enabled }),
  audit: (offset: number, user: string) => sendJson<AuditPage>('GET', `${API}/audit?offset=${offset}${user ? `&user=${encodeURIComponent(user)}` : ''}`),
};
