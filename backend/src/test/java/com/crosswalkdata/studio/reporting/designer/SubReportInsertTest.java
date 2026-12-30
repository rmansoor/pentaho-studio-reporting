/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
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

/** RD-6.1 (CWBA-257): sub-reports inserted (inline and banded, with their skeleton) and removed, saved and read back. */
class SubReportInsertTest {
  static byte[] blank;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    blank = BlankReport.create( "Subs" );
  }

  static ObjectNode node( String id, String type, JsonNode... children ) {
    ObjectNode n = GroupEditorTest.node( id, type );
    ArrayNode k = n.withArray( "children" );
    for ( JsonNode c : children ) {
      k.add( c );
    }
    return n;
  }

  /** A new sub-report as the designer makes it: its bands, one group and the details, a label and a field inside. */
  static ObjectNode skeleton( String key ) {
    ArrayNode header = JsonNodeFactory.instance.arrayNode();
    ObjectNode title = PaletteInsertTest.insert( header, "label", 0 );
    title.put( "id", "new:" + key + "-title" );
    PaletteInsertTest.core( title ).put( "value", "Sub-report " + key );
    ArrayNode details = JsonNodeFactory.instance.arrayNode();
    ObjectNode field = PaletteInsertTest.insert( details, "text-field", 0 );
    field.put( "id", "new:" + key + "-field" );
    PaletteInsertTest.core( field ).put( "field", "PRODUCTLINE" );
    ObjectNode rh = node( "new:" + key + "-rh", "report-header" );
    rh.set( "children", header );
    ObjectNode ib = node( "new:" + key + "-ib", "itemband" );
    ib.set( "children", details );
    ObjectNode sub = node( "new:" + key, "sub-report",
      node( "new:" + key + "-ph", "page-header" ), rh,
      node( "new:" + key + "-g", "relational-group", node( "new:" + key + "-gh", "group-header" ),
        node( "new:" + key + "-gdb", "group-data-body", node( "new:" + key + "-dh", "details-header" ), ib,
          node( "new:" + key + "-nd", "no-data-band" ), node( "new:" + key + "-df", "details-footer" ) ),
        node( "new:" + key + "-gf", "group-footer" ) ),
      node( "new:" + key + "-rf", "report-footer" ), node( "new:" + key + "-pf", "page-footer" ), node( "new:" + key + "-wm", "watermark" ) );
    sub.put( "name", key );
    sub.with( "styles" ).put( "x", "0.0" ).put( "y", "0.0" ).put( "min-width", "300.0" ).put( "min-height", "60.0" );
    return sub;
  }

  /** The master report's own band of that type (not one inside a sub-report). */
  static ObjectNode band( JsonNode doc, String type ) {
    for ( JsonNode c : doc.get( "report" ).get( "children" ) ) {
      if ( type.equals( c.path( "type" ).asText() ) ) {
        return (ObjectNode) c;
      }
    }
    return null;
  }

  @Test
  void inlineAndBandedSubReportsInsertWithTheirContents() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( blank );
    band( doc, "report-header" ).withArray( "children" ).add( skeleton( "Inline" ) );
    band( doc, "report-footer" ).withArray( "subreports" ).add( skeleton( "Banded" ) );

    // the unsaved new sub-report already lays out in its tab, in the designer's ids
    MasterReport copy = DocumentIO.parse( blank );
    java.util.Map<org.pentaho.reporting.engine.classic.core.Element, String> ids = new java.util.IdentityHashMap<>();
    DocumentApplier.apply( copy, DocumentSaveTest.doc( blank ), doc, ids );
    SubReport fresh = SubReports.find( copy, "new:Inline", ids );
    assertNotNull( fresh );
    JsonNode layout = DesignLayout.layoutOf( SubReports.asReport( fresh, copy ), fresh, "new:Inline", ids );
    assertTrue( layout.get( "elements" ).has( "new:Inline-title" ), layout.toString() );

    byte[] saved = DocumentSave.save( blank, doc );
    MasterReport r = DocumentIO.parse( saved );
    ObjectNode again = DocumentReader.read( r, Locale.US );
    JsonNode inline = band( again, "report-header" ).get( "children" ).get( 0 );
    assertEquals( "sub-report", inline.get( "type" ).asText() );
    assertEquals( "Inline", inline.get( "name" ).asText() );
    assertTrue( inline.toString().contains( "Sub-report Inline" ) );
    assertTrue( inline.toString().contains( "PRODUCTLINE" ) );
    JsonNode banded = band( again, "report-footer" ).get( "subreports" );
    assertEquals( 1, banded.size() );
    assertEquals( "Banded", banded.get( 0 ).get( "name" ).asText() );
    assertEquals( 2, SubReportTabTest.subReports( again.get( "report" ), new ArrayList<>() ).size() );
  }

  @Test
  void subReportsAreRemoved() throws Exception {
    byte[] sales = Files.readAllBytes( new java.io.File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    ObjectNode doc = DocumentSaveTest.doc( sales );
    List<ObjectNode> subs = SubReportTabTest.subReports( doc.get( "report" ), new ArrayList<>() );
    String gone = subs.get( 0 ).get( "id" ).asText();
    // take it out of wherever it is: a band's children or its banded list
    removeById( doc.get( "report" ), gone );
    byte[] saved = DocumentSave.save( sales, doc );
    assertEquals( subs.size() - 1, SubReportTabTest.subReports( DocumentSaveTest.doc( saved ).get( "report" ), new ArrayList<>() ).size() );
  }

  static boolean removeById( JsonNode n, String id ) {
    for ( String list : new String[] { "children", "subreports" } ) {
      ArrayNode a = n.has( list ) ? (ArrayNode) n.get( list ) : null;
      if ( a == null ) {
        continue;
      }
      for ( int i = 0; i < a.size(); i++ ) {
        if ( id.equals( a.get( i ).path( "id" ).asText() ) ) {
          a.remove( i );
          return true;
        }
        if ( removeById( a.get( i ), id ) ) {
          return true;
        }
      }
    }
    return false;
  }

  @Test
  void whatCantBeDoneYetIsRefused() throws Exception {
    // a new sub-report with a second group: save it first
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode sub = skeleton( "Grouped" );
    ObjectNode group = (ObjectNode) sub.get( "children" ).get( 2 );
    JsonNode details = group.get( "children" ).get( 1 );
    ObjectNode subBody = node( "new:Grouped-sb", "sub-group-body", node( "new:Grouped-g2", "relational-group", node( "new:Grouped-gh2", "group-header" ), details,
      node( "new:Grouped-gf2", "group-footer" ) ) );
    ( (ArrayNode) group.get( "children" ) ).set( 1, subBody );
    band( doc, "report-header" ).withArray( "children" ).add( sub );
    assertTrue( refused( blank, doc ).contains( "save" ) );

    // an existing sub-report moved to another band
    byte[] sales = Files.readAllBytes( new java.io.File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    ObjectNode s = DocumentSaveTest.doc( sales );
    ObjectNode first = SubReportTabTest.subReports( s.get( "report" ), new ArrayList<>() ).get( 0 );
    ObjectNode moved = first.deepCopy();
    removeById( s.get( "report" ), first.get( "id" ).asText() );
    band( s, "report-footer" ).withArray( "subreports" ).add( moved );
    String why = refused( sales, s );
    assertTrue( why.contains( "moving a sub-report" ) || why.contains( "isn't in the stored report" ), why );
  }

  private static String refused( byte[] stored, ObjectNode edited ) {
    try {
      DocumentSave.save( stored, edited );
      return fail( "saved" );
    } catch ( DocumentApplier.Refused r ) {
      return r.getMessage();
    } catch ( Exception e ) {
      return fail( e );
    }
  }
}
