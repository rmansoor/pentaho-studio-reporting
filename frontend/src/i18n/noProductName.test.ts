/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, it } from 'vitest';

// CWBA-1491 (BR-13): Studio Reporting's texts never name "Helix"; a text that needs the product's name uses {product}
// (the server's brand, studio-common lib/brand), so a white-labelled server shows its own name. Comments may say Helix.
const FILES = import.meta.glob<string>(['./*.ts', './*/*.ts', '!./**/*.test.ts', '!./index.ts'], { query: '?raw', import: 'default', eager: true });

it('no text names Helix', () => {
  expect(Object.keys(FILES).length).toBeGreaterThan(0);
  const found: string[] = [];
  for (const [file, source] of Object.entries(FILES)) {
    source.split('\n').forEach((line: string, i: number) => {
      const code = line.replace(/\/\/.*$/, '').replace(/\/\*.*?\*\//g, '');
      for (const m of code.matchAll(/(['"`])((?:\\.|(?!\1).)*)\1/g)) {
        if (/\bHelix\b/.test(m[2]!)) found.push(`${file}:${i + 1}: ${m[2]}`);
      }
    });
  }
  expect(found).toEqual([]);
});
