/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.crosswalkdata.studio.reporting.prd.FixedClock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import com.crosswalkdata.studio.reporting.prd.QuickReports;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-262: a converted Quick report prints what the Quick report prints, and the web Report Designer can work on it. */
class QuickReportInDesignerTest {
  @BeforeAll
  static void boot() throws Exception {
    QuickReports.boot();
  }

  static Stream<String> reports() {
    return new TreeSet<>( QuickReports.ALL.keySet() ).stream();
  }

  static List<String> pdf( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( FixedClock.set( r ), out );
    PdfReader reader = new PdfReader( out.toByteArray() );
    List<String> pages = new ArrayList<>();
    for ( int i = 1; i <= reader.getNumberOfPages(); i++ ) {
      pages.add( reader.getPageSizeWithRotation( i ) + "\n" + new PdfTextExtractor( reader ).getTextFromPage( i ) );
    }
    return pages;
  }

  static String csv( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( FixedClock.set( r ), out, "UTF-8" );
    return out.toString( StandardCharsets.UTF_8 );
  }

  /** The HTML with its styles, so colours, fonts and links count too. */
  static String html( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( FixedClock.set( r ), out );
    return out.toString( StandardCharsets.UTF_8 );
  }

  @ParameterizedTest
  @MethodSource( "reports" )
  void printsTheSameAsTheQuickReport( String name ) throws Exception {
    byte[] prpt = QuickReports.prpt( name );
    List<String> pages = pdf( QuickReports.report( name ) );
    assertTrue( pages.stream().anyMatch( p -> p.contains( "Australia" ) ), "the report has data: " + pages );
    assertEquals( pages, pdf( DocumentIO.parse( prpt ) ) );
    assertEquals( csv( QuickReports.report( name ) ), csv( DocumentIO.parse( prpt ) ) );
    assertEquals( html( QuickReports.report( name ) ), html( DocumentIO.parse( prpt ) ) );
  }

  private static void labels( JsonNode n, String text, List<ObjectNode> out ) {
    if ( "label".equals( n.path( "type" ).asText() ) && text.equalsIgnoreCase( n.at( "/attributes" ).path( DocumentSaveTest.CORE ).path( "value" ).asText( "" ) ) ) {
      out.add( (ObjectNode) n );
    }
    n.path( "children" ).forEach( c -> labels( c, text, out ) );
  }

  @ParameterizedTest
  @MethodSource( "reports" )
  void opensPassesThePreviewsChecksAndTakesAnEdit( String name ) throws Exception {
    byte[] prpt = QuickReports.prpt( name );
    PreviewRules.check( DocumentIO.parse( prpt ) );
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    assertNull( DocumentSave.save( prpt, doc ), "opening alone changes nothing" );
    // a crosstab's own parts are read-only on the web; its report's title isn't. Column headings can be there twice
    String text = "crosstab".equals( name ) ? "Crosstab" : "Sales";
    List<ObjectNode> labels = new ArrayList<>();
    labels( doc.get( "report" ), text, labels );
    assertFalse( labels.isEmpty(), "there is a label to edit" );
    labels.forEach( l -> ( (ObjectNode) l.at( "/attributes" ).get( DocumentSaveTest.CORE ) ).put( "value", "Turnover" ) );
    byte[] saved = DocumentSave.save( prpt, doc );
    String before = csv( DocumentIO.parse( prpt ) );
    String after = csv( DocumentIO.parse( saved ) );
    assertTrue( after.toLowerCase().contains( "turnover" ), after );
    assertFalse( before.contains( "Turnover" ) );
    JsonNode again = DocumentSaveTest.doc( saved );
    assertEquals( List.of(), DocumentSaveTest.diff( doc, again ) );
  }
}
