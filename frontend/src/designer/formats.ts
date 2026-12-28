/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FormatKind } from '@studio/common/report/formatPatterns';

/** Which kind of pattern an element has, and where it is kept (RD-2.4). The editor itself is shared (CWBA-382). */
export function formatKindOf(type: string): FormatKind | null {
  return type === 'number-field' ? 'number' : type === 'date-field' ? 'date' : type === 'message' ? 'message' : null;
}

/** The attribute holding the pattern: a field's format-string, a message's value. */
export const patternAttribute = (kind: FormatKind) => (kind === 'message' ? 'value' : 'format-string');
