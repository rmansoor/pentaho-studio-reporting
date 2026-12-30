/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.studio.render.TableData;
import com.crosswalkdata.studio.reporting.ReportBackgroundAction;
import org.pentaho.studio.util.Json;

import javax.imageio.ImageIO;
import javax.swing.table.DefaultTableModel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-94: title band and page header/footer slots. */
class ReportBandsTest {
  private static final ZonedDateTime AT = ZonedDateTime.of( 2026, 11, 29, 8, 30, 0, 0, ZoneId.of( "America/New_York" ) );

  static JsonNode spec( String bands ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"P&L\",\"groups\":[{\"column\":\"T\",\"caption\":\"Territory\",\"showSummary\":true}],"
      + "\"columns\":[{\"column\":\"P\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\"}],"
      + "\"filters\":[{\"id\":\"f1\",\"column\":\"STATUS\",\"caption\":\"Status\",\"op\":\"IN\",\"values\":[\"Shipped\"]}],"
      + "\"exec\":{\"query\":{\"filters\":[{\"column\":\"STATUS\",\"op\":\"IN\",\"values\":[\"Shipped\"],\"param\":\"f1\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"subtitle\":\"FY 2026\",\"bands\":" + bands + "}}" );
  }

  private static final String BANDS = "{\"title\":true,"
    + "\"header\":{\"left\":{\"token\":\"title\"},\"center\":{\"token\":\"none\"},\"right\":{\"token\":\"date\"},\"pages\":\"all\"},"
    + "\"footer\":{\"left\":{\"token\":\"filters\"},\"center\":{\"token\":\"text\",\"text\":\"Confidential & internal\"},\"right\":{\"token\":\"page\"},\"pages\":\"all\"}}";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static byte[] png() throws Exception {
    BufferedImage img = new BufferedImage( 40, 20, BufferedImage.TYPE_INT_RGB );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write( img, "png", out );
    return out.toByteArray();
  }

  static MasterReport report( JsonNode spec, ReportBands.Context ctx, int rows ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "P", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( int i = 0; i < rows; i++ ) {
      m.addRow( new Object[] { i < rows / 2 ? "APAC" : "EMEA", "Line " + i, 10.0 } );
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, ctx );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return FixedClock.set( r ); // its run date is a fixed moment, so no test depends on when it runs
  }

  static ReportBands.Context ctx( byte[] logo, String alert ) {
    return new ReportBands.Context( AT, "admin", "Status: Shipped", alert, logo );
  }

  static String page( MasterReport r, int p ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ReportRenderResource.pagedHtml( r, p, out );
    return out.toString( StandardCharsets.UTF_8 ).replace( "&gt;", ">" ).replace( "&lt;", "<" ).replace( "&quot;", "\"" )
      .replace( "&#39;", "'" ).replace( "&nbsp;", " " ).replace( "&amp;", "&" );
  }

  @Test
  void titleOnFirstPagePageNumbersAndDateOnEveryPage() throws Exception {
    MasterReport r = report( spec( BANDS ), ctx( png(), null ), 150 );
    ByteArrayOutputStream tmp = new ByteArrayOutputStream();
    int pages = ReportRenderResource.pagedHtml( r, 0, tmp );
    assertTrue( pages > 1, "needs several pages" );
    String first = page( report( spec( BANDS ), ctx( png(), null ), 150 ), 0 );
    String last = page( report( spec( BANDS ), ctx( png(), null ), 150 ), pages - 1 );
    assertTrue( first.contains( "FY 2026" ), "subtitle in the title band" );
    assertTrue( first.contains( "data:image/png;base64," ), "logo in the title band (inlined image)" );
    assertTrue( first.contains( "Page 1 of " + pages ) );
    assertTrue( first.contains( today() ), "the date of the run in the header, worked out when it runs (CWBA-827)" );
    assertFalse( first.contains( "Nov 29, 2026" ), "not the date the report was compiled" );
    assertTrue( first.contains( "Status: Shipped" ) && first.contains( "Confidential & internal" ) );
    assertTrue( last.contains( "Page " + pages + " of " + pages ) );
    assertTrue( last.contains( today() ) );
    assertFalse( last.contains( "FY 2026" ), "the title band prints once, on page 1" );
    String visible = first.replaceAll( "(?s)<style.*?</style>", "" ).replaceAll( "<[^>]+>", " " ).replaceAll( "\\s+", " " );
    assertTrue( visible.indexOf( "FY 2026" ) >= 0 && visible.indexOf( "FY 2026" ) < visible.indexOf( " Line Sales " ),
      "page 1: title band above the column header row: " + visible.substring( 0, Math.min( 400, visible.length() ) ) );
    assertTrue( visible.indexOf( today() ) < visible.indexOf( "FY 2026" ), "page 1: header slots above the title band" );
    assertEquals( visible.indexOf( " Line Sales " ), visible.lastIndexOf( " Line Sales " ), "page 1 shows the column header once" );
    assertTrue( visible.indexOf( " Line Sales " ) > visible.indexOf( "FY 2026" ), "column header right after the title band" );
    // styles stay in the document (the template's font and colours), not in an external stylesheet
    assertTrue( first.contains( "<style" ) && first.contains( "font-family: sans-serif" ), "inline styles" );
    assertFalse( first.contains( "rel=\"stylesheet\"" ), "no external stylesheet link" );
  }

  @Test
  void pageSlotsStayOutOfSingleStreamOutputs() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( report( spec( BANDS ), ctx( null, null ), 20 ), out );
    String html = out.toString( StandardCharsets.UTF_8 );
    assertTrue( html.contains( "FY 2026" ), "the title band is part of every output" );
    assertFalse( html.contains( "Page 1 of" ), "no page numbers in a single-page HTML" );
  }

  @Test
  void excelGetsThePrintHeaderAndFooter() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( spec( BANDS ), ctx( null, null ), 20 ), out );
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( "bands", ".xlsx" );
    try {
      java.nio.file.Files.write( tmp, out.toByteArray() );
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( tmp.toFile() ) ) {
        String sheet = new String( z.getInputStream( z.getEntry( "xl/worksheets/sheet1.xml" ) ).readAllBytes(), StandardCharsets.UTF_8 );
        assertTrue( sheet.contains( "<headerFooter" ), sheet.substring( Math.max( 0, sheet.length() - 400 ) ) );
        java.util.regex.Matcher hf = java.util.regex.Pattern.compile( "<headerFooter.*?</headerFooter>", java.util.regex.Pattern.DOTALL ).matcher( sheet );
        String headerFooter = ( hf.find() ? hf.group() : sheet ).replace( "<![CDATA[", "" ).replace( "]]>", "" ).replace( "&amp;", "&" );
        assertTrue( headerFooter.contains( "&RPage &P of &N" ), "Excel numbers every printed page: " + headerFooter );
        assertTrue( headerFooter.contains( "&R&D" ) && headerFooter.contains( "Confidential && internal" ),
          "Excel's own date of printing (CWBA-827): " + headerFooter );
        assertTrue( headerFooter.contains( "&LP&&L" ), "the title, with '&' doubled for Excel: " + headerFooter );
      }
    } finally {
      java.nio.file.Files.deleteIfExists( tmp );
    }
  }

  @Test
  void firstPageOnlyHeader() throws Exception {
    String bands = "{\"title\":false,\"header\":{\"left\":{\"token\":\"text\",\"text\":\"ONLY-ON-ONE\"},\"pages\":\"first\"}}";
    MasterReport r = report( spec( bands ), ctx( null, null ), 150 );
    int pages = ReportRenderResource.pagedHtml( r, 0, new ByteArrayOutputStream() );
    assertTrue( page( report( spec( bands ), ctx( null, null ), 150 ), 0 ).contains( "ONLY-ON-ONE" ) );
    assertFalse( page( report( spec( bands ), ctx( null, null ), 150 ), pages - 1 ).contains( "ONLY-ON-ONE" ) );
  }

  @Test
  void alertLineShowsEvenWithoutATitleBand() throws Exception {
    String p = page( report( spec( "{\"title\":false}" ), ctx( null, "Alert: Sales > 1,000 (any row)" ), 10 ), 0 );
    assertTrue( p.contains( "Alert: Sales > 1,000 (any row)" ) );
    assertFalse( p.contains( "FY 2026" ), "no title band when it is turned off" );
  }

  @Test
  void aReportWithoutBandSettingsShowsItsTitleAndWhenItRan() throws Exception {
    // CWBA-827: as the editor shows it: the title, the subtitle, and at the right the date and time of the run
    JsonNode noBands = Json.parse( spec( BANDS ).toString().replace( ",\"bands\":" + BANDS, "" ) );
    String p = page( report( noBands, ctx( null, null ), 10 ), 0 );
    String visible = p.replaceAll( "(?s)<style.*?</style>", "" ).replaceAll( "<[^>]+>", " " ).replaceAll( "\\s+", " " );
    assertTrue( visible.contains( "P&L" ) && visible.contains( "FY 2026" ), visible.substring( 0, Math.min( 300, visible.length() ) ) );
    assertTrue( visible.contains( today() ), "the run's date: " + visible.substring( 0, Math.min( 300, visible.length() ) ) );
    assertTrue( visible.indexOf( "FY 2026" ) < visible.indexOf( " Line Sales " ), "title band above the column header row" );
    assertEquals( visible.indexOf( " Line Sales " ), visible.lastIndexOf( " Line Sales " ), "page 1 shows the column header once" );
  }

  @Test
  void userAndDateTokensAreWorkedOutWhenTheReportRuns() {
    // CWBA-827: a saved .prpt reads them at each run; compile-time text would show the saver and the day it was saved
    MasterReport r = report( spec( "{\"header\":{\"left\":{\"token\":\"user\"},\"center\":{\"token\":\"date\"},"
      + "\"right\":{\"token\":\"datetime\"},\"pages\":\"all\"}}" ), ctx( null, null ), 3 );
    org.pentaho.reporting.engine.classic.core.Band header = (org.pentaho.reporting.engine.classic.core.Band) r.getPageHeader().getElement( 0 );
    java.util.List<String> formulas = new java.util.ArrayList<>();
    for ( org.pentaho.reporting.engine.classic.core.ReportElement e : header.getElementArray() ) {
      org.pentaho.reporting.engine.classic.core.function.Expression x = e.getAttributeExpression(
        org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE, org.pentaho.reporting.engine.classic.core.AttributeNames.Core.VALUE );
      formulas.add( x instanceof org.pentaho.reporting.engine.classic.core.function.FormulaExpression f ? f.getFormula() : null );
      assertFalse( "admin".equals( e.getAttribute( org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE,
        org.pentaho.reporting.engine.classic.core.AttributeNames.Core.VALUE ) ), "no compile-time user" );
    }
    assertEquals( java.util.List.of( "=ENV(\"username\")", "=NOW()", "=NOW()" ), formulas );
  }

  /** Today as the engine prints a date token. */
  /** The run's date as the title band shows it: the fixed moment the tests render at. */
  static String today() {
    return FixedClock.date();
  }

  @Test
  void filterSummaryUsesThisRunsValues() {
    JsonNode s = spec( BANDS );
    assertEquals( "Status: Shipped", ReportBands.filterSummary( s, Map.of() ) );
    assertEquals( "Status: On Hold, Disputed", ReportBands.filterSummary( s, Map.of( "f1", List.of( "On Hold", "Disputed" ) ) ) );
    assertEquals( "Total > 1000", ReportBands.describe( "Total", "GT", List.of( "1000" ) ) );
    assertEquals( "Date: 2004-01-01 – 2004-12-31", ReportBands.describe( "Date", "BETWEEN", List.of( "2004-01-01", "2004-12-31" ) ) );
  }

  @Test
  void validatesTokensAndPages() {
    assertThrows( Json.BadRequest.class, () -> ReportBands.token( Json.parse( "{\"token\":\"weather\"}" ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"header\":{\"left\":{\"token\":\"title\"},\"pages\":\"odd\"}}" ), ctx( null, null ), 3 ) );
    assertEquals( "Page &P of &N", ReportBands.excelText( Json.parse( "{\"token\":\"page\"}" ), "T", ctx( null, null ) ) );
  }

  @Test
  void scheduledAlertLineComesFromTheSubtitle() {
    TableData t = new TableData();
    t.subtitle = "Alert: Sales > 1,000 (any row)  ·  FY 2026";
    assertEquals( "Alert: Sales > 1,000 (any row)", ReportBackgroundAction.alert( t ) );
    t.subtitle = "FY 2026";
    assertNull( ReportBackgroundAction.alert( t ) );
  }
}
