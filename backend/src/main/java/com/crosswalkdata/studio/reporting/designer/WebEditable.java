/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import java.util.Map;
import java.util.Set;

/**
 * What the web designer can edit today (RD-0.6, CWBA-228). Everything else in a report is shown read-only, kept
 * exactly as it is when saved, and offered for editing in Report Designer; each entry names the story that brings
 * its editor, so the list shrinks as the designer grows.
 */
public final class WebEditable {
  /** Element types the designer edits: the bands and sections, and the palette's basic elements (RD-1.3). */
  static final Set<String> ELEMENTS = Set.of(
    "master-report", "sub-report", "relational-group", "group-data-body", "sub-group-body",
    "page-header", "page-footer", "report-header", "report-footer", "group-header", "group-footer",
    "details-header", "details-footer", "itemband", "no-data-band", "watermark", "band",
    "label", "text-field", "number-field", "date-field", "message", "content", "content-field",
    "rectangle", "ellipse", "horizontal-line", "vertical-line", ChartSources.TYPE,
    "simple-barcodes", "bar-sparkline", "line-sparkline", "pie-sparkline", "survey-scale",
    // RD-10.3 (CWBA-269): texts from the report's resource bundles
    "resource-label", "resource-field", "resource-message",
    // RD-11.1 (CWBA-270): a table of contents and an index, sub-reports the engine fills from the report's data
    TocIndex.TOC, TocIndex.INDEX );

  /**
   * The palette (RD-1.3, CWBA-232): the types a report can gain on the web, in Report Designer's palette order.
   * Sub-reports and the read-only types come with their own stories.
   */
  public static final java.util.List<String> PALETTE = java.util.List.of(
    "label", "text-field", "number-field", "date-field", "message", "content", "content-field",
    "rectangle", "ellipse", "horizontal-line", "vertical-line", "band", ChartSources.TYPE,
    "simple-barcodes", "bar-sparkline", "line-sparkline", "pie-sparkline", "survey-scale",
    "resource-label", "resource-field", "resource-message" );

  /** Types an element can be morphed between (RD-1.6): the palette's, except bands. */
  public static final java.util.Set<String> MORPHABLE = java.util.Set.of(
    "label", "text-field", "number-field", "date-field", "message", "content", "content-field",
    "rectangle", "ellipse", "horizontal-line", "vertical-line" );

  /** Read-only element types and when they become editable. */
  static final Map<String, String> LATER = Map.ofEntries(
    Map.entry( "community-chart", "this kind of chart" ) );

  private WebEditable() {
  }

  /** Why an element type is read-only on the web, or null when the designer edits it. */
  public static String elementReason( String type ) {
    if ( ELEMENTS.contains( type ) ) {
      return null;
    }
    if ( type.startsWith( "crosstab" ) ) {
      return "Crosstabs are edited on the web from the crosstab designer (RD-9)";
    }
    String later = LATER.get( type );
    return later != null ? "Editing " + later + " comes in a later release" : "This element type isn't edited on the web yet";
  }

  /**
   * Attributes the web designer shows but doesn't change (RD-2.1): they put raw HTML or script into the report's HTML
   * output, where whoever views the report would run it. Reports that already have them keep them as they are.
   */
  public static String attributeReason( String namespace, String name ) {
    // review of #49: an allow-list, not a block-list; the rest of html (event handlers, raw content, append-header,
    // append-body, image maps...) puts markup or script into the HTML output
    if ( namespace != null && namespace.endsWith( "/html" ) && !HTML_EDITABLE.contains( name ) ) {
      return "Puts raw HTML or script into the report's HTML output; edit it in Report Designer";
    }
    // RD-2.6: other outputs' code: PDF JavaScript, Swing actions (classes), Excel cell formulas
    if ( namespace != null && ( namespace.endsWith( "/pdf" ) || namespace.endsWith( "/swing" ) ) ) {
      return "Puts script or code into the report's " + namespace.substring( namespace.lastIndexOf( '/' ) + 1 ) + " output; edit it in Report Designer";
    }
    // RD-13.1: the approved transformation versions change only when an administrator saves a PDI data source
    if ( KettleSources.NAMESPACE.equals( namespace ) ) {
      return "Records the PDI transformations an administrator approved; it changes when an administrator saves a PDI data source";
    }
    if ( namespace != null && namespace.endsWith( "/excel" ) && "formula".equals( name ) ) {
      return "Puts a formula into the report's spreadsheet cells; edit it in Report Designer";
    }
    return null;
  }

  /** The html attributes the web designer edits: plain text the HTML writer escapes. */
  static final Set<String> HTML_EDITABLE = Set.of( "alt", "class", "name", "title", "xml-id" );

  /** Why a data source is read-only on the web; every type is until its editor (RD-3); restricted types say so. */
  public static String dataSourceReason( String className ) {
    String restricted = DesignerMetadata.restriction( className );
    return restricted != null ? restricted : "The web designer doesn't run this type of data source; edit it in Report Designer";
  }
}
