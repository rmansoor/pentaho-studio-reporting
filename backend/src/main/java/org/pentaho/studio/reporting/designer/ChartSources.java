package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.plugin.jfreereport.reportcharts.ChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.ICollectorFunction;
import org.pentaho.plugin.jfreereport.reportcharts.MultiPlotChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.collectors.AbstractCollectorFunction;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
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

  /**
   * Chart properties that are a second name for another one (the engine keeps both setters). The document gives each
   * value once, under the other name: with both, a browser's old value for one would undo an edit made to the other.
   */
  static final java.util.Set<String> SECOND_NAMES = java.util.Set.of( "title", "borderVisible", "barTicksLabelFormat", "barsLabelFont",
    "barsTickLabelFont", "categoryTickLabelFont", "drawBarOutline", "linesDataSource",
    "labelRotation", "categoricalItemLabelRotation", "plotBackgroundPaint" );

  private ChartSources() {
  }

  static boolean secondName( Class<?> expression, String property ) {
    return ChartExpression.class.isAssignableFrom( expression ) && SECOND_NAMES.contains( property );
  }

  /** What the chart dialog needs to know of an expression type: whether it is a chart (and has a second collector) or a collector. */
  static void describe( ObjectNode n, Class<?> expression ) {
    if ( ChartExpression.class.isAssignableFrom( expression ) ) {
      n.put( "chart", "chart" );
      n.put( "secondData", MultiPlotChartExpression.class.isAssignableFrom( expression ) );
    } else if ( isCollector( expression ) ) {
      n.put( "chart", "data" );
    }
  }

  private static boolean isCollector( Class<?> c ) {
    return AbstractCollectorFunction.class.isAssignableFrom( c ) || ICollectorFunction.class.isAssignableFrom( c );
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

  /** RD-8.2: a new chart comes with its type; the type and its values are then checked as an edit's are. */
  static void checkNew( JsonNode element, String where ) {
    if ( TYPE.equals( element.path( "type" ).asText() )
      && !element.path( "attributeExpressions" ).path( AttributeNames.Core.NAMESPACE ).path( AttributeNames.Core.VALUE ).isObject() ) {
      throw new Refused( where + ": a new chart needs a chart type" );
    }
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
    if ( !isCollector( x.getClass() ) ) {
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
      edits.change( x, where, was, cleared( x, was, now ) );
      return x;
    }
    // another type: the engine's defaults, then the values the document gives
    Expression x = edits.create( now, where );
    ObjectNode defaults = DocumentReader.read( x );
    ObjectNode next = defaults.deepCopy();
    if ( now.path( "properties" ).isObject() ) {
      ( (ObjectNode) next.get( "properties" ) ).setAll( (ObjectNode) now.get( "properties" ) );
    }
    edits.change( x, where, defaults, next );
    return x;
  }

  /** A property the edit left out goes back to the engine's default (a number or true/false can't be empty). */
  private static JsonNode cleared( Expression x, JsonNode was, JsonNode now ) {
    JsonNode given = now.path( "properties" );
    ObjectNode next = now.deepCopy();
    JsonNode defaults = null;
    for ( java.util.Iterator<String> it = was.path( "properties" ).fieldNames(); given.isObject() && it.hasNext(); ) {
      String p = it.next();
      if ( given.has( p ) ) {
        continue;
      }
      if ( defaults == null ) {
        try {
          defaults = DocumentReader.read( (Expression) ExpressionRegistry.getInstance().getExpressionMetaData( x.getClass().getName() ).create() ).get( "properties" );
        } catch ( Exception e ) {
          return now; // a type the registry doesn't make: the edit is applied as it is
        }
      }
      if ( defaults.has( p ) ) {
        ( (ObjectNode) next.get( "properties" ) ).set( p, defaults.get( p ) );
      }
    }
    return next;
  }
}
