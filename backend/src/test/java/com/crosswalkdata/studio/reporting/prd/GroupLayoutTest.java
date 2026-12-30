/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-97: group layout options, checked on PDF/XLSX/CSV output of a 3-level grouped report. */
class GroupLayoutTest {
  static final String[] T = { "APAC", "EMEA", "NA" };
  static final String[][] C = { { "Australia", "Japan", "Singapore" }, { "France", "Spain", "UK" }, { "Canada", "Mexico", "USA" } };
  static final int CITIES = 3;
  static final int LINES = 8; // per city -> 216 rows, several A4 pages

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static ObjectNode spec() {
    return (ObjectNode) Json.parse( "{\"kind\":\"report\",\"title\":\"Layout\","
      + "\"groups\":[{\"id\":\"g0\",\"column\":\"T\",\"caption\":\"Territory\",\"showSummary\":true},"
      + "{\"id\":\"g1\",\"column\":\"C\",\"caption\":\"Country\",\"showSummary\":true},"
      + "{\"id\":\"g2\",\"column\":\"Y\",\"caption\":\"City\",\"showSummary\":true}],"
      + "\"columns\":[{\"id\":\"p\",\"column\":\"P\",\"caption\":\"Product line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"l\",\"column\":\"L\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\"}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"C\"},{\"column\":\"Y\"},{\"column\":\"P\"},{\"column\":\"L\"},{\"column\":\"S\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" );
  }

  static ObjectNode group( ObjectNode spec, int i ) {
    return (ObjectNode) spec.path( "groups" ).get( i );
  }

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "C", "Y", "P", "L", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 5 ? Double.class : String.class;
      }
    };
    for ( int t = 0; t < T.length; t++ ) {
      for ( String c : C[ t ] ) {
        for ( int y = 1; y <= CITIES; y++ ) {
          for ( int l = 1; l <= LINES; l++ ) {
            m.addRow( new Object[] { T[ t ], c, c + " city " + y, l <= 4 ? "Cars" : "Ships", c + "-" + y + "-L" + l, 10.0 * l } );
          }
        }
      }
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  static List<String> pdfPages( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, out );
    PdfReader reader = new PdfReader( out.toByteArray() );
    PdfTextExtractor x = new PdfTextExtractor( reader );
    List<String> pages = new ArrayList<>();
    for ( int i = 1; i <= reader.getNumberOfPages(); i++ ) {
      pages.add( x.getTextFromPage( i ) );
    }
    return pages;
  }

  static List<String> csv( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    return List.of( out.toString( StandardCharsets.UTF_8 ).split( "\\r?\\n" ) );
  }

  /** The text of the page before the first detail/summary line: what is printed at the top of the page. */
  static String top( String page ) {
    int i = page.indexOf( "Sales" ); // the column header row (page header) comes first
    return page.substring( i < 0 ? 0 : i, Math.min( page.length(), ( i < 0 ? 0 : i ) + 120 ) );
  }

  @Test
  void pageBreakBeforeEachGroupInPdfAndOneSheetPerGroupInXlsx() throws Exception {
    ObjectNode s = spec();
    group( s, 0 ).put( "pageBreakBefore", true );
    List<String> pages = pdfPages( report( s ) );
    // each territory starts at the top of a page, and no page holds two territories
    for ( String t : T ) {
      long starts = pages.stream().filter( p -> top( p ).contains( "Territory: " + t ) ).count();
      assertEquals( 1, starts, "Territory " + t + " should start a page" );
    }
    for ( String p : pages ) {
      long n = java.util.Arrays.stream( T ).filter( t -> p.contains( "Territory: " + t ) ).count();
      assertTrue( n <= 1, "one territory per page" );
    }
    assertTrue( pages.get( 0 ).contains( "Territory: APAC" ), "no break before the first group (title not alone)" );
    // XLSX: a sheet per territory
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( s ), out );
    Path tmp = Files.createTempFile( "gl", ".xlsx" );
    try {
      Files.write( tmp, out.toByteArray() );
      try ( ZipFile z = new ZipFile( tmp.toFile() ) ) {
        long sheets = z.stream().filter( e -> e.getName().matches( "xl/worksheets/sheet\\d+\\.xml" ) ).count();
        assertEquals( T.length, sheets, "one sheet per territory" );
      }
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  @Test
  void repeatGroupHeaderOnContinuedPages() throws Exception {
    ObjectNode s = spec();
    // one country spans pages only if it is long: make cities long by turning city into a column and country the inner group
    group( s, 1 ).put( "repeatHeader", true );
    group( s, 0 ).put( "repeatHeader", true );
    List<String> pages = pdfPages( report( s ) );
    assertTrue( pages.size() > 2, "several pages: " + pages.size() );
    for ( int i = 1; i < pages.size(); i++ ) {
      String top = top( pages.get( i ) );
      assertTrue( top.contains( "Territory: " ), "page " + ( i + 1 ) + " repeats the territory header: " + top );
      assertTrue( top.contains( "Country: " ) || pages.get( i ).trim().endsWith( "total" ) || !top.contains( " city " ), "page " + ( i + 1 ) + ": " + top );
    }
    // without the option, continued pages do not start with a group header
    List<String> plain = pdfPages( report( spec() ) );
    assertTrue( plain.subList( 1, plain.size() ).stream().anyMatch( p -> !top( p ).contains( "Territory: " ) ) );
  }

  @Test
  void keepGroupTogether() throws Exception {
    ObjectNode s = spec();
    group( s, 2 ).put( "keepTogether", true );
    List<String> pages = pdfPages( report( s ) );
    // every city's 8 lines are on one page
    for ( int t = 0; t < T.length; t++ ) {
      for ( String c : C[ t ] ) {
        for ( int y = 1; y <= CITIES; y++ ) {
          String first = c + "-" + y + "-L1";
          String last = c + "-" + y + "-L" + LINES;
          int pFirst = page( pages, first );
          assertEquals( pFirst, page( pages, last ), c + " city " + y + " split across pages" );
        }
      }
    }
    // and without the option at least one city is split (the test would prove nothing otherwise)
    List<String> plain = pdfPages( report( spec() ) );
    boolean split = false;
    for ( int t = 0; t < T.length && !split; t++ ) {
      for ( String c : C[ t ] ) {
        for ( int y = 1; y <= CITIES; y++ ) {
          split |= page( plain, c + "-" + y + "-L1" ) != page( plain, c + "-" + y + "-L" + LINES );
        }
      }
    }
    assertTrue( split, "fixture: some city splits without keep-together" );
  }

  static int page( List<String> pages, String text ) {
    for ( int i = 0; i < pages.size(); i++ ) {
      if ( pages.get( i ).contains( text ) ) {
        return i;
      }
    }
    return -1;
  }

  @Test
  void footerLabelText() throws Exception {
    ObjectNode s = spec();
    group( s, 1 ).put( "footerLabel", "Subtotal for {value} ($ only)" );
    String pdf = String.join( "\n", pdfPages( report( s ) ) );
    assertTrue( pdf.contains( "Subtotal for Australia ($ only)" ), "custom label" );
    assertTrue( pdf.contains( "APAC total" ), "other groups keep the default" );
  }

  @Test
  void hideRepeatedValuesInADetailColumn() throws Exception {
    ObjectNode s = spec();
    ( (ObjectNode) s.path( "columns" ).get( 0 ) ).put( "hideRepeated", true );
    List<String> lines = csv( report( s ) );
    // per city: "Cars" printed once (first of 4 rows), then "Ships" once
    long cars = lines.stream().filter( l -> l.startsWith( "Cars," ) ).count();
    long blank = lines.stream().filter( l -> l.startsWith( ",Australia-" ) || l.matches( ",\\w+-\\d-L\\d,.*" ) ).count();
    assertEquals( T.length * 3 * CITIES, cars, "once per city (shown again at each group)" );
    assertEquals( T.length * 3 * CITIES * ( LINES - 2 ), blank );
    String pdf = String.join( "\n", pdfPages( report( s ) ) );
    assertTrue( pdf.contains( "Cars" ) && pdf.contains( "Ships" ) );
  }

  @Test
  void groupAsColumnWithHiddenRepeats() throws Exception {
    ObjectNode s = spec();
    group( s, 0 ).put( "layout", "column" );
    group( s, 1 ).put( "layout", "column" );
    List<String> lines = csv( report( s ) );
    assertTrue( lines.get( 0 ).startsWith( "Territory,Country,Product line" ), lines.get( 0 ) );
    assertFalse( lines.stream().anyMatch( l -> l.contains( "Territory: " ) || l.contains( "Country: " ) ), "no header bands" );
    // the territory shows on its first row only, the country on each country's first row
    assertEquals( T.length, lines.stream().filter( l -> l.matches( "(APAC|EMEA|NA),[A-Za-z]+,.*" ) ).count() );
    assertEquals( 9, lines.stream().filter( l -> l.matches( "(APAC|EMEA|NA)?,(Australia|Japan|Singapore|France|Spain|UK|Canada|Mexico|USA),.*" ) ).count() );
    // summaries label the group column
    assertTrue( lines.stream().anyMatch( l -> l.startsWith( "Australia total" ) || l.contains( ",Australia total" ) ), String.join( "\n", lines.subList( 0, 40 ) ) );
    List<String> pages = pdfPages( report( s ) );
    assertTrue( pages.get( 0 ).contains( "APAC" ) && !pages.get( 0 ).contains( "Territory: APAC" ) );
  }
}
