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

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-1.7 (CWBA-236): what the designer pastes arrives as new elements (new: ids), so the save checks every value as for
 * any insert: types, converters, image values, expressions.
 */
class PasteTest {
  static final String CORE = DocumentSaveTest.CORE;
  static byte[] blank;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    blank = BlankReport.create( "Paste" );
  }

  static ArrayNode detailsOf( ObjectNode doc ) {
    return (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" );
  }

  /** An element of another report as the designer pastes it: a copy with a new: id. */
  static ObjectNode pasted( JsonNode from, String id ) {
    ObjectNode n = from.deepCopy();
    n.put( "id", id );
    return n;
  }

  @Test
  void anElementFromAnotherReportKeepsItsValuesStylesAndExpressions() throws Exception {
    byte[] income = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Financial Reports/Income Statement.prpt" ).toPath() );
    ObjectNode source = DocumentSaveTest.doc( income );
    ObjectNode copied = DocumentSaveTest.find( source.get( "report" ), n -> "text-field".equals( n.path( "type" ).asText() ) && n.path( "styles" ).size() > 3 );
    assertNotNull( copied );
    // the copy carries a style expression (as one made in Report Designer would)
    ObjectNode fx = ( (ObjectNode) copied.get( "styleExpressions" ) ).putObject( "visible" );
    fx.put( "class", "org.pentaho.reporting.engine.classic.core.function.FormulaExpression" );
    fx.putObject( "properties" ).put( "formula", "=[AMOUNT] > 0" );
    ObjectNode target = DocumentSaveTest.doc( blank );
    detailsOf( target ).add( pasted( copied, "new:paste-1" ) );
    JsonNode got = PaletteInsertTest.details( DocumentSaveTest.doc( DocumentSave.save( blank, target ) ) ).get( "children" ).get( 0 );
    assertEquals( copied.get( "type" ), got.get( "type" ) );
    assertEquals( copied.at( "/attributes" ).get( CORE ), got.at( "/attributes" ).get( CORE ) );
    copied.get( "styles" ).fields().forEachRemaining( s -> assertEquals( s.getValue().asText(), got.get( "styles" ).path( s.getKey() ).asText(), s.getKey() ) );
    copied.get( "styleExpressions" ).fields().forEachRemaining( x ->
      assertEquals( x.getValue().at( "/properties/formula" ), got.at( "/styleExpressions/" + x.getKey() + "/properties/formula" ), x.getKey() ) );
  }

  @Test
  void anEmbeddedImageIsMarkedAndCantBePastedAsAReference() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode img = PaletteInsertTest.insert( detailsOf( edited ), "content", 0 );
    PaletteInsertTest.core( img ).putObject( "value" ).putObject( "$embed" ).put( "name", "logo.png" ).put( "mimeType", "image/png" ).put( "data", PaletteInsertTest.PNG );
    byte[] withImage = DocumentSave.save( blank, edited );
    ObjectNode doc = DocumentSaveTest.doc( withImage );
    JsonNode stored = PaletteInsertTest.details( doc ).get( "children" ).get( 0 );
    assertEquals( "logo.png", stored.at( "/attributes" ).get( CORE ).get( "value" ).path( "$embedded" ).asText(), "the reader marks the embedded image" );
    assertNull( DocumentSave.save( withImage, doc ), "the mark changes nothing when the report is saved again" );

    // pasted elsewhere, in the same report or another, it is refused with a clear message
    for ( byte[] into : new byte[][] { withImage, blank } ) {
      ObjectNode target = DocumentSaveTest.doc( into );
      detailsOf( target ).add( pasted( stored, "new:paste-img" ) );
      DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( into, target ) );
      assertTrue( r.getMessage().contains( "embedded" ), r.getMessage() );
    }
    // carried as an upload ($embed) it goes through the image checks and is embedded again
    ObjectNode target = DocumentSaveTest.doc( blank );
    ObjectNode again = pasted( stored, "new:paste-img2" );
    PaletteInsertTest.core( again ).putObject( "value" ).putObject( "$embed" ).put( "name", "logo.png" ).put( "mimeType", "image/png" ).put( "data", PaletteInsertTest.PNG );
    detailsOf( target ).add( again );
    assertNotNull( DocumentSave.save( blank, target ) );
  }

  @Test
  void pastedValuesGoThroughTheSameChecksAsAnInsert() throws Exception {
    ObjectNode chart = DocumentSaveTest.doc( blank );
    ObjectNode c = detailsOf( chart ).addObject();
    c.put( "id", "new:paste-chart" ).put( "type", "legacy-chart" );
    c.putObject( "attributes" );
    c.putObject( "styles" );
    c.putObject( "attributeExpressions" );
    c.putObject( "styleExpressions" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, chart ), "a chart without its type isn't added" );

    for ( String bad : new String[] { "file:///etc/passwd", "http://127.0.0.1/a.png", "resources/not-in-this-report.png" } ) {
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode img = PaletteInsertTest.insert( detailsOf( doc ), "content", 0 );
      img.put( "id", "new:paste-bad" );
      PaletteInsertTest.core( img ).put( "value", bad );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), bad );
    }
    ObjectNode script = DocumentSaveTest.doc( blank );
    ObjectNode l = PaletteInsertTest.insert( detailsOf( script ), "label", 0 );
    ObjectNode x = ( (ObjectNode) l.get( "styleExpressions" ) ).putObject( "visible" );
    x.put( "class", "org.pentaho.reporting.engine.classic.extensions.legacy.BSHExpression" );
    x.putObject( "properties" ).put( "expression", "System.exit(0)" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, script ), "script expressions aren't pasted" );
  }
}
