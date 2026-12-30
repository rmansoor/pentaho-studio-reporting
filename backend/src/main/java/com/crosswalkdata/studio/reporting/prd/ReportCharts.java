/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.plugin.jfreereport.reportcharts.AbstractChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.AreaChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.BarChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.BarLineChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.CategoricalChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.LineChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.PieChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.collectors.CategorySetDataCollector;
import org.pentaho.plugin.jfreereport.reportcharts.collectors.PieDataSetCollector;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.extensions.legacy.charts.LegacyChartType;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Charts in reports (CWBA-98): a chart in the report header or in a group's header or footer, bound to that group's
 * rows. Defined in {@code spec.charts}:
 * <pre>
 * {"id": "c1", "type": "bar", "group": 0, "band": "header", "category": "COUNTRY", "measures": ["SALES"],
 *  "series": null, "lineMeasure": null, "title": "Sales by country", "height": 200}
 * </pre>
 * Types: bar, stackedBar, line, area, pie, barLine (bars for {@code measures}, a line for {@code lineMeasure}).
 * {@code group} -1 is the report header (all rows). Compiled to Report Designer's own chart element (legacy charts on
 * JFreeChart): the chart expression is the element's value, the data collector resets at the chart's group and sums
 * rows with the same category, so the chart is the group's rows. It works in every format (vector in PDF, an image in
 * HTML and Excel) and opens in Report Designer as an ordinary chart.
 */
final class ReportCharts {
  static final List<String> TYPES = List.of( "bar", "stackedBar", "line", "area", "pie", "barLine" );
  static final String CHART_NS = "http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0";
  static final int MAX_CHARTS = 20;
  static final int MAX_MEASURES = 6;

  private ReportCharts() {
  }

  /** Report header charts, for the given group (-1) and band. */
  static List<JsonNode> at( JsonNode file, int group, String band ) {
    List<JsonNode> out = new ArrayList<>();
    for ( JsonNode c : file.path( "charts" ) ) {
      if ( c.path( "group" ).asInt( -1 ) == group && band.equals( Json.text( c, "band", "header" ) ) ) {
        out.add( c );
      }
    }
    return out;
  }

  /** Checks every chart against the report's fields; returns the fields a chart may use. */
  static void check( JsonNode file, Set<String> fields ) {
    JsonNode charts = file.path( "charts" );
    if ( charts.size() > MAX_CHARTS ) {
      throw new Json.BadRequest( "A report can have at most " + MAX_CHARTS + " charts" );
    }
    int groups = file.path( "groups" ).size();
    Set<String> ids = new HashSet<>();
    for ( JsonNode c : charts ) {
      String name = Json.text( c, "title", Json.text( c, "id", "chart" ) );
      if ( !ids.add( Json.required( c, "id" ) ) ) {
        throw new Json.BadRequest( "Two charts have the id " + Json.text( c, "id", "" ) );
      }
      if ( !TYPES.contains( Json.text( c, "type", "bar" ) ) ) {
        throw new Json.BadRequest( "Chart '" + name + "': unknown type " + Json.text( c, "type", "" ) );
      }
      int g = c.path( "group" ).asInt( -1 );
      if ( g < -1 || g >= groups ) {
        throw new Json.BadRequest( "Chart '" + name + "': the report has no such group" );
      }
      field( c, "category", fields, name, true );
      field( c, "series", fields, name, false );
      if ( "barLine".equals( Json.text( c, "type", "bar" ) ) ) {
        field( c, "lineMeasure", fields, name, true );
      }
      JsonNode m = c.path( "measures" );
      if ( m.size() == 0 || m.size() > MAX_MEASURES ) {
        throw new Json.BadRequest( "Chart '" + name + "' needs 1 to " + MAX_MEASURES + " measures" );
      }
      for ( JsonNode x : m ) {
        if ( !fields.contains( x.asText() ) ) {
          throw new Json.BadRequest( "Chart '" + name + "': " + x.asText() + " is not a column of the report" );
        }
      }
    }
  }

  private static void field( JsonNode c, String key, Set<String> fields, String name, boolean required ) {
    String f = Json.text( c, key, null );
    if ( f == null || f.isEmpty() ) {
      if ( required ) {
        throw new Json.BadRequest( "Chart '" + name + "' needs a " + ( "category".equals( key ) ? "category column" : "line measure" ) );
      }
      return;
    }
    if ( !fields.contains( f ) ) {
      throw new Json.BadRequest( "Chart '" + name + "': " + f + " is not a column of the report" );
    }
  }

  /** Adds the charts placed in this band; stacks the band's content (block layout) when there are any. */
  static void addTo( Band band, List<JsonNode> charts, JsonNode file, ReportCompiler.Template t ) {
    if ( charts.isEmpty() ) {
      return;
    }
    band.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    for ( JsonNode c : charts ) {
      band.addElement( element( c, file, t ) );
    }
  }

  static Element element( JsonNode c, JsonNode file, ReportCompiler.Template t ) {
    String type = Json.text( c, "type", "bar" );
    int group = c.path( "group" ).asInt( -1 );
    String reset = group < 0 ? null : ReportCompiler.groupName( group );
    List<String> measures = new ArrayList<>();
    c.path( "measures" ).forEach( m -> measures.add( m.asText() ) );
    String series = Json.text( c, "series", null );
    if ( series != null && series.isEmpty() ) {
      series = null;
    }

    Element e = new Element();
    e.setName( "studio-chart-" + Json.required( c, "id" ) );
    e.setElementType( new LegacyChartType() );
    AbstractChartExpression chart;
    Expression data;
    if ( "pie".equals( type ) ) {
      PieChartExpression pie = new PieChartExpression();
      pie.setPieLabelFormat( "{0} ({2})" );
      PieDataSetCollector pc = new PieDataSetCollector();
      pc.setSeriesColumn( new String[] { Json.required( c, "category" ) } );
      pc.setValueColumn( measures.get( 0 ) );
      pc.setResetGroup( reset );
      chart = pie;
      data = pc;
    } else {
      CategoricalChartExpression cat;
      switch ( type ) {
        case "line":
          cat = new LineChartExpression();
          break;
        case "area":
          cat = new AreaChartExpression();
          break;
        case "barLine": {
          BarLineChartExpression bl = new BarLineChartExpression();
          CategorySetDataCollector lines = collector( c, List.of( Json.required( c, "lineMeasure" ) ), null, reset, file );
          e.setAttribute( CHART_NS, "secondary-dataset-expression", lines );
          bl.setLineSeriesColor( new String[] { t.chartColors[ Math.min( measures.size(), t.chartColors.length - 1 ) ] } );
          String lf = format( file, Json.required( c, "lineMeasure" ) );
          if ( lf != null ) {
            bl.setLineTicksLabelFormat( lf );
          }
          cat = bl;
          break;
        }
        default: {
          BarChartExpression bar = new BarChartExpression();
          bar.setStacked( "stackedBar".equals( type ) );
          bar.setDrawBarOutline( false );
          bar.setMaxBarWidth( 0.15 );
          cat = bar;
        }
      }
      cat.setCategoryAxisLabel( caption( file, Json.required( c, "category" ) ) );
      cat.setValueAxisLabel( measures.size() == 1 ? caption( file, measures.get( 0 ) ) : "" );
      cat.setShowGridlines( true );
      // bars and areas are read from zero; an axis starting at the minimum exaggerates differences
      cat.setRangeIncludesZero( true );
      String f = format( file, measures.get( 0 ) );
      if ( f != null ) {
        cat.setRangeTickFormatString( f );
      }
      data = collector( c, measures, series, reset, file );
      chart = cat;
    }
    String title = Json.text( c, "title", "" );
    if ( !title.isEmpty() ) {
      chart.setTitle( title );
    }
    chart.setShowLegend( "pie".equals( type ) || series != null || measures.size() > 1 || "barLine".equals( type ) );
    chart.setSeriesColor( t.chartColors );
    chart.setBackgroundColor( "#ffffff" );
    chart.setShowBorder( false );
    chart.setTitleFont( "SansSerif-BOLD-12" );
    chart.setLabelFont( "SansSerif--9" );
    chart.setLegendFont( "SansSerif--9" );
    e.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, chart );
    e.setAttribute( CHART_NS, "primary-dataset-expression", data );
    float h = (float) Math.max( 80, Math.min( 600, c.path( "height" ).asDouble( 200 ) ) );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, h );
    e.getStyle().setStyleProperty( ElementStyleKeys.PADDING_TOP, 4f );
    e.getStyle().setStyleProperty( ElementStyleKeys.PADDING_BOTTOM, 4f );
    return e;
  }

  /** One series per measure (named by caption), or one per value of the series column (first measure). */
  static CategorySetDataCollector collector( JsonNode c, List<String> measures, String series, String reset, JsonNode file ) {
    CategorySetDataCollector d = new CategorySetDataCollector();
    d.setCategoryColumn( Json.required( c, "category" ) );
    if ( series != null ) {
      d.setSeriesColumn( new String[] { series } );
      d.setValueColumn( new String[] { measures.get( 0 ) } );
    } else {
      d.setValueColumn( measures.toArray( new String[ 0 ] ) );
      d.setSeriesName( measures.stream().map( m -> caption( file, m ) ).toArray( String[]::new ) );
    }
    d.setResetGroup( reset );
    return d;
  }

  /** The caption of a report column or group, else the field name. */
  static String caption( JsonNode file, String field ) {
    for ( String k : new String[] { "columns", "groups" } ) {
      for ( JsonNode x : file.path( k ) ) {
        if ( field.equals( Json.text( x, "column", "" ) ) ) {
          return Json.text( x, "caption", field );
        }
      }
    }
    return field;
  }

  /** The value axis format: the measure column's number format (shares as percent). */
  static String format( JsonNode file, String field ) {
    for ( JsonNode x : file.path( "columns" ) ) {
      if ( field.equals( Json.text( x, "column", "" ) ) ) {
        String f = ReportCompiler.dataFormat( x.path( "format" ), Json.text( x, "dataType", "NUMERIC" ) );
        if ( f == null && CalcColumns.isCalc( x ) ) {
          f = ReportCompiler.calcFormat( x );
        }
        return f == null ? "#,##0" : f;
      }
    }
    return "#,##0";
  }
}
