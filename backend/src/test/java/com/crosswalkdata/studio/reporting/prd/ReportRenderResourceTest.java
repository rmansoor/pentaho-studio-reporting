/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-88: the engine formats, against an in-memory table shaped like the Metadata result. */
class ReportRenderResourceTest {
  private static final JsonNode SPEC = Json.parse( "{\"kind\":\"report\",\"title\":\"Sales\","
    + "\"groups\":[{\"column\":\"T\",\"caption\":\"Territory\",\"showSummary\":true}],"
    + "\"columns\":[{\"column\":\"P\",\"caption\":\"Product line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\","
    + "\"format\":{\"category\":\"currency\",\"decimals\":2,\"currencySymbol\":\"$\"}}],"
    + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** {@code rows} data rows over two territories; enough rows force several pages. */
  static MasterReport report( int rows ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "P", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( int i = 0; i < rows; i++ ) {
      m.addRow( new Object[] { i < rows / 2 ? "APAC" : "EMEA", "Line " + i, 1000.5 } );
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, SPEC );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  @Test
  void pagedHtmlRendersOnePageAndCountsPages() throws Exception {
    ByteArrayOutputStream all = new ByteArrayOutputStream();
    org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil.createStreamHTML( report( 200 ), all );

    ByteArrayOutputStream first = new ByteArrayOutputStream();
    int pages = ReportRenderResource.pagedHtml( report( 200 ), 0, first );
    assertTrue( pages > 1, "200 rows should need several pages, got " + pages );
    String p0 = first.toString( StandardCharsets.UTF_8 );
    assertTrue( p0.contains( "Territory: APAC" ) );
    assertFalse( p0.contains( "Grand total" ), "the grand total is on the last page only" );

    ByteArrayOutputStream last = new ByteArrayOutputStream();
    ReportRenderResource.pagedHtml( report( 200 ), pages - 1, last );
    String pl = last.toString( StandardCharsets.UTF_8 );
    assertTrue( pl.contains( "Grand total" ) );
    assertTrue( pl.contains( "$200,100.00" ), "grand total = 200 x 1000.50" );
    assertTrue( all.toString( StandardCharsets.UTF_8 ).contains( "Grand total" ), "stream HTML is the whole report" );
    assertTrue( all.size() > first.size() );

    assertThrows( Json.BadRequest.class, () -> ReportRenderResource.pagedHtml( report( 10 ), 99, new ByteArrayOutputStream() ) );
  }

  @Test
  void csvHasGroupsAndTotals() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( report( 4 ), out, "UTF-8" );
    String csv = out.toString( StandardCharsets.UTF_8 );
    assertTrue( csv.contains( "Territory: APAC" ), csv );
    assertTrue( csv.contains( "APAC total" ), csv );
    assertTrue( csv.contains( "Grand total" ), csv );
  }

  @Test
  void xlsxKeepsNumbersAndTheirFormat() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( 4 ), out );
    String sheet = null;
    String styles = null;
    // POI writes zip data descriptors that ZipInputStream can't read; ZipFile can.
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( "report", ".xlsx" );
    try {
      java.nio.file.Files.write( tmp, out.toByteArray() );
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( tmp.toFile() ) ) {
        sheet = new String( z.getInputStream( z.getEntry( "xl/worksheets/sheet1.xml" ) ).readAllBytes(), StandardCharsets.UTF_8 );
        styles = new String( z.getInputStream( z.getEntry( "xl/styles.xml" ) ).readAllBytes(), StandardCharsets.UTF_8 );
      }
    } finally {
      java.nio.file.Files.deleteIfExists( tmp );
    }
    assertTrue( sheet != null && sheet.contains( "<v>1000.5</v>" ), "detail values are numeric cells" );
    assertTrue( sheet.contains( "<v>4002" ), "grand total is a numeric cell" );
    assertTrue( styles != null && styles.contains( "#,##0.00" ), "currency number format is carried into Excel: " + styles );
  }

  @Test
  void formats() {
    assertEquals( java.util.List.of( "pdf", "xlsx", "rtf", "csv", "html", "prpt" ), ReportRenderResource.FORMATS );
    for ( String f : ReportRenderResource.FORMATS ) {
      assertTrue( ReportRenderResource.MIME.containsKey( f ), f );
    }
  }
}
