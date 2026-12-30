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
import org.pentaho.reporting.engine.classic.core.RelationalGroup;

import static org.junit.jupiter.api.Assertions.*;

/** RD-5.1 (CWBA-254): groups added, nested, reordered and removed, with their fields, saved and read back. */
class GroupEditorTest {
  static byte[] blank;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    blank = BlankReport.create( "Groups" );
  }

  static ObjectNode node( String id, String type ) {
    ObjectNode n = JsonNodeFactory.instance.objectNode();
    n.put( "id", id ).put( "type", type );
    n.putObject( "attributes" );
    n.putObject( "styles" );
    n.putObject( "attributeExpressions" );
    n.putObject( "styleExpressions" );
    n.putArray( "children" );
    return n;
  }

  /** A new group around {@code body}, with a label in its header. */
  static ObjectNode group( String key, String field, JsonNode body ) {
    ObjectNode g = node( "new:" + key, "relational-group" );
    g.put( "name", key );
    g.putArray( "fields" ).add( field );
    ObjectNode header = node( "new:" + key + "-h", "group-header" );
    header.with( "styles" ).put( "repeat-header", "true" );
    ObjectNode label = node( "new:" + key + "-l", "label" );
    label.remove( "children" );
    label.with( "attributes" ).putObject( PaletteInsertTest.CORE ).put( "value", "By " + field );
    header.withArray( "children" ).add( label );
    ArrayNode kids = g.withArray( "children" );
    kids.add( header );
    kids.add( body );
    kids.add( node( "new:" + key + "-f", "group-footer" ) );
    return g;
  }

  static ObjectNode root( JsonNode doc ) {
    return (ObjectNode) doc.get( "report" ).get( "children" ).get( GroupChains.ROOT_GROUP );
  }

  /** The groups outermost first: [name, fields, header's first label]. */
  static java.util.List<String> chain( JsonNode doc ) {
    java.util.List<String> out = new java.util.ArrayList<>();
    JsonNode g = root( doc );
    while ( true ) {
      JsonNode header = g.get( "children" ).get( 0 );
      String label = header.path( "children" ).size() > 0 ? header.get( "children" ).get( 0 ).at( "/attributes" ).path( PaletteInsertTest.CORE ).path( "value" ).asText() : "";
      out.add( g.path( "name" ).asText() + ":" + g.path( "fields" ) + ":" + label );
      JsonNode body = g.get( "children" ).get( 1 );
      if ( !"sub-group-body".equals( body.get( "type" ).asText() ) ) {
        assertEquals( "group-data-body", body.get( "type" ).asText() );
        return out;
      }
      g = body.get( "children" ).get( 0 );
    }
  }

  @Test
  void groupsNestReorderAndGoWithTheirBands() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode outer = root( edited );
    outer.put( "name", "Customer" );
    outer.putArray( "fields" ).add( "CUSTOMERNAME" );
    JsonNode details = outer.get( "children" ).get( 1 );
    ObjectNode sub = node( "new:s", "sub-group-body" );
    sub.withArray( "children" ).add( group( "Order", "ORDERNUMBER", details ) );
    ( (ArrayNode) outer.get( "children" ) ).set( 1, sub );
    byte[] saved = DocumentSave.save( blank, edited );
    ObjectNode reopened = DocumentSaveTest.doc( saved );
    assertEquals( java.util.List.of( "Customer:[\"CUSTOMERNAME\"]:", "Order:[\"ORDERNUMBER\"]:By ORDERNUMBER" ), chain( reopened ) );
    JsonNode inner = root( reopened ).get( "children" ).get( 1 ).get( "children" ).get( 0 );
    assertEquals( "true", inner.get( "children" ).get( 0 ).at( "/styles/repeat-header" ).asText(), "the header's options are kept" );
    MasterReport engine = DocumentIO.parse( saved );
    assertEquals( 2, engine.getGroupCount() );
    assertArrayEquals( new String[] { "ORDERNUMBER" }, ( (RelationalGroup) engine.getGroup( 1 ) ).getFieldsArray() );

    // swap them: Order outside, Customer inside; each keeps its header
    ObjectNode swap = reopened.deepCopy();
    ObjectNode c = root( swap );
    ObjectNode o = (ObjectNode) c.get( "children" ).get( 1 ).get( "children" ).get( 0 );
    JsonNode data = o.get( "children" ).get( 1 );
    ObjectNode subBody = (ObjectNode) c.get( "children" ).get( 1 );
    ( (ArrayNode) c.get( "children" ) ).set( 1, data );
    ( (ArrayNode) subBody.get( "children" ) ).set( 0, c );
    ( (ArrayNode) o.get( "children" ) ).set( 1, subBody );
    ( (ArrayNode) swap.get( "report" ).get( "children" ) ).set( GroupChains.ROOT_GROUP, o );
    byte[] swapped = DocumentSave.save( saved, swap );
    assertEquals( java.util.List.of( "Order:[\"ORDERNUMBER\"]:By ORDERNUMBER", "Customer:[\"CUSTOMERNAME\"]:" ), chain( DocumentSaveTest.doc( swapped ) ) );

    // remove the inner one (its header and footer go with it); the details stay
    ObjectNode removed = DocumentSaveTest.doc( swapped );
    ObjectNode top = root( removed );
    JsonNode innerData = top.get( "children" ).get( 1 ).get( "children" ).get( 0 ).get( "children" ).get( 1 );
    ( (ArrayNode) top.get( "children" ) ).set( 1, innerData );
    assertEquals( java.util.List.of( "Order:[\"ORDERNUMBER\"]:By ORDERNUMBER" ), chain( DocumentSaveTest.doc( DocumentSave.save( swapped, removed ) ) ) );
  }

  /**
   * CWBA-807: the browser's copy of a group it added has no group-fields attribute (the server reads the fields back as
   * one too); the next save, about something else, keeps the group's fields.
   */
  @Test
  void aNewGroupKeepsItsFieldsOnTheNextSave() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode outer = root( edited );
    JsonNode details = outer.get( "children" ).get( 1 );
    ObjectNode sub = node( "new:s", "sub-group-body" );
    sub.withArray( "children" ).add( group( "Order", "ORDERNUMBER", details ) );
    ( (ArrayNode) outer.get( "children" ) ).set( 1, sub );
    byte[] saved = DocumentSave.save( blank, edited );

    ObjectNode next = DocumentSaveTest.doc( saved );
    ObjectNode inner = (ObjectNode) root( next ).get( "children" ).get( 1 ).get( "children" ).get( 0 );
    assertEquals( "ORDERNUMBER", inner.at( "/attributes" ).path( PaletteInsertTest.CORE ).path( "group-fields" ).asText(), "read back as an attribute too" );
    ( (ObjectNode) inner.get( "attributes" ) ).removeAll(); // as the browser has the group it added
    ObjectNode label = node( "new:x", "label" );
    label.remove( "children" );
    label.with( "attributes" ).putObject( PaletteInsertTest.CORE ).put( "value", "Order" );
    ( (ArrayNode) inner.get( "children" ).get( 0 ).get( "children" ) ).add( label );
    byte[] again = DocumentSave.save( saved, next );
    assertArrayEquals( new String[] { "ORDERNUMBER" }, ( (RelationalGroup) DocumentIO.parse( again ).getGroup( 1 ) ).getFieldsArray() );

    // the fields still change through "fields", whatever the attribute says
    ObjectNode changed = DocumentSaveTest.doc( again );
    ObjectNode g = (ObjectNode) root( changed ).get( "children" ).get( 1 ).get( "children" ).get( 0 );
    g.putArray( "fields" ).add( "ORDERDATE" );
    assertArrayEquals( new String[] { "ORDERDATE" }, ( (RelationalGroup) DocumentIO.parse( DocumentSave.save( again, changed ) ).getGroup( 1 ) ).getFieldsArray() );
  }

  @Test
  void shapesTheEngineCantHoldAreRefused() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode g = root( edited );
    ( (ArrayNode) g.get( "children" ) ).set( 1, node( "new:d", "group-data-body" ) );
    assertTrue( refused( edited ).contains( "one details body" ) );

    edited = DocumentSaveTest.doc( blank );
    ( (ArrayNode) root( edited ).get( "children" ) ).remove( 2 );
    assertTrue( refused( edited ).contains( "a header, a body and a footer" ) );

    edited = DocumentSaveTest.doc( blank );
    root( edited ).putArray( "fields" ).add( "A" ).add( "A" );
    assertTrue( refused( edited ).contains( "listed twice" ) );

    edited = DocumentSaveTest.doc( blank );
    ( (ArrayNode) edited.get( "report" ).get( "children" ) ).remove( 0 );
    assertTrue( refused( edited ).contains( "fixed structure" ), "the report's other bands still can't change" );
  }

  private static String refused( ObjectNode edited ) {
    try {
      DocumentSave.save( blank, edited );
      return fail( "saved" );
    } catch ( DocumentApplier.Refused r ) {
      return r.getMessage();
    } catch ( Exception e ) {
      return fail( e );
    }
  }
}
