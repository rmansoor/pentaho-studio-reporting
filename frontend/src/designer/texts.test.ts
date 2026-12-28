/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { BundleFile } from './resources';
import {
  addBundle, addKey, addLanguage, bundles, keyChoices, keyProblem, keysOf, languageName, languages, localeOf, removeKey, setText, textOf,
} from './texts';

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const file = (path: string, texts?: Record<string, string>): BundleFile => ({ path, mimeType: 'text/plain', size: 10, ...(texts ? { texts } : {}) });
const inventory = (): BundleFile[] => [
  file('InventoryList.properties', { EntityTitle: 'Corporate Buying Office', reportTitle: 'Detail Inventory Report' }),
  file('InventoryList_en.properties', { EntityTitle: 'Corporate Buying Office' }),
  file('InventoryList_fr.properties', { reportTitle: "Rapport d'Inventaire de Détail" }),
  { path: 'images/logo.png', mimeType: 'image/png', size: 5 },
];

describe('texts per language (RD-10.3)', () => {
  it('groups bundle files by name and language', () => {
    expect(localeOf('InventoryList.properties')).toBe('');
    expect(localeOf('InventoryList_de_AT.properties')).toBe('de_AT');
    const b = bundles(inventory());
    expect([...b.keys()]).toEqual(['InventoryList']);
    expect(b.get('InventoryList')!.map((f) => f.path)).toEqual(['InventoryList.properties', 'InventoryList_en.properties', 'InventoryList_fr.properties']);
    expect(languages(inventory())).toEqual(['en', 'fr']);
    expect(languageName('de')).toBe('German (de)');
    expect(languageName('')).toBe('Default');
    expect(keysOf(b.get('InventoryList')!)).toEqual(['EntityTitle', 'reportTitle']);
  });

  it('falls back to the default text, as the report does', () => {
    const files = bundles(inventory()).get('InventoryList')!;
    expect(textOf(files, 'reportTitle', 'fr')).toBe("Rapport d'Inventaire de Détail");
    expect(textOf(files, 'EntityTitle', 'fr')).toBe('Corporate Buying Office');
    expect(textOf(files, 'reportTitle', 'fr_CA')).toBe("Rapport d'Inventaire de Détail");
  });

  it('edits texts, keys, languages and bundles as entries the save writes', () => {
    let all = inventory();
    const de = addLanguage(all, 'InventoryList', 'de');
    if ('error' in de) throw new Error(de.error);
    all = setText(de, 'InventoryList_de.properties', 'reportTitle', 'Bestandsbericht');
    expect(all.find((f) => f.path === 'InventoryList_de.properties')).toEqual({ path: 'InventoryList_de.properties', mimeType: 'text/plain', size: -1, texts: { reportTitle: 'Bestandsbericht' } });
    // an empty language text removes the key there; the default keeps an empty text
    all = setText(all, 'InventoryList_de.properties', 'reportTitle', '');
    expect(all.find((f) => f.path === 'InventoryList_de.properties')!.texts).toEqual({});
    all = setText(all, 'InventoryList.properties', 'EntityTitle', '');
    const root = () => all.find((f) => f.path === 'InventoryList.properties')!;
    expect(root().texts!.EntityTitle).toBe('');
    all = addKey(all, 'InventoryList', 'warehouse', 'Main warehouse');
    expect(root().texts!.warehouse).toBe('Main warehouse');
    all = removeKey(all, 'InventoryList', 'EntityTitle');
    expect(all.some((f) => f.texts && 'EntityTitle' in f.texts)).toBe(false);
    expect(all.find((f) => f.path === 'images/logo.png')).toEqual(inventory()[3]);

    expect(addLanguage(all, 'InventoryList', 'de')).toEqual({ error: 'The bundle already has German (de)' });
    expect(addLanguage(all, 'InventoryList', 'de-AT')).toHaveProperty('error');
    expect(keyProblem('warehouse', bundles(all).get('InventoryList')!)).toMatch(/already/);
    expect(keyProblem(' x', [])).toMatch(/spaces/);
    expect(keyProblem('a\nb', [])).toMatch(/line breaks/);
    const made = addBundle(all, 'Sales texts.properties');
    if ('error' in made) throw new Error(made.error);
    expect(made.base).toBe('Sales_texts');
    expect(made.files.some((f) => f.path === 'Sales_texts.properties')).toBe(true);
    expect(addBundle(made.files, 'Sales_texts')).toHaveProperty('error');
    // a new key goes into a bundle without a default file too
    const onlyFrench = addKey([file('T_fr.properties', {})], 'T', 'k', 'v');
    expect(onlyFrench.map((f) => f.path)).toEqual(['T.properties', 'T_fr.properties']);
  });

  it('offers bundles and keys to resource elements', () => {
    const b = bundles(inventory());
    const label = { type: 'resource-label', attributes: { [CORE]: { 'resource-identifier': 'InventoryList', value: 'reportTitle' } } };
    expect(keyChoices([label], CORE, 'value', b)).toEqual({
      suggestions: ['EntityTitle', 'reportTitle'], labels: { EntityTitle: 'Corporate Buying Office', reportTitle: 'Detail Inventory Report' },
    });
    expect(keyChoices([label], CORE, 'resource-identifier', b)?.suggestions).toEqual(['InventoryList']);
    expect(keyChoices([{ ...label, type: 'label' }], CORE, 'value', b)).toBeNull();
    expect(keyChoices([{ ...label, type: 'resource-message' }], CORE, 'value', b)).toBeNull();
    expect(keyChoices([{ type: 'resource-label', attributes: {} }], CORE, 'value', b)).toBeNull();
    expect(keyChoices([label], 'other', 'value', b)).toBeNull();
  });
});
