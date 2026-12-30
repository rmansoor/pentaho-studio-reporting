/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-827: the editor's preview (the report compiled for this run) and the viewer (the saved .prpt, read back and run
 * by the engine as the reporting plugin does) show the same pages: the same title, run date, rows and totals.
 */
class PreviewMatchesViewerTest {
  private static final JsonNode SPEC = Json.parse( "{\"kind\":\"report\",\"title\":\"UX review inventory\","
    + "\"columns\":[{\"column\":\"P\",\"caption\":\"Product Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"column\":\"N\",\"caption\":\"Product Name\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"column\":\"Q\",\"caption\":\"Quantity In Stock\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\"}],"
    + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private static TableDataFactory data() {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "P", "N", "Q" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( int i = 0; i < 110; i++ ) {
      m.addRow( new Object[] { "Classic Cars", "Car " + i, 100.0 + i } );
    }
    return new TableDataFactory( "default", m );
  }

  private static MasterReport compiled() {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, SPEC );
    r.setDataFactory( data() );
    r.setQuery( "default" );
    return FixedClock.set( r ); // both render at one moment, so the run's date and time match
  }

  /** As saved: written as a .prpt and read back, as the reporting plugin opens it. */
  private static MasterReport saved() throws Exception {
    byte[] prpt = PrptExporter.write( compiled(), null, null );
    ResourceManager rm = new ResourceManager();
    MasterReport r = (MasterReport) rm.createDirectly( prpt, MasterReport.class ).getResource();
    r.setDataFactory( data() ); // the saved file's own query runs on the server; the same rows here
    r.setQuery( "default" );
    return FixedClock.set( r ); // both render at one moment, so the run's date and time match
  }

  private static String text( MasterReport r, int page ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ReportRenderResource.pagedHtml( r, page, out );
    return out.toString( StandardCharsets.UTF_8 ).replaceAll( "(?s)<style.*?</style>", "" ).replaceAll( "<[^>]+>", " " )
      .replace( "&nbsp;", " " ).replaceAll( "\\s+", " " ).trim();
  }

  @Test
  void theSavedReportShowsWhatThePreviewShows() throws Exception {
    ByteArrayOutputStream tmp = new ByteArrayOutputStream();
    int pages = ReportRenderResource.pagedHtml( compiled(), 0, tmp );
    assertEquals( pages, ReportRenderResource.pagedHtml( saved(), 0, new ByteArrayOutputStream() ), "same page count" );
    for ( int p : new int[] { 0, pages - 1 } ) {
      String preview = text( compiled(), p );
      String viewer = text( saved(), p );
      assertEquals( preview, viewer, "page " + ( p + 1 ) );
    }
    String first = text( saved(), 0 );
    assertTrue( first.startsWith( "UX review inventory" ), first.substring( 0, Math.min( 200, first.length() ) ) );
    assertTrue( first.contains( ReportBandsTest.today() ), "the date it is read, not the date it was saved" );
  }
}
