/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.plugin.jfreereport.reportcharts.BarChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.collectors.CategorySetDataCollector;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-98: charts in the report header and in group headers/footers. */
class ReportChartsTest {
  static final Object[][] DATA = {
    { "APAC", "Australia", "Cars", 500.0, 2.0 }, { "APAC", "Australia", "Ships", 250.0, 1.0 }, { "APAC", "Japan", "Cars", 300.0, 3.0 },
    { "APAC", "Singapore", "Planes", 120.0, 1.0 }, { "EMEA", "France", "Cars", 900.0, 4.0 }, { "EMEA", "Spain", "Ships", 400.0, 2.0 },
    { "NA", "Canada", "Cars", 650.0, 5.0 }, { "NA", "USA", "Planes", 1400.0, 6.0 } };

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static ObjectNode spec( String charts ) {
    return (ObjectNode) Json.parse( "{\"kind\":\"report\",\"title\":\"Sales demo\","
      + "\"groups\":[{\"id\":\"g0\",\"column\":\"T\",\"caption\":\"Region\",\"showSummary\":true}],"
      + "\"columns\":[{\"id\":\"c\",\"column\":\"C\",\"caption\":\"Country\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"p\",\"column\":\"P\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\",\"format\":{\"category\":\"currency\",\"decimals\":0}},"
      + "{\"id\":\"q\",\"column\":\"Q\",\"caption\":\"Qty\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\"}],"
      + "\"charts\":" + charts + ","
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"C\"},{\"column\":\"P\"},{\"column\":\"S\"},{\"column\":\"Q\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" );
  }

  static final String BAR_PER_REGION = "[{\"id\":\"c1\",\"type\":\"bar\",\"group\":0,\"band\":\"header\",\"category\":\"C\",\"measures\":[\"S\"],\"title\":\"Sales by country\"}]";

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "C", "P", "S", "Q" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c >= 3 ? Double.class : String.class;
      }
    };
    for ( Object[] r : DATA ) {
      m.addRow( r );
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  static String pdfText( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, out );
    PdfReader reader = new PdfReader( out.toByteArray() );
    PdfTextExtractor x = new PdfTextExtractor( reader );
    StringBuilder s = new StringBuilder();
    for ( int i = 1; i <= reader.getNumberOfPages(); i++ ) {
      s.append( x.getTextFromPage( i ) ).append( '\n' );
    }
    return s.toString();
  }

  static String html( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    InlineHtml.stream( r, out );
    return out.toString( StandardCharsets.UTF_8 );
  }

  @Test
  void oneBarChartPerRegionAboveItsRowsInPdf() throws Exception {
    String pdf = pdfText( report( spec( BAR_PER_REGION ) ) );
    String[][] countries = { { "Australia", "Japan", "Singapore" }, { "France", "Spain" }, { "Canada", "USA" } };
    String[] regions = { "APAC", "EMEA", "NA" };
    Matcher titles = Pattern.compile( "Sales by country" ).matcher( pdf );
    int n = 0;
    while ( titles.find() ) {
      n++;
    }
    assertEquals( 3, n, "one chart per region" );
    for ( int i = 0; i < regions.length; i++ ) {
      int head = pdf.indexOf( "Region: " + regions[ i ] );
      int chart = pdf.indexOf( "Sales by country", head );
      int next = i + 1 < regions.length ? pdf.indexOf( "Region: " + regions[ i + 1 ] ) : pdf.length();
      // the chart is drawn as vectors: its axis labels are text. They are this region's countries only.
      int firstRow = pdf.indexOf( countries[ i ][ 0 ] + " ", chart + 16 );
      String chartText = pdf.substring( chart, Math.min( next, pdf.indexOf( "Cars", chart ) < 0 ? next : next ) );
      assertTrue( head >= 0 && chart > head && chart < next, regions[ i ] + ": chart after its header" );
      for ( String c : countries[ i ] ) {
        assertTrue( chartText.contains( c ), regions[ i ] + " chart shows " + c );
      }
      for ( int j = 0; j < regions.length; j++ ) {
        if ( j != i ) {
          for ( String c : countries[ j ] ) {
            String chartOnly = pdf.substring( chart, pdf.indexOf( "Country", chart ) > 0 && pdf.indexOf( "Country", chart ) < next ? pdf.indexOf( "Country", chart ) : chart + 200 );
            assertTrue( !chartOnly.contains( c ), regions[ i ] + " chart must not show " + c );
          }
        }
      }
      assertTrue( firstRow > chart, "rows follow the chart" );
    }
  }

  @Test
  void htmlAndXlsxCarryTheChartsAsImages() throws Exception {
    String h = html( report( spec( BAR_PER_REGION ) ) );
    List<Integer> imgs = new ArrayList<>();
    Matcher m = Pattern.compile( "<img[^>]+src=\"data:image/png;base64," ).matcher( h );
    while ( m.find() ) {
      imgs.add( m.start() );
    }
    assertEquals( 3, imgs.size(), "an inline image per region" );
    assertTrue( h.indexOf( "Region: APAC" ) < imgs.get( 0 ) && imgs.get( 0 ) < h.indexOf( "Australia" , imgs.get( 0 ) ) );
    assertTrue( h.indexOf( "Region: EMEA" ) < imgs.get( 1 ) && imgs.get( 1 ) < h.indexOf( "Region: NA" ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( spec( BAR_PER_REGION ) ), out );
    Path tmp = Files.createTempFile( "ch", ".xlsx" );
    try {
      Files.write( tmp, out.toByteArray() );
      try ( ZipFile z = new ZipFile( tmp.toFile() ) ) {
        assertEquals( 3, z.stream().filter( e -> e.getName().startsWith( "xl/media/" ) ).count(), "an image per region in the workbook" );
      }
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  @Test
  void chartSurvivesAPrptRoundTrip() throws Exception {
    MasterReport r = report( spec( BAR_PER_REGION ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( r, out );
    ResourceManager mgr = new ResourceManager();
    MasterReport back = (MasterReport) mgr.createDirectly( out.toByteArray(), MasterReport.class ).getResource();
    RelationalGroup g = (RelationalGroup) back.getRootGroup();
    Element chart = null;
    for ( int i = 0; i < g.getHeader().getElementCount(); i++ ) {
      if ( "studio-chart-c1".equals( g.getHeader().getElement( i ).getName() ) ) {
        chart = g.getHeader().getElement( i );
      }
    }
    assertTrue( chart != null, "chart element in the group header after reading the .prpt" );
    assertTrue( chart.getAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) instanceof BarChartExpression );
    CategorySetDataCollector col = (CategorySetDataCollector) chart.getAttribute( ReportCharts.CHART_NS, "primary-dataset-expression" );
    assertEquals( "C", col.getCategoryColumn() );
    assertEquals( ReportCompiler.groupName( 0 ), col.getResetGroup() );
    // and the read-back report still renders three charts
    assertEquals( 3, Pattern.compile( "Sales by country" ).matcher( pdfText( back ) ).results().count() );
  }

  @Test
  void everyTypeAndPlacementRenders() throws Exception {
    String[] types = { "bar", "stackedBar", "line", "area", "pie", "barLine" };
    ArrayNode charts = Json.MAPPER.createArrayNode();
    int k = 0;
    for ( String t : types ) {
      ObjectNode c = charts.addObject();
      c.put( "id", "x" + k++ ).put( "type", t ).put( "title", "T-" + t ).put( "category", "barLine".equals( t ) ? "C" : "P" );
      c.put( "group", "pie".equals( t ) || "line".equals( t ) ? -1 : 0 ).put( "band", "area".equals( t ) || "line".equals( t ) ? "footer" : "header" );
      c.putArray( "measures" ).add( "S" );
      if ( "stackedBar".equals( t ) ) {
        c.put( "series", "C" );
      }
      if ( "barLine".equals( t ) ) {
        c.put( "lineMeasure", "Q" );
      }
    }
    String pdf = pdfText( report( spec( charts.toString() ) ) );
    for ( String t : types ) {
      assertTrue( pdf.contains( "T-" + t ), t + " chart rendered" );
    }
    // the report-level pie is above the column header on page 1; the report-level line is after the grand total
    assertTrue( pdf.indexOf( "T-pie" ) < pdf.indexOf( "Country" ), "report header chart above the columns" );
    assertTrue( pdf.indexOf( "T-line" ) > pdf.indexOf( "Grand total" ), "report footer chart after the grand total" );
    assertEquals( 4 * 3 + 2, // bar, stacked, area, bar-line per region; pie and line once
      Pattern.compile( "<img[^>]+data:image/png" ).matcher( html( report( spec( charts.toString() ) ) ) ).results().count() );
  }

  @Test
  void chartsAreChecked() {
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"id\":\"a\",\"type\":\"donut\",\"category\":\"C\",\"measures\":[\"S\"]}]" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"id\":\"a\",\"type\":\"bar\",\"category\":\"NOPE\",\"measures\":[\"S\"]}]" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"id\":\"a\",\"type\":\"bar\",\"group\":3,\"category\":\"C\",\"measures\":[\"S\"]}]" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"id\":\"a\",\"type\":\"barLine\",\"category\":\"C\",\"measures\":[\"S\"]}]" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"id\":\"a\",\"type\":\"bar\",\"category\":\"C\",\"measures\":[]}]" ) ) );
  }
}
