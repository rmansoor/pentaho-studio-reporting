package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.plugin.jfreereport.reportcharts.ChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.ICollectorFunction;
import org.pentaho.plugin.jfreereport.reportcharts.collectors.AbstractCollectorFunction;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.extensions.legacy.charts.LegacyChartElementModule;
import org.pentaho.studio.reporting.designer.DocumentApplier.Refused;

/**
 * The parts of a chart element (RD-8.1, CWBA-263): the chart, an expression on the element's value, and its one or two
 * data collectors, expressions held as attribute values ({"$expression": {class, properties}} in the document).
 * <p>
 * An edit changes only the properties that differ, in a copy of the stored expression, so a chart keeps what the web designer
 * doesn't show. Another chart or collector type starts as the engine makes it, and takes the properties the document
 * gives; one left out keeps the engine's default. Types come from the engine's registry, and values follow {@link ExpressionRules}, as for report functions.
 */
final class ChartSources {
  static final String TYPE = "legacy-chart";
  static final String EXPRESSION = "$expression";

  /** How the applier makes a new expression and edits one, with the rules for every expression. */
  interface Edits {
    Expression create( JsonNode type, String where );

    void change( Expression x, String where, JsonNode was, JsonNode now );
  }

  private ChartSources() {
  }

  /** Whether an attribute's value is a chart's data collector. */
  static boolean collector( Element e, String ns, String name ) {
    return TYPE.equals( e.getElementTypeName() ) && LegacyChartElementModule.NAMESPACE.equals( ns )
      && ( LegacyChartElementModule.PRIMARY_DATA_COLLECTOR_FUNCTION_ATTRIBUTE.equals( name )
      || LegacyChartElementModule.SECONDARY_DATA_COLLECTOR_FUNCTION_ATTRIBUTE.equals( name ) );
  }

  /** Whether an attribute's expression is the chart itself. */
  static boolean chart( Element e, String ns, String name ) {
    return TYPE.equals( e.getElementTypeName() ) && AttributeNames.Core.NAMESPACE.equals( ns ) && AttributeNames.Core.VALUE.equals( name );
  }

  /** A collector after an edit; null when the document leaves it out. */
  static Object collector( Object stored, JsonNode was, JsonNode now, String where, Edits edits ) {
    if ( now == null || now.isNull() ) {
      return null;
    }
    if ( !now.path( EXPRESSION ).isObject() ) {
      throw new Refused( where + ": a chart's data comes from a data collector" );
    }
    Expression x = edited( stored, was == null ? null : was.get( EXPRESSION ), now.get( EXPRESSION ), where, edits );
    if ( !( x instanceof AbstractCollectorFunction || x instanceof ICollectorFunction ) ) {
      throw new Refused( where + ": " + x.getClass().getSimpleName() + " isn't a chart's data collector" );
    }
    return x;
  }

  /** The chart expression after an edit. */
  static Expression chart( Expression stored, JsonNode was, JsonNode now, String where, Edits edits ) {
    if ( now == null || !now.isObject() ) {
      throw new Refused( where + ": a chart needs its chart type; delete the element to remove the chart" );
    }
    Expression x = edited( stored, was, now, where, edits );
    if ( !( x instanceof ChartExpression ) ) {
      throw new Refused( where + ": " + x.getClass().getSimpleName() + " isn't a chart type" );
    }
    return x;
  }

  private static Expression edited( Object stored, JsonNode was, JsonNode now, String where, Edits edits ) {
    if ( stored instanceof Expression && was != null && was.path( "class" ).asText().equals( now.path( "class" ).asText() ) ) {
      // a copy: a derived report (the layout's) shares attribute values with the one it was made from
      Expression x = ( (Expression) stored ).getInstance();
      edits.change( x, where, was, now );
      return x;
    }
    // another type: what it shares with the old one first, then the edits. Some properties are two names for one value
    // (title and titleText), so an edit must come after the old value its other name still has
    Expression x = edits.create( now, where );
    JsonNode old = was == null ? null : was.get( "properties" );
    for ( boolean carried : new boolean[] { true, false } ) {
      ObjectNode current = DocumentReader.read( x );
      ObjectNode next = current.deepCopy();
      now.path( "properties" ).fields().forEachRemaining( p -> {
        if ( carried == ( old != null && DocumentApplier.same( old.get( p.getKey() ), p.getValue() ) ) ) {
          ( (ObjectNode) next.get( "properties" ) ).set( p.getKey(), p.getValue() );
        }
      } );
      edits.change( x, where, current, next );
    }
    return x;
  }
}
