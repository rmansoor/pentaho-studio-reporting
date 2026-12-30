/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-177: Western European text survives in PDF output (title, header, cells), whatever the server's PDF encoding. */
class PdfTextTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
    // as the server's WEB-INF/classes/classic-engine.properties does
    ClassicEngineBoot.getInstance().getEditableConfig().setConfigProperty( ReportCompiler.PDF_ENCODING, "UTF-8" );
  }

  private static String pdfText( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, out );
    return new PdfTextExtractor( new PdfReader( out.toByteArray() ) ).getTextFromPage( 1 );
  }

  @Test
  void accentsDashesAndDotsPrint() throws Exception {
    String text = "Café – Straße · Müller";
    String spec = ReportBandsTest.spec( "{\"title\":true}" ).toString()
      .replace( "\"title\":\"P&L\"", "\"title\":\"Report " + text + "\"" )
      .replace( "\"caption\":\"Line\"", "\"caption\":\"Ünit\"" );
    MasterReport r = ReportBandsTest.report( Json.parse( spec ), ReportBandsTest.ctx( null, null ), 3 );
    String page = pdfText( r );
    assertTrue( page.contains( "Report " + text ), page );
    assertTrue( page.contains( "Ünit" ), "column header: " + page );
    // control: without the report's own encoding the server's UTF-8 drops them (the bug)
    MasterReport bare = ReportBandsTest.report( Json.parse( spec ), ReportBandsTest.ctx( null, null ), 3 );
    bare.getReportConfiguration().setConfigProperty( ReportCompiler.PDF_ENCODING, null );
    assertTrue( !pdfText( bare ).contains( "Café" ), "the control must reproduce CWBA-177" );
  }

  @Test
  void filterSummaryUsesSymbolsThePdfFontHas() {
    assertEquals( "Total >= 10", ReportBands.describe( "Total", "GTE", java.util.List.of( "10" ) ) );
    assertEquals( "Total <= 10", ReportBands.describe( "Total", "LTE", java.util.List.of( "10" ) ) );
    assertTrue( ReportBands.filterSummary( ReportBandsTest.spec( "{}" ), Map.of() ).chars().allMatch( c -> c < 0x100 || c == '–' ) );
  }

  /** Review of #9 / #25: icon arrows aren't in the PDF font's Cp1252, so a PDF shows ASCII arrows; HTML keeps ▲ ► ▼. */
  @Test
  void iconArrowsInPdfAreOnesThePdfFontHas() throws Exception {
    String rules = "[{\"kind\":\"icons\",\"icons\":\"arrows\"}]";
    String page = pdfText( ConditionalFormatsTest.report( ConditionalFormatsTest.spec( rules, true ) ) );
    assertTrue( page.contains( "^ 900.0" ) && page.contains( "v -50.0" ) && !page.contains( "▲" ), page );
    String html = ConditionalFormatsTest.html( ConditionalFormatsTest.report( ConditionalFormatsTest.spec( rules, true ) ) );
    assertTrue( html.contains( "▲ 900.0" ) && html.contains( "▼ -50.0" ), "HTML keeps the arrows" );
  }
}
