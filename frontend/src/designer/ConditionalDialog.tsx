/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { toast } from '@studio/common/components/ui';
import type { CondRule } from '@studio/common/lib/types';
import { RulesDialog, newRule, type RuleSample } from '@studio/common/report/RulesDialog';
import { conditionalApi, fieldsApi, type ConditionalRule, type DesignerElement, type QueryPreview } from './designerApi';
import { appliedRules, applyOps, scopes } from './conditional';
import type { Op, Edited } from './ops';
import { isSubReport } from './subreports';
import { propertiesTexts as t } from '../i18n/properties';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

/** The query's first rows that are in the same group as the first one. */
export function querySample(q: QueryPreview | undefined, field: string, groupFields: string[]): RuleSample | null {
  const at = (name: string) => q?.columns?.findIndex((c) => c.name === name) ?? -1;
  const ci = at(field);
  if (!q?.rows?.length || ci < 0) return null;
  const by = groupFields.map(at);
  if (by.includes(-1)) return null;
  const label = q.columns!.findIndex((c, i) => i !== ci && !by.includes(i) && c.type.endsWith('String'));
  const rows = q.rows.filter((r) => by.every((i) => r[i] === q.rows![0][i])).map((r, k) => {
    const n = r[ci] === null || r[ci] === '' ? NaN : Number(r[ci]);
    return { label: label >= 0 ? r[label] ?? '' : t('conditional.row', { n: k + 1 }), value: Number.isNaN(n) ? null : n, text: r[ci] ?? '' };
  });
  const note = by.length ? (q.more ? 'conditional.sampleGroupMore' : 'conditional.sampleGroup') : q.more ? 'conditional.sampleMore' : 'conditional.sample';
  return { rows, note: t(note, { count: q.rows.length }) };
}

/**
 * Conditional formatting (RD-2.5, CWBA-243): the rules dialog both report editors share (CWBA-382), on a number
 * field. The server compiles the rules into the field's style formulas (and the report's per-group min/max).
 */
export function ConditionalDialog({ open, el, report, path, fileVersion, edit, onClose }: {
  open: boolean; el: DesignerElement; report: DesignerElement; path: string; fileVersion: string | null; edit: (op: Op) => Edited; onClose: () => void;
}) {
  const options = scopes(report, el.id);
  const innermost = options[options.length - 1].group ?? '';
  const [scope, setScope] = useState(innermost);
  const [busy, setBusy] = useState(false);
  /** What the field has already: shown when the dialog opens, and cleared when the new rules don't set it. */
  const [before, setBefore] = useState<{ rules: CondRule[]; unread: string[] }>({ rules: [], unread: [] });
  // read before the dialog shows: it takes its rules when it opens
  const [ready, setReady] = useState(false);
  useEffect(() => {
    setReady(open);
    if (!open) return;
    const b = appliedRules(report, el);
    setBefore({ unread: b.unread, rules: b.rules.length || b.unread.length ? b.rules.map((r, i) => ({ id: `applied${i}`, ...r })) : [newRule('value')] });
    setScope(b.group === undefined ? innermost : b.group ?? '');
  }, [open]); // eslint-disable-line react-hooks/exhaustive-deps
  const field = el.attributes[CORE]?.field;
  const opt = options.find((o) => (o.group ?? '') === scope) ?? options[0];
  const focus = isSubReport(report) ? report.id : undefined;
  const preview = useQuery({
    queryKey: ['designerPreview', path, fileVersion, report.query ?? null, focus ?? ''],
    queryFn: ({ signal }) => fieldsApi.preview(path, report.query!, signal, focus),
    enabled: open && !!report.query && typeof field === 'string', retry: false, staleTime: 30_000,
  });
  const sample = useMemo(() => (typeof field === 'string' ? querySample(preview.data, field, opt.fields) : null), [preview.data, field, opt.fields.join('|')]); // eslint-disable-line react-hooks/exhaustive-deps
  if (typeof field !== 'string') return null;

  const apply = async (rules: CondRule[]) => {
    setBusy(true);
    try {
      const fmt = el.attributes[CORE]?.['format-string'];
      const compiled = await conditionalApi.compile({ path, field, rules: rules.map(({ id: _, ...r }) => r as ConditionalRule), group: opt.group, groupFields: opt.fields, format: typeof fmt === 'string' ? fmt : '' });
      if (edit({ kind: 'batch', ops: applyOps(report, el, compiled, { rules: rules.map(({ id: _, ...r }) => r as ConditionalRule), group: opt.group }) }) !== false) {
        if (compiled.note) toast(compiled.note);
        onClose();
      }
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setBusy(false);
    }
  };
  return (
    <RulesDialog open={open && ready} title={t('conditional.title', { field })} rules={before.rules} busy={busy} sample={sample}
      scopes={options.map((o) => ({ value: o.group ?? '', label: o.label }))} scope={scope} onScope={setScope}
      notice={before.unread.length > 0 && <>{t('conditional.unread', { names: before.unread.join(', ') })}</>}
      onApply={(r) => void apply(r)} onCancel={onClose} />
  );
}
