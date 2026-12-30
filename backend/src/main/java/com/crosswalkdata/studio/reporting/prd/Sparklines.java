/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.FormulaFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.BarSparklineType;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.LineSparklineType;
import org.pentaho.studio.util.Json;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * Sparkline columns (CWBA-99): a numeric column with {@code sparkline: {"type": "bar" | "line", "by": field}} shows, in
 * each total row, a small chart of that group's detail values in row order. With {@code by}, consecutive rows with the
 * same value of that field add up to one point: order lines sorted by date with a month column give one point per
 * month. With {@code options.hideDetails} each group is one row.
 *
 * <p>Compiled to the engine's sparkline elements. The values build up in a row-latched text state per column and
 * group level ({@code "^0<row>^1<earlier points>^2<current point>^3<bucket>^4<group key>"}, where {@code ^} is the
 * control character U+001E, which is taken out of bucket and key values so no value can contain a marker; computed
 * once per row although the engine evaluates functions several times), and the total row's cell is
 * {@code CSVARRAY(points)}, so it stays live in Report Designer. A sparkline keeps its latest {@link #MAX_POINTS}
 * points, which bounds each row's work (the state is rebuilt on every row).</p>
 */
final class Sparklines {
  static final List<String> TYPES = List.of( "bar", "line" );
  /** Points a sparkline keeps (the latest): more would not show in a cell anyway. */
  static final int MAX_POINTS = 200;
  /** The state's field separator, followed by the field's number. */
  private static final String SEP = "CHAR(30)";

  private Sparklines() {
  }

  static boolean has( JsonNode c ) {
    return TYPES.contains( Json.text( c.path( "sparkline" ), "type", "" ) );
  }

  /**
   * The total row cell for a sparkline column.
   *
   * @param keyFields the group fields down to this total's group (empty for the grand total)
   */
  static Element cell( MasterReport report, JsonNode c, int colIdx, String scope, List<String> keyFields, Color color ) {
    String field = Json.required( c, "column" );
    String name = "studio_spark_" + colIdx + "_" + scope;
    if ( !hasExpression( report, CalcColumns.ROW ) ) {
      ItemCountFunction row = new ItemCountFunction();
      row.setName( CalcColumns.ROW );
      report.addExpression( row );
    }
    FormulaFunction state = new FormulaFunction();
    state.setName( name );
    state.setFormula( stateFormula( name, field, Json.text( c.path( "sparkline" ), "by", null ), keyFields ) );
    report.addExpression( state );

    Element e = new Element();
    e.setName( "studio-spark-" + colIdx + "-" + scope );
    e.setElementType( "line".equals( Json.text( c.path( "sparkline" ), "type", "bar" ) ) ? new LineSparklineType() : new BarSparklineType() );
    FormulaExpression v = new FormulaExpression();
    // libsparkline scales bars from the series minimum, so the smallest point would draw as nothing; a leading 0
    // (an empty slot) makes bar heights proportional to the values. Lines keep min-to-max scaling.
    boolean bar = !"line".equals( Json.text( c.path( "sparkline" ), "type", "bar" ) );
    v.setFormula( "=IF(ISTEXT([" + name + "]);CSVARRAY(" + ( bar ? "\"0,\"&" : "" ) + points( name ) + ");NA())" );
    e.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, v );
    e.getStyle().setStyleProperty( ElementStyleKeys.PAINT, color );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 14f );
    return e;
  }

  /** All points: the earlier ones and the current one. */
  static String points( String name ) {
    return "IF(" + part( name, 1 ) + "=\"\";\"\";" + part( name, 1 ) + "&\",\")&" + part( name, 2 );
  }

  /** The state's marker before field i. */
  static String marker( int i ) {
    return SEP + "&\"" + i + "\"";
  }

  static String part( String name, int i ) {
    String s = "[" + name + "]";
    String at = "FIND(" + marker( i ) + ";" + s + ")";
    if ( i == 4 ) {
      return "MID(" + s + ";" + at + "+2;100000)";
    }
    return "MID(" + s + ";" + at + "+2;FIND(" + marker( i + 1 ) + ";" + s + ")-" + at + "-2)";
  }

  /** A value as state text, without the separator character. */
  static String clean( String value ) {
    return "SUBSTITUTE(\"\"&" + value + ";" + SEP + ";\"\")";
  }

  /** At most MAX_POINTS - 1 earlier points (the current one makes MAX_POINTS): drops the oldest when over. */
  static String capped( String list ) {
    String count = "(LEN(" + list + ")-LEN(SUBSTITUTE(" + list + ";\",\";\"\"))+1)";
    return "IF(" + count + ">" + ( MAX_POINTS - 1 ) + ";MID(" + list + ";FIND(\",\";" + list + ")+1;100000);" + list + ")";
  }

  /**
   * The state after this row: in the same group and bucket the current point grows; a new bucket moves the current
   * point to the earlier ones; a new group starts over. Without a bucket field every row is a new bucket.
   */
  static String stateFormula( String name, String field, String by, List<String> keyFields ) {
    String s = "[" + name + "]";
    String row = "[" + CalcColumns.ROW + "]";
    List<String> parts = new ArrayList<>();
    keyFields.forEach( k -> parts.add( "[" + k + "]" ) );
    String key = parts.isEmpty() ? "\"\"" : clean( String.join( "&CHAR(31)&", parts ) );
    String bucket = by == null || by.isEmpty() ? "(\"\"&" + row + ")" : clean( "[" + by + "]" );
    String sameGroup = "AND(ISTEXT(" + s + ");" + part( name, 4 ) + "=" + key + ")";
    String sameBucket = "AND(" + sameGroup + ";" + part( name, 3 ) + "=" + bucket + ")";
    String v = "IF(ISNUMBER([" + field + "]);[" + field + "];0)";
    String earlier = "IF(" + sameBucket + ";" + part( name, 1 ) + ";IF(" + sameGroup + ";" + capped( points( name ) ) + ";\"\"))";
    String current = "IF(" + sameBucket + ";VALUE(" + part( name, 2 ) + ")+" + v + ";" + v + ")";
    String fresh = marker( 0 ) + "&" + row + "&" + marker( 1 ) + "&" + earlier + "&" + marker( 2 ) + "&" + current + "&" + marker( 3 ) + "&"
      + bucket + "&" + marker( 4 ) + "&" + key;
    return "=IF(" + row + "<1;NA();IF(AND(ISTEXT(" + s + ");VALUE(" + part( name, 0 ) + ")=" + row + ");" + s + ";" + fresh + "))";
  }

  /** Checks each sparkline's bucket field against the report's fields. */
  static void check( JsonNode file, java.util.Set<String> fields ) {
    for ( JsonNode c : file.path( "columns" ) ) {
      String by = Json.text( c.path( "sparkline" ), "by", null );
      if ( has( c ) && by != null && !by.isEmpty() && !fields.contains( by ) ) {
        throw new Json.BadRequest( "Sparkline '" + Json.text( c, "caption", Json.text( c, "column", "" ) ) + "': " + by
          + " is not a column of the report" );
      }
    }
  }

  private static boolean hasExpression( MasterReport report, String name ) {
    for ( Expression x : report.getExpressions().getExpressions() ) {
      if ( name.equals( x.getName() ) ) {
        return true;
      }
    }
    return false;
  }
}
