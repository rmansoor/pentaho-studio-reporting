import { getJson, pluginApi, postJson } from '@studio/common/lib/api';
import { designerUrl } from '../designer/designerApi';

/** CWBA-262: a saved Quick report converted to a new .prpt for the web Report Designer. */
const url = () => `${pluginApi('report')}/quick-report/conversion`;
export const conversionApi = {
  /** What the converted report won't keep of the saved Quick report; asking changes nothing. */
  notes: (path: string) => getJson<{ notes: string[] }>(`${url()}?path=${encodeURIComponent(path)}`).then((r) => r.notes),
  convert: (path: string, target: string) => postJson<{ path: string }>(url(), { path, target }),
};

/** Where the .prpt goes by default: next to the .xtable, same name. */
export const prptPathFor = (xtablePath: string) => xtablePath.replace(/\.xtable$/i, '') + '.prpt';
export const isPrptPath = (path: string) => /^\/.+\.prpt$/i.test(path.trim());

/**
 * RD-14.5 (CWBA-385): the .prpt a Quick report was converted to, which opening the Quick report leads to; null when it
 * wasn't converted or the .prpt can't be read.
 */
export type MigrationOutcome = 'converted' | 'already' | 'changed_since' | 'target_taken' | 'not_allowed' | 'not_a_report' | 'failed';
export interface MigrationRun {
  dryRun: boolean;
  more: boolean;
  counts: Partial<Record<MigrationOutcome, number>>;
  results: { path: string; outcome: MigrationOutcome; target?: string; message?: string }[];
}
export interface Originals {
  remove: { path: string; target: string; schedules: string[] }[];
  kept: { path: string; reason: string }[];
  confirm: string;
  removed: number;
  message?: string;
}
export const migrationApi = {
  /** An administrator converts every Quick report in a folder and its sub-folders (dryRun: says what would happen). */
  run: (folder: string, dryRun: boolean) => postJson<MigrationRun>(`${pluginApi('report')}/quick-report/migration`, { folder, dryRun }),
  /** "Remove originals": without confirm, the list; with the list's confirm, to the trash. */
  originals: (folder: string, confirm?: string) => postJson<Originals>(`${pluginApi('report')}/quick-report/migration/originals`, confirm ? { folder, confirm } : { folder }),
  target: (path: string) =>
    getJson<{ target: string | null }>(`${pluginApi('report')}/quick-report/migration/target?path=${encodeURIComponent(path)}`).then((r) => r.target ?? null),
};

/** Whether the address asks for the Quick report itself (the backup), not the report it was converted to. */
export const wantsOriginal = (search: string) => new URLSearchParams(search).get('original') === 'true';

/** Where opening this Quick report leads: its converted report's address, or null to open the Quick report as before. */
export async function convertedAddress(path: string | null, search: string, hash: string): Promise<string | null> {
  if (!path || !/\.xtable$/i.test(path) || wantsOriginal(search)) return null;
  try {
    const target = await migrationApi.target(path);
    return target ? designerUrl([target]) + hash : null;
  } catch {
    return null;
  }
}
