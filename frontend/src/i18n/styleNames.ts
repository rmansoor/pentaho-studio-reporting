/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { texts } from '@studio/common/lib/i18n';
import { styleNames as de } from './de/styleNames';
import { styleNames as es } from './es/styleNames';
import { styleNames as fr } from './fr/styleNames';
import { styleNames as zhCN } from './zh-CN/styleNames';

/**
 * Plain names for the report engine's style properties (CWBA-785 R2), by the engine's style name: the engine's own
 * labels are style-sheet words ("dynamic-height", "h-align"). Styles not here get the engine's label in sentence case.
 */
export const en = {
  'font': 'Font',
  'font-size': 'Font size',
  'font-bold': 'Bold',
  'font-italic': 'Italic',
  'font-underline': 'Underline',
  'font-strikethrough': 'Strikethrough',
  'alignment': 'Horizontal alignment',
  'valignment': 'Vertical alignment',
  'vertical-text-alignment': 'Vertical alignment in the line',
  'text-wrap': 'Wrap text',
  'paint': 'Text color',
  'background-color': 'Background color',
  'line-height': 'Line height',
  'reserved-literal': 'Text shown when it doesn’t fit',
  'trim-text-content': 'Trim spaces',
  'whitespace-collapse': 'Spaces and line breaks',
  'layout': 'Arrange contents',
  'x': 'Left',
  'y': 'Top',
  'min-width': 'Width',
  'min-height': 'Height',
  'visible': 'Visible',
  'dynamic_height': 'Grow to fit content',
  'width': 'Preferred width',
  'height': 'Preferred height',
  'max-width': 'Maximum width',
  'max-height': 'Maximum height',
  'invisible-consumes-space': 'Keep space when hidden',
  'overflow-x': 'Overflow sideways',
  'overflow-y': 'Overflow downwards',
  'bookmark': 'PDF bookmark',
  'anchor-name': 'HTML anchor',
  'href-target': 'Link',
  'href-title': 'Link tooltip',
  'href-html-window': 'Link opens in',
  'display-on-firstpage': 'Show on the first page',
  'display-on-lastpage': 'Show on the last page',
  'repeat-header': 'Repeat on each page',
  'pagebreak-after': 'Page break after',
  'pagebreak-before': 'Page break before',
  'avoid-page-break': 'Keep together on one page',
  'padding-top': 'Padding top',
  'padding-bottom': 'Padding bottom',
  'padding-left': 'Padding left',
  'padding-right': 'Padding right',
};

export const styleNamesTexts = texts(en, { de, es, fr, 'zh-CN': zhCN });
const names = styleNamesTexts;

/** The name the property sheet shows for a style: a plain one when there is one, else the engine's label tidied. */
export function styleLabel(name: string, engineLabel: string | undefined): string {
  if (Object.prototype.hasOwnProperty.call(en, name)) return names(name as keyof typeof en);
  const l = (engineLabel ?? name).replace(/[-_]+/g, ' ').trim();
  return l.charAt(0).toUpperCase() + l.slice(1);
}
