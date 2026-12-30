/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.BarSparklineType;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.LineSparklineType;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-99: sparkline columns in total rows. */
class SparklinesTest {
  static final String[] PRODUCTS = { "Cars", "Planes", "Ships" };

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static double sales( int p, int month ) {
    return p == 0 ? 100 * month : p == 1 ? 1300 - 100 * month : ( month % 2 == 0 ? 500 : 200 );
  }

  static ObjectNode spec( String type, boolean hideDetails ) {
    return (ObjectNode) Json.parse( "{\"kind\":\"report\",\"title\":\"Trend\","
      + "\"groups\":[{\"id\":\"g0\",\"column\":\"P\",\"caption\":\"Product line\",\"showSummary\":true}],"
      + "\"columns\":[{\"id\":\"m\",\"column\":\"M\",\"caption\":\"Month\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"SUM\",\"summary\":\"SUM\"},"
      + "{\"id\":\"t\",\"column\":\"S\",\"caption\":\"Trend\",\"dataType\":\"NUMERIC\",\"aggregation\":\"SUM\",\"summary\":\"NONE\",\"sparkline\":{\"type\":\"" + type + "\"}}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"P\"},{\"column\":\"M\"},{\"column\":\"S\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true,\"hideDetails\":" + hideDetails + "}}" );
  }

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "P", "M", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( int p = 0; p < PRODUCTS.length; p++ ) {
      for ( int month = 1; month <= 12; month++ ) {
        m.addRow( new Object[] { PRODUCTS[ p ], String.format( "2005-%02d", month ), sales( p, month ) } );
      }
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  static Element find( Band b, Class<?> type ) {
    for ( int i = 0; i < b.getElementCount(); i++ ) {
      Element e = b.getElement( i );
      if ( type.isInstance( e.getElementType() ) ) {
        return e;
      }
      if ( e instanceof Band ) {
        Element x = find( (Band) e, type );
        if ( x != null ) {
          return x;
        }
      }
    }
    return null;
  }

  /** Adds a text cell with the sparkline's own value list next to it, then reads the CSV export. */
  static List<String> valuesPerTotal( MasterReport r, String scope ) throws Exception {
    Band footer = ( (RelationalGroup) r.getRootGroup() ).getFooter();
    Element probe = new Element();
    probe.setElementType( new TextFieldType() );
    FormulaExpression f = new FormulaExpression();
    f.setFormula( "=\"VALUES:\"&" + Sparklines.points( "studio_spark_2_" + scope ) );
    probe.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, f );
    probe.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_WIDTH, 2000f );
    probe.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    probe.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_HEIGHT, 12f );
    ( (Band) footer.getElement( 0 ) ).addElement( probe );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    List<String> found = new ArrayList<>();
    // a long list wraps in its cell: read across the line breaks
    Pattern.compile( "VALUES:([0-9.,\\s]+)" ).matcher( out.toString( StandardCharsets.UTF_8 ).replace( "\"", "" ) ).results()
      .forEach( m -> found.add( normalize( m.group( 1 ).replaceAll( "\\s+", "" ).replaceAll( ",$", "" ) ) ) );
    return found;
  }

  /** "100.0,200.0" -> "100,200" */
  static String normalize( String csv ) {
    List<String> out = new ArrayList<>();
    for ( String x : csv.split( "," ) ) {
      double d = Double.parseDouble( x );
      out.add( d == Math.rint( d ) ? String.valueOf( (long) d ) : String.valueOf( d ) );
    }
    return String.join( ",", out );
  }

  static String expected( int p ) {
    List<String> v = new ArrayList<>();
    for ( int month = 1; month <= 12; month++ ) {
      v.add( String.valueOf( (long) sales( p, month ) ) );
    }
    return String.join( ",", v );
  }

  @Test
  void eachProductsTotalRowHasItsMonthlyTrend() throws Exception {
    MasterReport r = report( spec( "bar", false ) );
    assertTrue( find( ( (RelationalGroup) r.getRootGroup() ).getFooter(), BarSparklineType.class ) != null, "bar sparkline in the product total row" );
    List<String> vals = valuesPerTotal( r, ReportCompiler.groupName( 0 ) );
    assertEquals( List.of( expected( 0 ), expected( 1 ), expected( 2 ) ), vals, "12 monthly values per product, in month order" );
  }

  @Test
  void lineSparklineAndOnlyTotalRowsRenderInPdfAndHtml() throws Exception {
    MasterReport r = report( spec( "line", true ) );
    assertTrue( find( ( (RelationalGroup) r.getRootGroup() ).getFooter(), LineSparklineType.class ) != null );
    ByteArrayOutputStream h = new ByteArrayOutputStream();
    InlineHtml.stream( r, h );
    String html = h.toString( StandardCharsets.UTF_8 );
    // one image per product total and one for the grand total; no month rows
    assertEquals( PRODUCTS.length + 1, Pattern.compile( "<img[^>]+data:image/png" ).matcher( html ).results().count() );
    assertFalse( html.contains( "2005-03" ), "detail rows hidden" );
    assertTrue( html.contains( "Cars total" ) && html.contains( "Grand total" ) );
    ByteArrayOutputStream pdf = new ByteArrayOutputStream();
    org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil.createPDF( report( spec( "line", true ) ), pdf );
    assertTrue( pdf.size() > 1000 );
  }

  @Test
  void rowsInTheSameBucketAddUpToOnePoint() throws Exception {
    ObjectNode s = spec( "bar", false );
    ( (ObjectNode) s.path( "columns" ).get( 2 ).path( "sparkline" ) ).put( "by", "M" );
    DefaultTableModel m = new DefaultTableModel( new Object[] { "P", "M", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( int p = 0; p < PRODUCTS.length; p++ ) {
      for ( int month = 1; month <= 12; month++ ) {
        // each month in two halves (two order lines)
        m.addRow( new Object[] { PRODUCTS[ p ], String.format( "2005-%02d", month ), sales( p, month ) / 2 } );
        m.addRow( new Object[] { PRODUCTS[ p ], String.format( "2005-%02d", month ), sales( p, month ) / 2 } );
      }
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, s, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    assertEquals( List.of( expected( 0 ), expected( 1 ), expected( 2 ) ), valuesPerTotal( r, ReportCompiler.groupName( 0 ) ),
      "12 monthly points per product from 24 rows" );
  }

  @Test
  void grandTotalTrendCoversAllRows() throws Exception {
    List<String> vals = valuesPerTotal( report( spec( "bar", false ) ), "total" );
    // the probe sits in the group footer, so it reads the report-wide state at each product's end: it keeps growing
    assertEquals( 3, vals.size() );
    assertEquals( expected( 0 ) + "," + expected( 1 ) + "," + expected( 2 ), vals.get( 2 ) );
  }

  static MasterReport report( JsonNode spec, Object[][] rows ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "P", "M", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( Object[] row : rows ) {
      m.addRow( row );
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  /** Review of #14: group and bucket values that contain the state's own markers. */
  @Test
  void valuesContainingTheStateMarkersKeepTheirPoints() throws Exception {
    ObjectNode s = spec( "bar", false );
    ( (ObjectNode) s.path( "columns" ).get( 2 ).path( "sparkline" ) ).put( "by", "M" );
    String[] products = { "Hammer #4", "#0#1#2#3#4#5 \u001e4 Nails" };
    List<Object[]> rows = new ArrayList<>();
    for ( String p : products ) {
      for ( int month = 1; month <= 3; month++ ) {
        String bucket = "week #" + month + " #4 \u001e" + month;
        rows.add( new Object[] { p, bucket, 10.0 * month } );
        rows.add( new Object[] { p, bucket, 1.0 } );
      }
    }
    assertEquals( List.of( "11,21,31", "11,21,31" ), valuesPerTotal( report( s, rows.toArray( new Object[ 0 ][] ) ), ReportCompiler.groupName( 0 ) ) );
  }

  /** Review of #14: the bucket field must be a field of the report. */
  @Test
  void bucketFieldIsChecked() {
    ObjectNode s = spec( "bar", false );
    ( (ObjectNode) s.path( "columns" ).get( 2 ).path( "sparkline" ) ).put( "by", "Nope]" );
    org.junit.jupiter.api.Assertions.assertThrows( Json.BadRequest.class, () -> report( s ) );
  }

  /** Review of #14: a sparkline keeps its latest points, so each row's work stays bounded. */
  @Test
  void aLongGroupKeepsItsLatestPoints() throws Exception {
    int n = Sparklines.MAX_POINTS + 50;
    Object[][] rows = new Object[ n ][];
    for ( int i = 0; i < n; i++ ) {
      rows[ i ] = new Object[] { "Cars", String.format( "%04d", i ), (double) ( i + 1 ) };
    }
    List<String> vals = valuesPerTotal( report( spec( "bar", false ), rows ), ReportCompiler.groupName( 0 ) );
    List<String> want = new ArrayList<>();
    for ( int i = n - Sparklines.MAX_POINTS; i < n; i++ ) {
      want.add( String.valueOf( i + 1 ) );
    }
    assertEquals( List.of( String.join( ",", want ) ), vals );
  }
}
