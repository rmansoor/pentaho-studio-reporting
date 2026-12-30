/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.6 (CWBA-235): morph changes an element's type in place, keeping what the new type has. */
class MorphTest {
  static final String CORE = DocumentSaveTest.CORE;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot(); // its palette defaults
  }

  @Test
  void aMessageBecomesADateFieldAndALabelATextField() throws Exception {
    byte[] blank = BlankReport.create( "Morph" );
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ArrayNode kids = (ArrayNode) PaletteInsertTest.details( edited ).withArray( "children" );
    ObjectNode msg = PaletteInsertTest.insert( kids, "message", 0 );
    PaletteInsertTest.core( msg ).put( "value", "Ordered $(ORDERDATE, date, MMMM dd, yyyy)" );
    ObjectNode label = PaletteInsertTest.insert( kids, "label", 1 );
    label.put( "name", "keepMe" );
    label.with( "styles" ).put( "font-size", "14" );
    byte[] stored = DocumentSave.save( blank, edited );

    // what the designer sends after morphing both (it drops what the new types don't have, as Report Designer does)
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ArrayNode got = (ArrayNode) PaletteInsertTest.details( doc ).get( "children" );
    ObjectNode m = (ObjectNode) got.get( 0 );
    m.put( "type", "date-field" );
    ObjectNode mc = PaletteInsertTest.core( m );
    mc.remove( "value" );
    mc.put( "field", "ORDERDATE" ).put( "format-string", "MMMM dd, yyyy" );
    ObjectNode l = (ObjectNode) got.get( 1 );
    l.put( "type", "text-field" );
    PaletteInsertTest.core( l ).remove( "value" );
    PaletteInsertTest.core( l ).put( "field", "CUSTOMERNAME" );

    byte[] saved = DocumentSave.save( stored, doc );
    MasterReport r = DocumentIO.parse( saved );
    Element d = r.getItemBand().getElement( 0 );
    assertEquals( "date-field", d.getElementTypeName() );
    assertEquals( "ORDERDATE", d.getAttribute( CORE, "field" ) );
    assertEquals( "MMMM dd, yyyy", d.getAttribute( CORE, "format-string" ) );
    assertNull( d.getAttribute( CORE, "value" ) );
    Element t = r.getItemBand().getElement( 1 );
    assertEquals( "text-field", t.getElementTypeName() );
    assertEquals( "keepMe", t.getName(), "the element keeps its name" );
    assertEquals( 14, t.getStyle().getIntStyleProperty( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.FONTSIZE, 0 ), "and its styles" );
    assertNull( DocumentSave.save( saved, DocumentSaveTest.doc( saved ) ) );
  }

  @Test
  void aTextFieldBecomesANumberFieldKeepingItsField() throws Exception {
    // CWBA-808: what the designer sends for Morph into > Number field on a text field
    byte[] blank = BlankReport.create( "Morph" );
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ArrayNode kids = (ArrayNode) PaletteInsertTest.details( edited ).withArray( "children" );
    ObjectNode text = PaletteInsertTest.insert( kids, "text-field", 0 );
    PaletteInsertTest.core( text ).put( "field", "TOTAL" );
    text.with( "styles" ).put( "font-size", "12" );
    byte[] stored = DocumentSave.save( blank, edited );

    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode t = (ObjectNode) PaletteInsertTest.details( doc ).get( "children" ).get( 0 );
    t.put( "type", "number-field" );
    byte[] saved = DocumentSave.save( stored, doc );
    MasterReport r = DocumentIO.parse( saved );
    Element n = r.getItemBand().getElement( 0 );
    assertEquals( "number-field", n.getElementTypeName() );
    assertEquals( "TOTAL", n.getAttribute( CORE, "field" ) );
    assertEquals( 12, n.getStyle().getIntStyleProperty( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.FONTSIZE, 0 ) );
    ObjectNode back = (ObjectNode) PaletteInsertTest.details( DocumentSaveTest.doc( saved ) ).get( "children" ).get( 0 );
    assertEquals( "number-field", back.path( "type" ).asText(), "the designer reads it back as a number field" );
  }

  @Test
  void onlyBetweenBasicTypes() throws Exception {
    byte[] blank = BlankReport.create( "Morph" );
    ObjectNode edited = DocumentSaveTest.doc( blank );
    PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( edited ).withArray( "children" ), "band", 0 );
    byte[] stored = DocumentSave.save( blank, edited );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ( (ObjectNode) PaletteInsertTest.details( doc ).get( "children" ).get( 0 ) ).put( "type", "label" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ) );
    ObjectNode doc2 = DocumentSaveTest.doc( stored );
    ( (ObjectNode) PaletteInsertTest.details( doc2 ).get( "children" ).get( 0 ) ).put( "type", "legacy-chart" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc2 ) );
  }

  /** Review of #44: a label's text becomes an image's source only through the same checks as any image link. */
  @Test
  void morphingToAnImageChecksTheValueLikeAnyImageLink() throws Exception {
    java.util.function.Function<String, java.net.InetAddress[]> real = ImageValues.resolver;
    ImageValues.resolver = h -> {
      try {
        return "example.com".equals( h ) ? new java.net.InetAddress[] { java.net.InetAddress.getByAddress( h, new byte[] { 93, (byte) 184, (byte) 215, 14 } ) }
          : java.net.InetAddress.getAllByName( h );
      } catch ( java.net.UnknownHostException ex ) {
        throw new IllegalArgumentException( ex );
      }
    };
    try {
      for ( String text : new String[] { "http://127.0.0.1/a.png", "http://169.254.169.254/latest/meta-data/", "file:///etc/passwd", "../../secret.png" } ) {
        DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> morphLabelToImage( text ), text );
        assertTrue( r.getMessage().contains( "image" ), text + ": " + r.getMessage() );
      }
      MasterReport ok = DocumentIO.parse( morphLabelToImage( "https://example.com/logo.png" ) );
      assertEquals( "content", ok.getItemBand().getElement( 0 ).getElementTypeName() );
      assertEquals( "https://example.com/logo.png", ok.getItemBand().getElement( 0 ).getAttribute( CORE, "value" ) );
    } finally {
      ImageValues.resolver = real;
    }
  }

  /** A label holding the text, saved, then morphed into an image keeping that value (as the designer sends it). */
  static byte[] morphLabelToImage( String text ) throws Exception {
    byte[] blank = BlankReport.create( "Morph" );
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode label = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( edited ).withArray( "children" ), "label", 0 );
    PaletteInsertTest.core( label ).put( "value", text );
    byte[] stored = DocumentSave.save( blank, edited );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ( (ObjectNode) PaletteInsertTest.details( doc ).get( "children" ).get( 0 ) ).put( "type", "content" );
    return DocumentSave.save( stored, doc );
  }
}
