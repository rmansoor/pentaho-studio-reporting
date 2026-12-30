/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-102: sub-reports for master-detail (an invoice per order). */
class ReportSubreportsTest {
  // order -> customer; lines: order, product, qty, total
  static final Object[][] ORDERS = { { 10100.0, "Atelier graphique" }, { 10101.0, "Signal Gift Stores" }, { 10102.0, "Australian Collectors" } };
  static final Object[][] LINES = {
    { 10100.0, "1917 Grand Touring Sedan", 30.0, 4500.0 }, { 10100.0, "1911 Ford Town Car", 50.0, 3200.0 },
    { 10101.0, "1932 Model A Ford J-Coupe", 25.0, 2800.0 }, { 10101.0, "1928 Mercedes-Benz SSK", 26.0, 4300.0 }, { 10101.0, "1939 Chevrolet Deluxe Coupe", 45.0, 1500.0 },
    { 10102.0, "1937 Lincoln Berline", 39.0, 3100.0 } };

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
    // CWBA-298: the engine refuses embedded in-memory databases unless trusted; these tests run on one
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
  }

  static final String CHILD = "{\"kind\":\"report\",\"title\":\"Order lines\",\"groups\":[],"
    + "\"columns\":[{\"id\":\"p\",\"column\":\"P\",\"caption\":\"Product\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"id\":\"q\",\"column\":\"Q\",\"caption\":\"Qty\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\"},"
    + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Line total\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\",\"format\":{\"category\":\"currency\",\"decimals\":2}}],"
    + "\"filters\":[{\"id\":\"f_order\",\"column\":\"O\",\"op\":\"IN\",\"values\":[]}],"
    + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"P\"},{\"column\":\"Q\"},{\"column\":\"S\"}]}},"
    + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}";

  static JsonNode parent( String pageBreak ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Invoices\","
      + "\"groups\":[{\"id\":\"g0\",\"column\":\"O\",\"caption\":\"Order\",\"dataType\":\"NUMERIC\",\"showSummary\":false" + ( pageBreak == null ? "" : ",\"pageBreakBefore\":true" ) + "}],"
      + "\"columns\":[{\"id\":\"c\",\"column\":\"C\",\"caption\":\"Customer\",\"dataType\":\"STRING\",\"summary\":\"NONE\"}],"
      + "\"subreports\":[{\"id\":\"lines\",\"target\":\"/home/admin/Order lines.xtable\",\"group\":0,\"band\":\"footer\","
      + "\"params\":[{\"name\":\"f_order\",\"field\":\"O\"}]}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"O\"},{\"column\":\"C\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":false}}" );
  }

  /** The orders and lines in an in-memory database; the lines query takes the order as parameter f_order. */
  static org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory data() {
    org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider cp =
      new org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider();
    cp.setDriver( "org.hsqldb.jdbcDriver" );
    cp.setUrl( "jdbc:hsqldb:mem:invoices" );
    cp.setProperty( "user", "sa" );
    cp.setProperty( "password", "" );
    org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory f =
      new org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory( cp );
    f.setQuery( "default", "SELECT O, C FROM ORDERS ORDER BY O", null, null );
    f.setQuery( "studio_sub_lines", "SELECT O, P, Q, S FROM LINES WHERE O = ${f_order} ORDER BY P", null, null );
    return f;
  }

  @BeforeAll
  static void database() throws Exception {
    Class.forName( "org.hsqldb.jdbcDriver" );
    try ( java.sql.Connection c = java.sql.DriverManager.getConnection( "jdbc:hsqldb:mem:invoices", "sa", "" );
          java.sql.Statement st = c.createStatement() ) {
      st.execute( "DROP TABLE ORDERS IF EXISTS" );
      st.execute( "DROP TABLE LINES IF EXISTS" );
      st.execute( "CREATE TABLE ORDERS (O DOUBLE, C VARCHAR(80))" );
      st.execute( "CREATE TABLE LINES (O DOUBLE, P VARCHAR(80), Q DOUBLE, S DOUBLE)" );
      for ( Object[] o : ORDERS ) {
        st.execute( "INSERT INTO ORDERS VALUES (" + o[ 0 ] + ", '" + o[ 1 ] + "')" );
      }
      for ( Object[] l : LINES ) {
        st.execute( "INSERT INTO LINES VALUES (" + l[ 0 ] + ", '" + l[ 1 ] + "', " + l[ 2 ] + ", " + l[ 3 ] + ")" );
      }
    }
  }

  static DefaultTableModel model( Object[] cols, Object[][] rows ) {
    DefaultTableModel m = new DefaultTableModel( cols, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return getRowCount() > 0 && getValueAt( 0, c ) != null ? getValueAt( 0, c ).getClass() : Object.class;
      }
    };
    for ( Object[] r : rows ) {
      m.addRow( r );
    }
    return m;
  }

  static MasterReport report( JsonNode parent ) throws Exception {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, parent, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    ReportSubreports.attach( r, parent, ( def, queryName ) -> {
      MasterReport child = new MasterReport();
      ReportCompiler.layout( child, Json.parse( CHILD ), new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
      return new ReportSubreports.Child( child, queryName, "unused", Set.of( "f_order" ) );
    }, ( name, q ) -> { } );
    r.setDataFactory( data() );
    r.setQuery( "default" );
    return r;
  }

  static List<String> pdfPages( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, out );
    PdfReader reader = new PdfReader( out.toByteArray() );
    List<String> pages = new ArrayList<>();
    for ( int i = 1; i <= reader.getNumberOfPages(); i++ ) {
      pages.add( new PdfTextExtractor( reader ).getTextFromPage( i ) );
    }
    return pages;
  }

  @Test
  void onePagePerOrderWithItsLinesAndTotal() throws Exception {
    List<String> pages = pdfPages( report( parent( "before" ) ) );
    assertEquals( 3, pages.size(), "one page per order" );
    String[][] products = { { "1917 Grand Touring Sedan", "1911 Ford Town Car" }, { "1932 Model A Ford J-Coupe", "1928 Mercedes-Benz SSK", "1939 Chevrolet Deluxe Coupe" }, { "1937 Lincoln Berline" } };
    String[] totals = { "$7,700.00", "$8,600.00", "$3,100.00" };
    for ( int i = 0; i < 3; i++ ) {
      String p = pages.get( i ).replace( ' ', ' ' );
      assertTrue( p.contains( ORDERS[ i ][ 1 ].toString() ), "page " + ( i + 1 ) + " is order " + ORDERS[ i ][ 0 ] + ": " + p );
      assertTrue( p.contains( "Order: " + ( (Double) ORDERS[ i ][ 0 ] ).longValue() + "\n" ) || p.contains( "Order: " + ( (Double) ORDERS[ i ][ 0 ] ).longValue() + " " ), "whole order number: " + p );
      for ( String prod : products[ i ] ) {
        assertTrue( p.contains( prod ), "page " + ( i + 1 ) + " lists " + prod );
      }
      for ( int j = 0; j < 3; j++ ) {
        if ( j != i ) {
          for ( String other : products[ j ] ) {
            assertFalse( p.contains( other ), "page " + ( i + 1 ) + " must not list " + other );
          }
        }
      }
      assertTrue( p.contains( "Product" ) && p.contains( "Line total" ), "the line items have their column header" );
      assertTrue( p.contains( totals[ i ] ), "order total " + totals[ i ] + " on page " + ( i + 1 ) + ": " + p );
    }
  }

  @Test
  void subReportKeepsTheChildsTemplateFontSize() throws Exception {
    MasterReport r = report( parent( null ) );
    SubReport sub = (SubReport) java.util.Arrays.stream( ( (RelationalGroup) r.getRootGroup() ).getFooter().getElementArray() )
      .filter( e -> e instanceof SubReport ).findFirst().orElseThrow();
    MasterReport child = new MasterReport();
    ReportCompiler.layout( child, Json.parse( CHILD ), new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    assertEquals( child.getStyle().getStyleProperty( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.FONTSIZE ),
      sub.getStyle().getStyleProperty( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.FONTSIZE ) );
  }

  @Test
  void excelHasEveryOrdersLines() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( parent( null ) ), out );
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( "sub", ".xlsx" );
    try {
      java.nio.file.Files.write( tmp, out.toByteArray() );
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( tmp.toFile() ) ) {
        StringBuilder all = new StringBuilder();
        z.stream().filter( e -> e.getName().matches( "xl/(sharedStrings|worksheets/sheet\\d+)\\.xml" ) ).forEach( e -> {
          try {
            all.append( new String( z.getInputStream( e ).readAllBytes(), StandardCharsets.UTF_8 ) );
          } catch ( java.io.IOException ex ) {
            throw new IllegalStateException( ex );
          }
        } );
        for ( Object[] l : LINES ) {
          assertTrue( all.toString().contains( l[ 1 ].toString() ), "workbook lists " + l[ 1 ] );
        }
        assertTrue( all.toString().contains( "7700" ) && all.toString().contains( "8600" ), "order totals" );
      }
    } finally {
      java.nio.file.Files.deleteIfExists( tmp );
    }
  }

  @Test
  void subReportSurvivesAPrptRoundTrip() throws Exception {
    MasterReport r = report( parent( "before" ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( r, out );
    MasterReport back = (MasterReport) new ResourceManager().createDirectly( out.toByteArray(), MasterReport.class ).getResource();
    SubReport sub = (SubReport) java.util.Arrays.stream( ( (RelationalGroup) back.getRootGroup() ).getFooter().getElementArray() )
      .filter( e -> e instanceof SubReport ).findFirst().orElseThrow();
    assertEquals( "studio_sub_lines", sub.getQuery() );
    assertEquals( "O", sub.getInputMappings()[ 0 ].getName() );
    assertEquals( "f_order", sub.getInputMappings()[ 0 ].getAlias() );
    assertEquals( 3, pdfPages( back ).size() );
  }

  @Test
  void definitionsAreChecked() {
    assertThrows( Json.BadRequest.class, () -> report( Json.parse( parent( null ).toString().replace( "\"name\":\"f_order\"", "\"name\":\"nope\"" ) ) ) );
    assertThrows( Json.BadRequest.class, () -> report( Json.parse( parent( null ).toString().replace( "\"field\":\"O\"", "\"field\":\"ZZ\"" ) ) ) );
    assertThrows( Json.BadRequest.class, () -> report( Json.parse( parent( null ).toString().replace( "\"group\":0", "\"group\":4" ) ) ) );
  }
}
