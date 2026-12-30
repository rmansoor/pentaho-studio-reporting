/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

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
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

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

  /** RD-8.4: the formula expression a chart property may be worked out by (the engine's AbstractChartExpression runs only these). */
  static final String FORMULA = "org.pentaho.reporting.engine.classic.core.function.FormulaExpression";
  /** RD-8.4: the chart's own property that holds the formulas. */
  static final String FORMULAS = "expressionMap";
  /** Properties a formula never works out: the chart's data plumbing and its formulas. */
  static final java.util.Set<String> NOT_COMPUTED = java.util.Set.of( FORMULAS, "dataSource", "secondaryDataSet", "name", "dependencyLevel" );

  private ChartSources() {
  }

  /**
   * RD-8.4: why a formula may not work out this property of a chart, or null. Only plain values the engine sets from
   * text: never a script, an image or other resource the server fetches, a property that is itself a formula, or one
   * of the chart's data names.
   */
  static String formulaTargetReason( Expression chart, String property ) {
    if ( !( chart instanceof ChartExpression ) ) {
      return "only a chart's properties are worked out by formulas here";
    }
    if ( property == null || property.isBlank() || NOT_COMPUTED.contains( property ) ) {
      return "a formula can't work out " + property;
    }
    String risk = formulaRisk( chart, property );
    if ( risk != null ) {
      return risk;
    }
    Class<?> type;
    try {
      type = new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility( chart ).getPropertyType( property );
    } catch ( Exception e ) {
      return "the chart has no property " + property;
    }
    if ( type == null ) {
      return "the chart has no property " + property;
    }
    boolean plain = type.isPrimitive() || type == String.class || Number.class.isAssignableFrom( type ) || type == Boolean.class
      || type == java.awt.Color.class || type == java.awt.Font.class || type.isEnum();
    if ( !plain ) {
      return property + " (" + type.getSimpleName() + ") can't be worked out by a formula";
    }
    return null;
  }

  /**
   * RD-8.4: properties no formula may work out in any report, whoever made it, as the preview runs it: a script, an
   * image or other resource the server fetches (an address worked out then can't be checked), and a formula's own text.
   */
  static String formulaRisk( Expression chart, String property ) {
    if ( ExpressionRules.SCRIPT.contains( property ) ) {
      return "a formula can't work out the chart's script";
    }
    String lower = property.toLowerCase( java.util.Locale.ROOT );
    if ( lower.endsWith( "formula" ) || lower.endsWith( "script" ) ) {
      return property + " is a formula or script already; it can't be worked out by another";
    }
    org.pentaho.reporting.engine.classic.core.metadata.ExpressionPropertyMetaData meta = null;
    try {
      meta = ExpressionRegistry.getInstance().getExpressionMetaData( chart.getClass().getName() ).getPropertyDescription( property );
    } catch ( Exception ignored ) {
      // no metadata: decided by the name and, on the web, the type
    }
    if ( meta != null && ( "Formula".equalsIgnoreCase( meta.getPropertyRole() ) || ImageValues.ROLE.equals( meta.getPropertyRole() ) ) ) {
      return property + " can't be worked out by a formula (" + meta.getPropertyRole().toLowerCase( java.util.Locale.ROOT ) + ")";
    }
    if ( lower.contains( "image" ) ) {
      return property + " can't be worked out by a formula: the server fetches images";
    }
    return null;
  }

  /** RD-8.4: why a formula expression may not work out a chart property, or null: a FormulaExpression whose formula passes the web's rules. */
  static String formulaReason( Expression chart, String property, Object expression ) {
    String why = formulaTargetReason( chart, property );
    if ( why != null ) {
      return why;
    }
    if ( expression == null || !FORMULA.equals( expression.getClass().getName() ) ) {
      return property + " is worked out by a formula expression only";
    }
    Object text;
    try {
      text = new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility( expression ).getProperty( "formula" );
    } catch ( Exception e ) {
      return property + ": its formula can't be read";
    }
    String problem = DesignerFormulas.problem( text == null ? null : String.valueOf( text ) );
    if ( problem != null ) {
      return property + ": " + problem;
    }
    if ( text == null || String.valueOf( text ).isBlank() ) {
      return property + ": the formula is empty";
    }
    return null;
  }

  /**
   * RD-8.4: applies the edited formulas of a chart's properties ({"class": ..., "$map": {property: {"$expression":
   * {"class": FormulaExpression, "properties": {"formula": "=..."}}}}}). A formula that didn't change is kept as it
   * is, checked or not (a report from Report Designer keeps its own); an added or changed one is checked.
   */
  static void formulas( Expression chart, JsonNode was, JsonNode now, String where ) {
    if ( !( chart instanceof org.pentaho.plugin.jfreereport.reportcharts.AbstractChartExpression ) ) {
      throw new Refused( where + ": " + FORMULAS + " can't be edited here" );
    }
    org.pentaho.plugin.jfreereport.reportcharts.AbstractChartExpression c = (org.pentaho.plugin.jfreereport.reportcharts.AbstractChartExpression) chart;
    JsonNode before = was == null ? null : was.path( "$map" );
    JsonNode after = now == null || now.isNull() ? null : now.get( "$map" );
    if ( now != null && !now.isNull() && ( after == null || !after.isObject() ) ) {
      throw new Refused( where + ": " + FORMULAS + " is a map of property formulas" );
    }
    java.util.Set<String> names = new java.util.LinkedHashSet<>();
    if ( before != null ) {
      before.fieldNames().forEachRemaining( names::add );
    }
    if ( after != null ) {
      after.fieldNames().forEachRemaining( names::add );
    }
    if ( after != null && after.size() > 100 ) {
      throw new Refused( where + ": at most 100 property formulas" );
    }
    for ( String p : names ) {
      JsonNode b = before == null ? null : before.get( p );
      JsonNode a = after == null ? null : after.get( p );
      if ( java.util.Objects.equals( b, a ) ) {
        continue;
      }
      if ( a == null || a.isNull() ) {
        c.removeExpression( p );
        continue;
      }
      JsonNode x = a.path( EXPRESSION );
      if ( !FORMULA.equals( x.path( "class" ).asText() ) ) {
        throw new Refused( where + ": " + FORMULAS + ": " + p + " is worked out by a formula expression only" );
      }
      JsonNode text = x.path( "properties" ).path( "formula" );
      // the document gives a formula expression's other values too: they may only be what the engine starts with
      JsonNode defaults = DocumentReader.read( new org.pentaho.reporting.engine.classic.core.function.FormulaExpression() ).path( "properties" );
      for ( java.util.Iterator<String> it = x.path( "properties" ).fieldNames(); it.hasNext(); ) {
        String k = it.next();
        if ( !k.equals( "formula" ) && !x.path( "properties" ).get( k ).equals( defaults.get( k ) ) ) {
          throw new Refused( where + ": " + FORMULAS + ": " + p + ": only its formula is set on the web" );
        }
      }
      org.pentaho.reporting.engine.classic.core.function.FormulaExpression f = new org.pentaho.reporting.engine.classic.core.function.FormulaExpression();
      f.setFormula( text.isTextual() ? text.asText() : null );
      String why = formulaReason( chart, p, f );
      if ( why != null ) {
        throw new Refused( where + ": " + FORMULAS + ": " + why );
      }
      c.addExpression( p, f );
    }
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
