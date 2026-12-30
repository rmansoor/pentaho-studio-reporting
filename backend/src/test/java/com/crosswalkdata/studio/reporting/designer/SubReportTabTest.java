/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** RD-6.1 (CWBA-257): Sales Summary's two sub-reports open on their own, and edits in them save in the parent bundle. */
class SubReportTabTest {
  static byte[] sales;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    sales = Files.readAllBytes( new java.io.File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
  }

  /** The document's sub-reports, inline and banded: their nodes. */
  static List<ObjectNode> subReports( JsonNode n, List<ObjectNode> out ) {
    if ( "sub-report".equals( n.path( "type" ).asText() ) ) {
      out.add( (ObjectNode) n );
    }
    n.path( "children" ).forEach( c -> subReports( c, out ) );
    n.path( "subreports" ).forEach( c -> subReports( c, out ) );
    return out;
  }

  @Test
  void eachSubReportLaysOutInItsOwnIds() throws Exception {
    MasterReport report = DocumentIO.parse( sales );
    ObjectNode doc = DocumentReader.read( report, Locale.US );
    List<ObjectNode> subs = subReports( doc.get( "report" ), new ArrayList<>() );
    assertEquals( 2, subs.size(), "Sales Summary has two sub-reports" );
    for ( ObjectNode s : subs ) {
      String id = s.get( "id" ).asText();
      SubReport sub = SubReports.find( report, id, null );
      assertNotNull( sub, id );
      MasterReport own = SubReports.asReport( sub, report );
      assertNotNull( own.getDataFactory(), "its own SQL data source" );
      JsonNode layout = DesignLayout.layoutOf( own, sub, id, null );
      assertTrue( layout.get( "elements" ).size() > 0, id + ": elements laid out" );
      layout.get( "elements" ).fieldNames().forEachRemaining( e -> assertTrue( e.startsWith( id + "." ), "in the sub-report's ids: " + e ) );
      layout.get( "bands" ).fieldNames().forEachRemaining( b -> assertTrue( b.startsWith( id + "." ), b ) );
      // its fields: the parameters it imports (its SQL isn't run in tests: no database)
      ObjectNode fields = DesignerFields.fields( own, 1000, null );
      List<String> names = new ArrayList<>();
      fields.get( "fields" ).forEach( f -> names.add( f.get( "name" ).asText() ) );
      for ( JsonNode m : s.path( "inputMappings" ) ) {
        String alias = m.path( "alias" ).asText();
        if ( !alias.isEmpty() && !"*".equals( alias ) ) {
          assertTrue( names.contains( alias ), "imported " + alias + " in " + names );
        }
      }
    }
    // the parent is unchanged by wrapping its sub-reports
    assertEquals( DocumentReader.read( DocumentIO.parse( sales ), Locale.US ).toString(), DocumentReader.read( report, Locale.US ).toString() );
  }

  @Test
  void anEditInsideASubReportSavesInTheParentBundle() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sales );
    ObjectNode sub = subReports( doc.get( "report" ), new ArrayList<>() ).get( 0 );
    // its own report footer gets a label (whatever else it holds may be read-only on the web, such as charts)
    ObjectNode footer = DocumentSaveTest.find( sub, n -> "report-footer".equals( n.path( "type" ).asText() ) );
    assertNotNull( footer, "the sub-report's own report footer" );
    PaletteInsertTest.insert( (com.fasterxml.jackson.databind.node.ArrayNode) footer.withArray( "children" ), "label", 0 )
      .put( "name", "edited-in-its-own-tab" );
    String subId = sub.get( "id" ).asText();
    byte[] saved = DocumentSave.save( sales, doc );
    MasterReport reopened = DocumentIO.parse( saved );
    ObjectNode again = DocumentReader.read( reopened, Locale.US );
    ObjectNode sub2 = subReports( again.get( "report" ), new ArrayList<>() ).get( 0 );
    assertEquals( subId, sub2.get( "id" ).asText() );
    ObjectNode edited = DocumentSaveTest.find( sub2, n -> "edited-in-its-own-tab".equals( n.path( "name" ).asText() ) );
    assertNotNull( edited, "the edit is in the saved sub-report" );
    assertEquals( "label", edited.get( "type" ).asText() );
    assertNotNull( SubReports.find( reopened, subId, null ).getDataFactory(), "its data source kept" );
  }
}
