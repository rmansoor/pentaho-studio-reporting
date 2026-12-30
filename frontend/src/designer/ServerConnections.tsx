/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Search } from 'lucide-react';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Button, cx, toast } from '@studio/common/components/ui';
import { SourcesChanged, sourcesApi, type SourcesInfo } from '@studio/common/lib/api';
import { sourcesTexts as t } from '../i18n/sources';

/** The sources answer with each SQL connection's database type (CWBA-1280). */
export type SourcesWithTypes = SourcesInfo & { types?: Record<string, string> };

/**
 * CWBA-1280: the server's connections to pick from, searchable, each with its database type. Report authors see the
 * connections approved for reports; administrators see all of them, can approve one in place (the same list as the
 * Approved data sources dialog and the Connections page), and choose it once approved.
 */
export function ServerConnections({ info, loading, value, disabled, onPick }: {
  info: SourcesWithTypes | undefined;
  loading: boolean;
  value: string;
  disabled: boolean;
  onPick: (name: string) => void;
}) {
  const client = useQueryClient();
  const [filter, setFilter] = useState('');
  const [approving, setApproving] = useState<string | null>(null);
  const approved = info?.approved.sql ?? [];
  const isApproved = (name: string) => approved.some((a) => a.name === name);
  const names = [...approved.map((a) => a.name), ...(info?.admin ? (info.candidates?.sql ?? []).filter((n) => !isApproved(n)) : [])];
  const label = (name: string) => approved.find((a) => a.name === name)?.label || name;
  const f = filter.trim().toLowerCase();
  const shown = names.filter((n) => !f || n.toLowerCase().includes(f) || label(n).toLowerCase().includes(f) || (info?.types?.[n] ?? '').toLowerCase().includes(f));
  const approve = async (name: string) => {
    if (!info) return;
    setApproving(name);
    try {
      // CWBA-1283: saved from the version shown; when someone else saved meanwhile, added once more to their list
      const add = (list: SourcesInfo['approved']) => (list.sql.some((a) => a.name === name) ? list : { ...list, sql: [...list.sql, { name, label: name }] });
      let saved: SourcesInfo['approved'];
      try {
        saved = await sourcesApi.save(add(info.approved), info.version);
      } catch (e) {
        if (!(e instanceof SourcesChanged)) throw e;
        try {
          saved = await sourcesApi.save(add(e.approved), e.version);
        } catch (again) {
          throw again instanceof SourcesChanged ? new Error(t('sql.changedTryAgain')) : again;
        }
      }
      client.setQueryData<SourcesWithTypes>(['report-sources'], (old) => (old ? { ...old, approved: saved } : old));
      await client.invalidateQueries({ queryKey: ['report-sources'] });
      onPick(name);
    } catch (e) {
      toast((e as Error).message, 'error');
    } finally {
      setApproving(null);
    }
  };
  if (loading) return <p className="text-xs text-ink-soft">{t('sql.loadingConnections')}</p>;
  if (!names.length) return <p role="note" className="text-xs text-ink-soft">{t('sql.noneApproved')}</p>;
  return (
    <div className="flex flex-col gap-1">
      {names.length > 5 && (
        <label className="relative">
          <Search size={13} className="pointer-events-none absolute left-2 top-2 text-ink-faint" />
          <input aria-label={t('sql.searchConnections')} className="h-7 w-full rounded-md border border-line bg-surface pl-7 pr-2 text-sm" placeholder={t('sql.searchConnections')}
            value={filter} onChange={(e) => setFilter(e.target.value)} />
        </label>
      )}
      <ul role="listbox" aria-label={t('sql.serverConnections')} className="flex max-h-64 flex-col overflow-auto rounded-md border border-line">
        {shown.map((name) => {
          const ok = isApproved(name);
          const selected = name === value;
          return (
            <li key={name} role="option" aria-selected={selected} aria-disabled={!ok || disabled}
              onClick={() => { if (ok && !disabled) onPick(name); }}
              className={cx('flex items-center gap-2 border-b border-line px-2 py-1.5 text-sm last:border-b-0',
                selected ? 'bg-accent-soft font-medium text-accent-strong' : ok && !disabled ? 'cursor-pointer hover:bg-sunken' : 'text-ink-soft')}>
              <span className="min-w-0 flex-1">
                <span className="block truncate">{label(name)}</span>
                <span className="block truncate text-xs text-ink-faint">{info?.types?.[name] || t('sql.typeUnknown')}{!ok && ` · ${t('sql.notInReports')}`}</span>
              </span>
              {!ok && (
                <Button size="sm" variant="ghost" disabled={disabled || approving !== null} onClick={(e) => { e.stopPropagation(); void approve(name); }}>
                  {approving === name ? t('sql.approving') : t('sql.approveForReports')}
                </Button>
              )}
            </li>
          );
        })}
        {!shown.length && <li className="px-2 py-1.5 text-xs text-ink-soft">{t('sql.noMatch')}</li>}
      </ul>
    </div>
  );
}
