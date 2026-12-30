/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.metadata.ElementType;
import org.pentaho.reporting.engine.classic.core.metadata.ElementTypeRegistry;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.util.Locale;
import java.util.Set;

/**
 * A table of contents and an index (RD-11.1, CWBA-270), as Report Designer makes them: sub-reports whose rows the
 * engine collects while the report runs (TocReportPreProcessor). A table of contents gets a row per group value of its
 * levels ({@code group-fields}), titled by {@code title-field} or {@code title-formula}, with fields such as
 * {@code item-title}, {@code item-page} and {@code item-index}; an index gets a row per value of {@code data-field} or
 * {@code data-formula}, with {@code item-key} and the pages it is on, {@code item-pages}, joined by
 * {@code index-separator}. Their own layout is edited in their tab, as any sub-report's.
 */
final class TocIndex {
  static final String TOC = "toc";
  static final String INDEX = "index";
  static final Set<String> TYPES = Set.of( TOC, INDEX );
  /** The engine keeps a group value for at most ten levels (group-value-0 to group-value-9). */
  static final int MAX_LEVELS = 10;
  static final int MAX_FIELD = 256;
  static final String DATA = "Filled with the report's entries as it runs; its fields can be placed, its data can't be changed";

  private TocIndex() {
  }

  /** A new one, with the design-time data the engine gives it and Report Designer's defaults. */
  static SubReport create( String type, String where ) {
    try {
      ElementType t = ElementTypeRegistry.getInstance().getElementType( type ).create();
      Object made = t.create();
      if ( !( made instanceof SubReport ) ) {
        throw new Refused( where + ": the report engine has no " + type + " element" );
      }
      t.configureDesignTimeDefaults( (SubReport) made, Locale.getDefault() );
      return (SubReport) made;
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( where + ": the report engine has no " + type + " element" );
    }
  }

  /** A table of contents' levels, trimmed: at most ten field names, none empty or long. */
  static String[] fields( String[] names, String where ) {
    if ( names.length > MAX_LEVELS ) {
      throw new Refused( where + ": at most " + MAX_LEVELS + " fields" );
    }
    String[] out = new String[ names.length ];
    for ( int i = 0; i < names.length; i++ ) {
      String n = names[ i ] == null ? "" : names[ i ].trim();
      if ( n.isEmpty() || n.length() > MAX_FIELD ) {
        throw new Refused( where + ": each entry is a field name of at most " + MAX_FIELD + " characters" );
      }
      out[ i ] = n;
    }
    return out;
  }

  /**
   * Its data is the engine's: the rows it collects while the report runs replace its data source, so the data source,
   * query and limits stay as they are (a new one keeps those the engine gave it).
   */
  static void keepData( AbstractReportDefinition report, String id, JsonNode before, JsonNode after ) {
    boolean fresh = before.isMissingNode() || before.isEmpty();
    for ( String f : new String[] { "dataSources", "query", "queryLimit", "queryTimeout" } ) {
      JsonNode a = after.get( f );
      if ( a == null || a.equals( before.get( f ) ) ) {
        continue;
      }
      if ( fresh && "query".equals( f ) && a.asText().equals( report.getQuery() ) ) {
        continue;
      }
      throw new Refused( id + ": a " + ( TOC.equals( after.path( "type" ).asText() ) ? "table of contents" : "index" )
        + " gets its rows from the report as it runs; its data source and query can't be changed" );
    }
  }
}
