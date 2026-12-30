/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-0.6 (CWBA-228): parts the web designer can't edit yet open read-only, are kept exactly as they are when the
 * report is saved, and can still be moved or deleted whole.
 */
class ReadOnlyFallbackTest {
  static byte[] inventory;
  static byte[] script;
  static final String EXTERNAL = "external-element-field";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    // RD-11.1 made the table of contents and the index editable; an element type the web doesn't edit stands in for them
    org.pentaho.reporting.engine.classic.core.MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Inventory.prpt" ).toPath() ) );
    org.pentaho.reporting.engine.classic.core.Element external = new org.pentaho.reporting.engine.classic.core.Element();
    external.setElementType( new org.pentaho.reporting.engine.classic.core.filter.types.ExternalElementType() );
    external.setName( "outside" );
    external.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_WIDTH, 50f );
    external.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_HEIGHT, 20f );
    r.getReportHeader().addElement( external );
    inventory = DocumentWriter.write( r );
    script = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Advanced/ScriptDataSource.prpt" ).toPath() );
  }

  /** Elements outside read-only parts (editing inside one changes it, which is refused). */
  static ObjectNode editable( JsonNode n, java.util.function.Predicate<JsonNode> p ) {
    if ( n.has( "readOnly" ) ) return null;
    if ( p.test( n ) ) return (ObjectNode) n;
    for ( String l : new String[] { "children", "subreports" } ) {
      for ( JsonNode c : n.path( l ) ) {
        ObjectNode f = editable( c, p );
        if ( f != null ) return f;
      }
    }
    return null;
  }

  static List<ObjectNode> editableBands( JsonNode n, List<ObjectNode> out ) {
    if ( n.has( "readOnly" ) ) return out;
    if ( "band".equals( n.path( "type" ).asText() ) || n.path( "type" ).asText().endsWith( "-header" ) || n.path( "type" ).asText().endsWith( "-footer" ) || "itemband".equals( n.path( "type" ).asText() ) ) out.add( (ObjectNode) n );
    for ( String l : new String[] { "children", "subreports" } ) n.path( l ).forEach( c -> editableBands( c, out ) );
    return out;
  }

  static List<ObjectNode> ofType( JsonNode n, String type, List<ObjectNode> out ) {
    if ( type.equals( n.path( "type" ).asText() ) ) out.add( (ObjectNode) n );
    for ( String l : new String[] { "children", "subreports" } ) n.path( l ).forEach( c -> ofType( c, type, out ) );
    return out;
  }

  @Test
  void unsupportedPartsAreMarkedWithTheirReason() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    List<ObjectNode> found = ofType( doc.get( "report" ), EXTERNAL, new ArrayList<>() );
    assertFalse( found.isEmpty(), EXTERNAL + " in the report" );
    assertTrue( found.get( 0 ).path( "readOnly" ).asText().contains( "isn't edited on the web" ), found.get( 0 ).toString() );
    assertTrue( ofType( doc.get( "report" ), "label", new ArrayList<>() ).stream().noneMatch( n -> n.has( "readOnly" ) ), "labels are editable" );

    ObjectNode s = DocumentSaveTest.doc( script );
    JsonNode ds = s.at( "/report/dataSources/0" );
    assertTrue( ds.get( "restricted" ).asBoolean(), "a scripting data source is restricted" );
    assertEquals( ScriptSources.OFF, ds.get( "readOnly" ).asText(), "read-only while scripting is off (RD-13.4)" );
  }

  @Test
  void savingKeepsReadOnlyPartsExactly() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( inventory );
    ObjectNode label = editable( edited.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
    label.put( "name", "editedNextToReadOnlyParts" );
    ObjectNode reopened = DocumentSaveTest.doc( DocumentSave.save( inventory, edited ) );
    assertEquals( List.of(), DocumentSaveTest.diff( edited, reopened ), "the read-only element and the rest come back as they were" );

    ObjectNode s = DocumentSaveTest.doc( script );
    ObjectNode l2 = editable( s.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
    l2.put( "name", "editedNextToAScript" );
    ObjectNode s2 = DocumentSaveTest.doc( DocumentSave.save( script, s ) );
    assertEquals( s.at( "/report/dataSources" ), s2.at( "/report/dataSources" ), "the scripting data source is kept" );
  }

  @Test
  void readOnlyPartsCanBeMovedButNotEdited() throws Exception {
    ObjectNode edit = DocumentSaveTest.doc( inventory );
    ObjectNode toc = ofType( edit.get( "report" ), EXTERNAL, new ArrayList<>() ).get( 0 );
    ( (ObjectNode) toc.get( "styles" ) ).put( "font-size", "30" );
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, edit ) );
    assertTrue( r.getMessage().contains( "Report Designer" ) );

    ObjectNode add = DocumentSaveTest.doc( inventory );
    ObjectNode band = editableBands( add.get( "report" ), new ArrayList<>() ).get( 0 );
    ( (ArrayNode) band.get( "children" ) ).addObject().put( "id", "new:t" ).put( "type", EXTERNAL );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, add ) );

    // the barcode next to them (editable since RD-8.3) moves into another band
    ObjectNode move = DocumentSaveTest.doc( inventory );
    ObjectNode barcode = ofType( move.get( "report" ), "simple-barcodes", new ArrayList<>() ).get( 0 );
    String barcodeName = barcode.path( "name" ).asText( null );
    ObjectNode from = parentOf( move.get( "report" ), barcode.get( "id" ).asText() );
    ObjectNode to = editableBands( move.get( "report" ), new ArrayList<>() ).stream().filter( b -> b != from ).findFirst().orElseThrow();
    ArrayNode fk = (ArrayNode) from.get( "children" );
    for ( int i = 0; i < fk.size(); i++ ) {
      if ( fk.get( i ) == barcode ) {
        fk.remove( i );
        break;
      }
    }
    ( (ArrayNode) to.get( "children" ) ).add( barcode );
    ObjectNode after = DocumentSaveTest.doc( DocumentSave.save( inventory, move ) );
    List<ObjectNode> moved = ofType( after.get( "report" ), "simple-barcodes", new ArrayList<>() );
    assertEquals( 1, moved.size() );
    if ( barcodeName != null ) assertEquals( barcodeName, moved.get( 0 ).path( "name" ).asText() );
  }

  static ObjectNode parentOf( JsonNode n, String id ) {
    for ( JsonNode c : n.path( "children" ) ) {
      if ( id.equals( c.path( "id" ).asText() ) ) return (ObjectNode) n;
      ObjectNode p = parentOf( c, id );
      if ( p != null ) return p;
    }
    for ( JsonNode c : n.path( "subreports" ) ) {
      ObjectNode p = parentOf( c, id );
      if ( p != null ) return p;
    }
    return null;
  }

  /** A document from the browser (whole numbers without ".0") still saves next to read-only parts. */
  @Test
  void browserFormDocumentsSaveNextToReadOnlyParts() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    ObjectNode asBrowser = (ObjectNode) org.pentaho.studio.util.Json.MAPPER.readTree(
      org.pentaho.studio.util.Json.MAPPER.writeValueAsString( doc ).replaceAll( "(\\d)\\.0([,}\\]])", "$1$2" ) );
    assertNull( DocumentSave.save( inventory, asBrowser ), "unchanged" );
    ObjectNode label = editable( asBrowser.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
    label.put( "name", "editedInBrowserForm" );
    assertNotNull( DocumentSave.save( inventory, asBrowser ) );
  }
}
