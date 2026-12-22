package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.metadata.ElementType;
import org.pentaho.reporting.engine.classic.core.metadata.ElementTypeRegistry;
import org.pentaho.studio.reporting.designer.DocumentApplier.Refused;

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

  /** Refuses a list of field names (a table of contents' levels) with more than ten, or an empty or long one. */
  static void fields( String[] names, String where ) {
    if ( names.length > MAX_LEVELS ) {
      throw new Refused( where + ": at most " + MAX_LEVELS + " fields" );
    }
    for ( String n : names ) {
      if ( n == null || n.isBlank() || n.length() > MAX_FIELD ) {
        throw new Refused( where + ": each entry is a field name of at most " + MAX_FIELD + " characters" );
      }
    }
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
