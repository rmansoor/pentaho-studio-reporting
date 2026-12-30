/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ArrowDownToLine, Box, Boxes, Database, FileCode2, ListOrdered, Plug, ScrollText, Table2, Workflow } from 'lucide-react';
import type { ReactNode } from 'react';
import type { MenuItem } from '@studio/common/components/ui';
import { sourcesTexts as t } from '../i18n/sources';

/** The data source kinds the Add data source menu offers. */
export type SourceKind = 'sql' | 'metadata' | 'olap' | 'xml' | 'cda' | 'table' | 'sequence' | 'external' | 'script' | 'pdi';

/** Who is asking and what the server has: the same rules as the buttons the menu replaces, plus the CDA plugin. */
export interface AddSourceFlags {
  /** An administrator: adds PDI sources. */
  admin: boolean;
  /** Scripting is allowed and the user is an administrator: adds scriptable sources. */
  scripting: boolean;
  /** The server has the CDA plugin, which runs CDA sources. */
  cda: boolean;
}

const ICON = 'size-3.5 shrink-0';

/**
 * CWBA-1279: the items of the Data tab's one Add data source menu, in groups split by separators: from the server,
 * files and services, kept in the report, administrators. Items for kinds the user can't add aren't there.
 */
export function addSourceItems(flags: AddSourceFlags, pick: (kind: SourceKind) => void): MenuItem[] {
  const item = (kind: SourceKind, label: string, hint: string, icon: ReactNode): MenuItem => ({ label, hint, icon, onSelect: () => pick(kind) });
  const groups: MenuItem[][] = [
    [
      item('sql', t('panel.menuSql'), t('panel.menuSqlHint'), <Database className={ICON} />),
      item('metadata', t('panel.menuMetadata'), t('panel.menuMetadataHint'), <Boxes className={ICON} />),
      item('olap', t('panel.menuOlap'), t('panel.menuOlapHint'), <Box className={ICON} />),
    ],
    [
      item('xml', t('panel.menuXml'), t('panel.menuXmlHint'), <FileCode2 className={ICON} />),
      ...(flags.cda ? [item('cda', t('panel.menuCda'), t('panel.menuCdaHint'), <Plug className={ICON} />)] : []),
    ],
    [
      item('table', t('panel.menuTable'), t('panel.menuTableHint'), <Table2 className={ICON} />),
      item('sequence', t('panel.menuSequence'), t('panel.menuSequenceHint'), <ListOrdered className={ICON} />),
      item('external', t('panel.menuExternal'), t('panel.menuExternalHint'), <ArrowDownToLine className={ICON} />),
    ],
    [
      ...(flags.admin && flags.scripting ? [item('script', t('panel.menuScript'), t('panel.menuScriptHint'), <ScrollText className={ICON} />)] : []),
      ...(flags.admin ? [item('pdi', t('panel.menuPdi'), t('panel.menuPdiHint'), <Workflow className={ICON} />)] : []),
    ],
  ];
  return groups.filter((g) => g.length).flatMap((g, i) => (i ? [{ separator: true }, ...g] : g));
}
