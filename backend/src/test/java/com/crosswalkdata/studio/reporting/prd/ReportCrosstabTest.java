/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.CrosstabGroup;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-100: crosstab layout on the engine crosstab. */
class ReportCrosstabTest {
  // rows sorted by line, then year (as the compiled query is); several rows per cell; Ships has no 2004
  static final Object[][] DATA = { { "Cars", 2003, 10.0 }, { "Cars", 2003, 5.0 }, { "Cars", 2004, 20.0 }, { "Cars", 2005, 1.0 },
    { "Ships", 2003, 7.0 }, { "Ships", 2005, 3.0 }, { "Ships", 2005, 4.0 } };

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static JsonNode spec( String crosstab ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Sales by line and year\",\"groups\":[],"
      + "\"columns\":[{\"id\":\"l\",\"column\":\"L\",\"caption\":\"Product line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"y\",\"column\":\"Y\",\"caption\":\"Year\",\"dataType\":\"NUMERIC\",\"summary\":\"NONE\"},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"SUM\",\"summary\":\"SUM\",\"format\":{\"category\":\"currency\",\"decimals\":0}}],"
      + "\"crosstab\":" + crosstab + ","
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"L\"},{\"column\":\"Y\"},{\"column\":\"S\",\"aggregation\":\"SUM\"}]}},"
      + "\"options\":{\"template\":\"banded\",\"layout\":\"crosstab\",\"bands\":{\"title\":true}}}" );
  }

  static final String LINE_BY_YEAR = "{\"rows\":[\"L\"],\"columns\":[\"Y\"],\"measures\":[\"S\"],\"totals\":true}";

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "L", "Y", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 0 ? String.class : c == 1 ? Integer.class : Double.class;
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

  static List<String> csv( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    return List.of( out.toString( StandardCharsets.UTF_8 ).replace( "\"", "" ).split( "\\r?\\n" ) );
  }

  /** The dollar amounts in a line, in order. */
  static List<String> amounts( String line ) {
    List<String> out = new java.util.ArrayList<>();
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "\\$\\d{1,3}(,\\d{3})*" ).matcher( line );
    while ( m.find() ) {
      out.add( m.group() );
    }
    return out;
  }

  static String lineWith( String text, String word ) {
    for ( String l : text.split( "[\\r\\n]+" ) ) {
      if ( l.contains( word ) ) {
        return l;
      }
    }
    throw new AssertionError( word + " not found in " + text );
  }

  @Test
  void productLineByYearWithTotals() throws Exception {
    MasterReport r = report( spec( LINE_BY_YEAR ) );
    assertTrue( r.getRootGroup() instanceof CrosstabGroup );
    List<String> lines = csv( r );
    String all = String.join( "\n", lines );
    assertTrue( all.contains( "2003" ) && all.contains( "2005" ) && !all.contains( "2003.00" ), "years as whole numbers: " + all );
    assertTrue( all.contains( "Product line" ) && all.contains( "Year" ) && all.contains( "Total" ), all );
    String cars = lines.stream().filter( l -> l.contains( "Cars" ) ).findFirst().orElseThrow();
    String ships = lines.stream().filter( l -> l.contains( "Ships" ) ).findFirst().orElseThrow();
    // cells summed per line x year, then the line's total
    assertEquals( List.of( "$15", "$20", "$1", "$36" ), amounts( cars ), cars );
    // no Ships rows in 2004: the engine prints an empty cell as $0
    assertEquals( List.of( "$7", "$0", "$7", "$14" ), amounts( ships ), ships );
  }

  @Test
  void pdfAndXlsxCarryTheCrosstab() throws Exception {
    ByteArrayOutputStream pdf = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( report( spec( LINE_BY_YEAR ) ), pdf );
    String text = new PdfTextExtractor( new PdfReader( pdf.toByteArray() ) ).getTextFromPage( 1 );
    assertTrue( text.contains( "Sales by line and year" ), "title band: " + text );
    assertEquals( List.of( "$15", "$20", "$1", "$36" ), amounts( lineWith( text, "Cars" ) ) );
    assertEquals( List.of( "$7", "$0", "$7", "$14" ), amounts( lineWith( text, "Ships" ) ) );
    ByteArrayOutputStream x = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( spec( LINE_BY_YEAR ) ), x );
    assertTrue( x.size() > 2000 );
  }

  @Test
  void crosstabSurvivesAPrptRoundTrip() throws Exception {
    MasterReport r = report( spec( LINE_BY_YEAR ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( r, out );
    MasterReport back = (MasterReport) new ResourceManager().createDirectly( out.toByteArray(), MasterReport.class ).getResource();
    assertTrue( back.getRootGroup() instanceof CrosstabGroup );
    String cars = csv( back ).stream().filter( l -> l.contains( "Cars" ) ).findFirst().orElseThrow();
    assertEquals( List.of( "$15", "$20", "$1", "$36" ), amounts( cars ) );
  }

  /** Live Steel Wheels figures: 7 product lines x 4 territories (text keys), large currency values. */
  static final Object[][] LIVE = {
    { "Classic Cars", "APAC", 411752.0 }, { "Classic Cars", "EMEA", 2090851.0 }, { "Classic Cars", "Japan", 181494.0 }, { "Classic Cars", "NA", 1405987.0 },
    { "Motorcycles", "APAC", 189696.0 }, { "Motorcycles", "EMEA", 507223.0 }, { "Motorcycles", "Japan", 52656.0 }, { "Motorcycles", "NA", 524646.0 },
    { "Planes", "APAC", 121451.0 }, { "Planes", "EMEA", 491847.0 }, { "Planes", "Japan", 109714.0 }, { "Planes", "NA", 354087.0 } };

  @Test
  void textColumnKeysWithLargeValuesInCsv() throws Exception {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "L", "Y", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( Object[] r : LIVE ) {
      m.addRow( r );
    }
    com.fasterxml.jackson.databind.node.ObjectNode s = (com.fasterxml.jackson.databind.node.ObjectNode) spec( LINE_BY_YEAR );
    ( (com.fasterxml.jackson.databind.node.ObjectNode) s.path( "columns" ).get( 1 ) ).put( "dataType", "STRING" ).put( "caption", "Territory" );
    MasterReport r = new MasterReport();
    // as the Pentaho server configures the engine (pentaho-solutions/system): text assumed to overflow in CSV
    r.getReportConfiguration().setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.output.table.csv.AssumeOverflowX", "true" );
    r.getReportConfiguration().setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.output.table.xls.AssumeOverflowX", "true" );
    ReportCompiler.layout( r, s, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    List<String> lines = csv( r );
    String head = lines.stream().filter( l -> l.contains( "APAC" ) ).findFirst().orElseThrow();
    assertTrue( head.contains( "EMEA" ) && head.contains( "NA" ) && head.contains( "Total" ), head );
    assertEquals( List.of( "$411,752", "$2,090,851", "$181,494", "$1,405,987", "$4,090,084" ),
      amounts( lines.stream().filter( l -> l.startsWith( "Classic Cars" ) ).findFirst().orElseThrow() ) );
    // Excel: the same five numbers in the Classic Cars row
    ByteArrayOutputStream x = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( r, x );
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( "xt", ".xlsx" );
    try {
      java.nio.file.Files.write( tmp, x.toByteArray() );
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( tmp.toFile() ) ) {
        String sheet = new String( z.getInputStream( z.getEntry( "xl/worksheets/sheet1.xml" ) ).readAllBytes(), StandardCharsets.UTF_8 );
        List<String> nums = new java.util.ArrayList<>();
        java.util.regex.Matcher m2 = java.util.regex.Pattern.compile( "<v>([0-9.E]+)</v>" ).matcher( sheet );
        while ( m2.find() ) {
          nums.add( m2.group( 1 ) );
        }
        assertTrue( String.join( " ", nums ).contains( "411752.0 2090851.0 181494.0 1405987.0 4090084.0" ), String.join( " ", nums ) );
      }
    } finally {
      java.nio.file.Files.deleteIfExists( tmp );
    }
  }

  @Test
  void sortsTheQueryAndChecksTheFields() {
    JsonNode s = spec( LINE_BY_YEAR );
    JsonNode q = ReportCrosstab.withCrosstabSort( s.path( "exec" ).path( "query" ), s );
    assertEquals( "L,Y", String.join( ",", q.path( "sorts" ).findValuesAsText( "column" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"rows\":[],\"columns\":[\"Y\"],\"measures\":[\"S\"]}" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"rows\":[\"L\"],\"columns\":[\"calc_x\"],\"measures\":[\"S\"]}" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"rows\":[\"L\"],\"columns\":[\"L\"],\"measures\":[\"S\"]}" ) ) );
  }
}
