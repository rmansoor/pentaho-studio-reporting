/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.2 (CWBA-260): the unsaved document exports in each format, with the preview's rules and limits. */
class ReportExportTest {

  @BeforeAll
  static void boot() {
    ReportPreviewTest.boot();
  }

  @BeforeEach
  void author() {
    new ReportPreviewTest().author();
  }

  @AfterEach
  void ended() {
    assertEquals( 0, PreviewRun.running(), "every run is ended" );
  }

  static ReportExport.Result export( byte[] prpt, ReportExport.Format f ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "export-" + f.extension, 0 ) ) {
      return ReportExport.export( prpt, null, f, run );
    }
  }

  @Test
  void everyFormatExportsTheReportsData() throws Exception {
    byte[] prpt = DocumentWriter.write( ReportPreviewTest.report( 3 ) );
    for ( ReportExport.Format f : ReportExport.Format.values() ) {
      byte[] b = export( prpt, f ).bytes();
      assertNotNull( b, f.name() );
      assertTrue( b.length > 0, f.name() );
      String head = new String( b, 0, Math.min( b.length, 64 ), StandardCharsets.ISO_8859_1 );
      String all = new String( b, StandardCharsets.UTF_8 );
      switch ( f ) {
        case PDF:
          assertTrue( head.startsWith( "%PDF" ), head );
          break;
        case XLSX:
          assertTrue( head.startsWith( "PK" ), "a zip" );
          break;
        case XLS:
          assertEquals( (byte) 0xD0, b[ 0 ], "an OLE2 file" );
          break;
        case RTF:
          assertTrue( head.startsWith( "{\\rtf" ), head );
          break;
        case XML:
          assertTrue( all.contains( "<" ) && all.contains( "row1." ), f.name() );
          break;
        default:
          // csv, html, txt: the rows as text
          assertTrue( all.contains( "row0." ) && all.contains( "row2." ), f.name() + ":\n" + all );
      }
    }
    assertNull( ReportExport.Format.of( "docx" ) );
    assertEquals( ReportExport.Format.XLSX, ReportExport.Format.of( "xlsx" ) );
  }

  @Test
  void aParameterWithoutAValueAnswersThePanel() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    DefaultParameterDefinition params = new DefaultParameterDefinition();
    PlainParameter p = new PlainParameter( "Region", String.class );
    p.setMandatory( true );
    params.addParameterDefinition( p );
    r.setParameterDefinition( params );
    ReportExport.Result res = export( DocumentWriter.write( r ), ReportExport.Format.CSV );
    assertNull( res.bytes() );
    assertTrue( res.parameters().toString().contains( "Region" ) );
    // with a value it exports
    try ( PreviewRun run = PreviewRun.start( "suzy", "export-csv", 0 ) ) {
      assertNotNull( ReportExport.export( DocumentWriter.write( r ), JsonNodeFactory.instance.objectNode().put( "Region", "East" ),
        ReportExport.Format.CSV, run ).bytes() );
    }
  }

  @Test
  void anXlsxExportIsStoppedWhileTheReportIsLaidOut() throws Exception {
    // review of #78: Excel writes once, at the end; the clock must stop the report itself, with the time message
    byte[] prpt = DocumentWriter.write( ReportPreviewTest.report( 40_000 ) );
    long t = System.nanoTime();
    try ( PreviewRun run = PreviewRun.start( "suzy", "export-xlsx", 0, 150 ) ) {
      PreviewRun.Stopped s = assertThrows( PreviewRun.Stopped.class, () -> ReportExport.export( prpt, null, ReportExport.Format.XLSX, run ) );
      assertEquals( PreviewRun.Reason.TIME, s.reason );
    }
    assertTrue( ( System.nanoTime() - t ) / 1_000_000 < 10_000, "stopped promptly, not after the whole report" );
  }

  @Test
  void anExportOverTheSizeLimitStopsWithTheSizeMessage() throws Exception {
    int was = ReportExport.maxBytes;
    ReportExport.maxBytes = 2_000;
    try {
      byte[] prpt = DocumentWriter.write( ReportPreviewTest.report( 500 ) );
      for ( ReportExport.Format f : new ReportExport.Format[] { ReportExport.Format.CSV, ReportExport.Format.PDF } ) {
        PreviewRun.Stopped s = assertThrows( PreviewRun.Stopped.class, () -> export( prpt, f ), f.name() );
        assertEquals( PreviewRun.Reason.SIZE, s.reason, f.name() );
      }
    } finally {
      ReportExport.maxBytes = was;
    }
  }

  @Test
  void anExportCutAtTheRowLimitSaysSo() throws Exception {
    // review of #78: the file's totals cover only the rows read
    byte[] prpt = DocumentWriter.write( ReportPreviewTest.report( ReportExport.MAX_ROWS + 10 ) );
    assertTrue( export( prpt, ReportExport.Format.CSV ).rowsCut() );
    assertFalse( export( DocumentWriter.write( ReportPreviewTest.report( 5 ) ), ReportExport.Format.CSV ).rowsCut() );
  }

  /** CWBA-442: the one file of an HTML export has the report's pictures. (Rich text has only JPEGs: the engine drops others.) */
  @Test
  void htmlHasThePictures() throws Exception {
    DrawnElementsTest.boot();
    byte[] stored = DocumentWriter.write( DrawnElementsTest.data( "AB-1", "AB-2", "AB-3" ) );
    com.fasterxml.jackson.databind.node.ObjectNode doc = DocumentSaveTest.doc( stored );
    com.fasterxml.jackson.databind.node.ObjectNode n = PaletteInsertTest.insert(
      (com.fasterxml.jackson.databind.node.ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "simple-barcodes", 0 );
    ( (com.fasterxml.jackson.databind.node.ObjectNode) n.get( "styles" ) ).put( "x", "60" ).put( "y", "0" ).put( "min-width", "200" ).put( "min-height", "40" );
    DrawnElementsTest.field( "V" ).accept( n );
    byte[] prpt = ReportPreview.edited( stored, doc );

    String html = new String( export( prpt, ReportExport.Format.HTML ).bytes(), StandardCharsets.UTF_8 );
    java.util.List<String> images = DrawnElementsTest.images( JsonNodeFactory.instance.objectNode().put( "html", html ) );
    assertEquals( 3, images.size(), html );
    for ( String image : images ) {
      assertTrue( DrawnElementsTest.ink( image ) > 100, "a barcode is drawn" );
    }
    assertFalse( html.contains( "img-" ), "every picture's place is filled" );
    assertTrue( html.contains( "<style" ), "the styles are in the page" );
  }
}
