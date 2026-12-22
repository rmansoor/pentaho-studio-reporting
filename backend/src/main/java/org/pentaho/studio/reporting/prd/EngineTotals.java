package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.GroupCountFunction;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Exact totals in the engine (CWBA-522 phase 2): the subtotal and grand total of an average or a distinct count (see
 * {@link ReportCompiler#exactTotal}) are the database's own figure over the rows each group covers, as in the
 * browser (totalsQueries in pentaho-studio-common) and in {@code ReportExecutor}.
 * <p>
 * Each footer level gets one extra Metadata query per such column, in the report's own data source: the report's
 * query with its filters and prompt parameters, selecting only that column, plus a filter on each group field down
 * to the level whose parameter is named after the field. The footer cell runs it with SINGLEVALUEQUERY, so the
 * engine fills those parameters from the footer's row, which holds the group's values. Everything is stock engine,
 * so a saved .prpt does the same on any server.
 * <p>
 * At most {@link #GROUP_LIMIT} groups per level ask the database; past that, totals stay empty. None at all with a
 * filter on an aggregated value (a coarser grouping would choose other rows), and none for a level whose group fields
 * aren't text or numbers (dates can't be query parameters here). A group whose value is empty gets none either.
 */
final class EngineTotals {
  /** Groups per level whose exact totals are asked for; later groups' stay empty. */
  static final int GROUP_LIMIT = 100;
  private static final List<String> PARAM_TYPES = Arrays.asList( "STRING", "NUMERIC" );

  private EngineTotals() {
  }

  /**
   * Whether MQL keeps a selection's aggregation when the data source reads it back: only the field's own default
   * or one the model lists for it (pentaho-metadata QueryXmlHelper; others are dropped without an error).
   */
  static <A> boolean kept( A aggregation, A fieldDefault, List<A> listed ) {
    return aggregation == null || aggregation.equals( fieldDefault ) || listed != null && listed.contains( aggregation );
  }

  /** The query name for a column's exact total at a footer level ({@code group} null: the grand total). */
  static String queryName( String group, JsonNode c ) {
    return "studio-total|" + ( group == null ? "report" : group ) + "|" + Json.text( c, "column", "" ) + "|"
      + Json.text( c, "aggregation", "NONE" );
  }

  /**
   * Adds the queries to the report's data source.
   *
   * @param base the report's query with this run's values, before any sort is added
   * @param mql  turns a query into MQL with its prompts as parameters
   * @param add  adds a named query to the report's data source
   */
  static void register( JsonNode file, JsonNode base, Function<JsonNode, String> mql, BiConsumer<String, String> add ) {
    List<JsonNode> exact = new ArrayList<>();
    List<String> seen = new ArrayList<>();
    for ( JsonNode c : file.path( "columns" ) ) {
      String k = queryName( null, c );
      if ( ReportCompiler.exactTotal( c ) && !seen.contains( k ) ) {
        seen.add( k );
        exact.add( c );
      }
    }
    if ( exact.isEmpty() || ReportCrosstab.isCrosstab( file ) ) {
      return;
    }
    for ( JsonNode f : base.path( "filters" ) ) {
      if ( !"NONE".equals( Json.text( f, "aggregation", "NONE" ) ) ) {
        return;
      }
    }
    List<JsonNode> groups = new ArrayList<>();
    file.path( "groups" ).forEach( groups::add );
    for ( int d = -1; d < groups.size(); d++ ) {
      boolean grand = d < 0;
      if ( grand ? !file.path( "options" ).path( "showGrandTotal" ).asBoolean( true )
        : !groups.get( d ).path( "showSummary" ).asBoolean( true ) ) {
        continue;
      }
      if ( !paramsFit( groups, d ) ) {
        continue;
      }
      for ( JsonNode c : exact ) {
        ObjectNode q = base.deepCopy();
        q.putArray( "columns" ).addObject().put( "column", Json.text( c, "column", "" ) )
          .put( "aggregation", Json.text( c, "aggregation", "NONE" ) );
        q.putArray( "sorts" );
        q.put( "distinct", false );
        q.remove( "limit" );
        ArrayNode filters = q.withArray( "filters" );
        for ( int k = 0; k <= d; k++ ) {
          JsonNode g = groups.get( k );
          String field = Json.required( g, "column" );
          // the parameter takes the group's value from the footer's row; the value here is only its default
          filters.addObject().put( "column", field ).put( "op", "EQUAL" ).put( "combine", "AND" ).put( "param", field )
            .putArray( "values" ).add( "NUMERIC".equals( Json.text( g, "dataType", "" ) ) ? "0" : "" );
        }
        String text = mql.apply( q );
        if ( text != null ) {
          add.accept( queryName( grand ? null : ReportCompiler.groupName( d ), c ), text );
        }
      }
    }
  }

  private static boolean paramsFit( List<JsonNode> groups, int depth ) {
    for ( int k = 0; k <= depth; k++ ) {
      if ( !PARAM_TYPES.contains( Json.text( groups.get( k ), "dataType", "" ) ) ) {
        return false;
      }
    }
    return true;
  }

  /** Whether the report's data source holds this column's exact total for the level. */
  static boolean has( MasterReport report, String group, JsonNode c ) {
    DataFactory df = report.getDataFactory();
    return df != null && Arrays.asList( df.getQueryNames() ).contains( queryName( group, c ) );
  }

  /** The footer cell: the database's figure for this group (or the report), empty past {@link #GROUP_LIMIT}. */
  static Element cell( MasterReport report, String group, JsonNode c, String name ) {
    String query = "SINGLEVALUEQUERY(\"" + queryName( group, c ) + "\"; \"" + Json.text( c, "column", "" ) + "\")";
    String formula = query;
    if ( group != null ) {
      String counter = "studio_" + group + "_instances";
      if ( report.getExpressions().get( counter ) == null ) {
        GroupCountFunction n = new GroupCountFunction();
        n.setName( counter );
        n.setGroup( group );
        report.addExpression( n );
      }
      formula = "IF([" + counter + "] <= " + GROUP_LIMIT + "; " + query + "; \"\")";
    }
    FormulaExpression v = new FormulaExpression();
    v.setName( name );
    v.setFormula( "=" + formula );
    Element e = new Element();
    e.setElementType( new NumberFieldType() );
    e.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, v );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.NULL_VALUE, "" );
    return e;
  }
}
