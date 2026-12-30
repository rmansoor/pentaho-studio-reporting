/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** The report's own files (RD-10.2, CWBA-268): listed, added, replaced and deleted with a save. */
class BundleResourcesTest {
  /** Another image than {@link PaletteInsertTest#PNG}: 2 x 1 pixels. */
  static final String PNG2 = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADUlEQVR4nGP4zwAE/wEHAAH/4iOeWQAAAABJRU5ErkJggg==";
  static byte[] blank;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    blank = BlankReport.create( "Files" );
  }

  private static ObjectNode upload( ArrayNode files, String path, String mime, String base64 ) {
    ObjectNode f = files.addObject().put( "path", path );
    f.putObject( ImageValues.EMBED ).put( "name", path.substring( path.lastIndexOf( '/' ) + 1 ) ).put( "mimeType", mime ).put( "data", base64 );
    return f;
  }

  private static String b64( String text ) {
    return Base64.getEncoder().encodeToString( text.getBytes( StandardCharsets.UTF_8 ) );
  }

  private static ArrayNode files( ObjectNode doc ) {
    return (ArrayNode) doc.get( BundleResources.FIELD );
  }

  /** The .prpt's entries and their bytes. */
  static Map<String, byte[]> zip( byte[] prpt ) throws Exception {
    Map<String, byte[]> out = new LinkedHashMap<>();
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( prpt ) ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        out.put( e.getName(), in.readAllBytes() );
      }
    }
    return out;
  }

  private static List<String> paths( JsonNode files ) {
    List<String> out = new ArrayList<>();
    files.forEach( f -> out.add( f.path( "path" ).asText() ) );
    return out;
  }

  private static byte[] with( byte[] prpt, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    edit.accept( doc );
    return DocumentSave.save( prpt, doc );
  }

  @Test
  void aFileIsAddedReplacedAndDeleted() throws Exception {
    byte[] one = with( blank, d -> {
      upload( files( d ), "images/logo.png", "image/png", PaletteInsertTest.PNG );
      upload( files( d ), "Texts.properties", "text/plain", b64( "title=Sales\n" ) );
    } );
    ObjectNode doc = DocumentSaveTest.doc( one );
    assertEquals( List.of( "Texts.properties", "images/logo.png" ), paths( files( doc ) ) );
    assertEquals( "image/png", files( doc ).get( 1 ).path( "mimeType" ).asText() );
    assertArrayEquals( Base64.getDecoder().decode( PaletteInsertTest.PNG ), zip( one ).get( "images/logo.png" ) );
    assertTrue( new String( zip( one ).get( "META-INF/manifest.xml" ), StandardCharsets.UTF_8 )
      .matches( "(?s).*sticky=\"true\"[^>]*full-path=\"images/logo.png\".*" ), "kept by every later save, as Report Designer keeps it" );

    // a later save that changes something else keeps the files
    byte[] renamed = with( one, d -> d.with( "properties" ).put( "title", "Renamed" ) );
    assertNotNull( renamed );
    assertEquals( List.of( "Texts.properties", "images/logo.png" ), paths( files( DocumentSaveTest.doc( renamed ) ) ) );

    // replaced: the new bytes; the same bytes again are no change
    byte[] two = with( renamed, d -> {
      ArrayNode f = files( d );
      f.remove( 1 );
      upload( f, "images/logo.png", "image/png", PNG2 );
    } );
    assertArrayEquals( Base64.getDecoder().decode( PNG2 ), zip( two ).get( "images/logo.png" ) );
    assertNull( with( two, d -> {
      ArrayNode f = files( d );
      f.remove( 1 );
      upload( f, "images/logo.png", "image/png", PNG2 );
    } ), "the same bytes as stored change nothing" );

    // deleted: left out of the list
    byte[] three = with( two, d -> files( d ).remove( 0 ) );
    assertEquals( List.of( "images/logo.png" ), paths( files( DocumentSaveTest.doc( three ) ) ) );
    assertFalse( zip( three ).containsKey( "Texts.properties" ) );
  }

  @Test
  void anElementCanUseAFileAddedInTheSameSaveAndKeepsItFromBeingDeleted() throws Exception {
    byte[] saved = with( blank, d -> {
      upload( files( d ), "images/logo.png", "image/png", PaletteInsertTest.PNG );
      ObjectNode img = PaletteInsertTest.insert( PasteTest.detailsOf( d ), "content", 0 );
      img.put( "name", "Logo" );
      PaletteInsertTest.core( img ).put( "value", "images/logo.png" );
    } );
    assertNotNull( saved );
    assertTrue( new String( zip( saved ).get( "layout.xml" ), StandardCharsets.UTF_8 ).contains( "images/logo.png" ) );

    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> with( saved, d -> files( d ).removeAll() ) );
    assertTrue( r.getMessage().contains( "Logo" ) && r.getMessage().contains( "images/logo.png" ), r.getMessage() );
    // once the element is gone, the file can go
    byte[] none = with( saved, d -> {
      files( d ).removeAll();
      PasteTest.detailsOf( d ).removeAll();
    } );
    assertTrue( paths( files( DocumentSaveTest.doc( none ) ) ).isEmpty() );
  }

  /** The story's acceptance: an image embedded in an element is replaced, and the new one is what the saved file holds. */
  @Test
  void anEmbeddedImageIsReplacedAndKeptOnSave() throws Exception {
    byte[] first = with( blank, d -> PaletteInsertTest.core( PaletteInsertTest.insert( PasteTest.detailsOf( d ), "content", 0 ) )
      .putObject( "value" ).putObject( ImageValues.EMBED ).put( "name", "old.png" ).put( "mimeType", "image/png" ).put( "data", PaletteInsertTest.PNG ) );
    byte[] second = with( first, d -> PaletteInsertTest.core( (ObjectNode) PasteTest.detailsOf( d ).get( 0 ) )
      .putObject( "value" ).putObject( ImageValues.EMBED ).put( "name", "new.png" ).put( "mimeType", "image/png" ).put( "data", PNG2 ) );
    assertNotNull( second );
    JsonNode value = PaletteInsertTest.core( (ObjectNode) PasteTest.detailsOf( DocumentSaveTest.doc( second ) ).get( 0 ) ).get( "value" );
    assertEquals( "new.png", value.path( DocumentReader.EMBEDDED ).asText(), value.toString() );
    byte[] png2 = Base64.getDecoder().decode( PNG2 );
    byte[] png1 = Base64.getDecoder().decode( PaletteInsertTest.PNG );
    boolean hasNew = false;
    for ( Map.Entry<String, byte[]> e : zip( second ).entrySet() ) {
      assertFalse( java.util.Arrays.equals( png1, e.getValue() ), "the old image is gone: " + e.getKey() );
      hasNew |= e.getKey().startsWith( "resources/" ) && java.util.Arrays.equals( png2, e.getValue() );
    }
    assertTrue( hasNew, "the new image is in the file" );
    // and it stays through a save that changes something else
    byte[] third = with( second, d -> d.with( "properties" ).put( "title", "Again" ) );
    assertTrue( zip( third ).values().stream().anyMatch( v -> java.util.Arrays.equals( png2, v ) ) );
  }

  @Test
  void onlyImagesAndResourceBundlesWithPlainNamesCanBeAdded() throws Exception {
    Map<String, Consumer<ObjectNode>> bad = new LinkedHashMap<>();
    bad.put( "an SVG", d -> upload( files( d ), "images/x.svg", "image/svg+xml", b64( "<svg/>" ) ) );
    bad.put( "a report part", d -> upload( files( d ), "content.xml", "image/png", PaletteInsertTest.PNG ) );
    bad.put( "outside images/", d -> upload( files( d ), "resources/image0.png", "image/png", PaletteInsertTest.PNG ) );
    bad.put( "a path out of the folder", d -> upload( files( d ), "images/../x.png", "image/png", PaletteInsertTest.PNG ) );
    bad.put( "a bundle in a folder", d -> upload( files( d ), "x/Texts.properties", "text/plain", b64( "a=b" ) ) );
    bad.put( "an image of another type", d -> upload( files( d ), "images/x.gif", "image/png", PaletteInsertTest.PNG ) );
    bad.put( "bytes that aren't the image", d -> upload( files( d ), "images/x.png", "image/png", b64( "not a png" ) ) );
    bad.put( "a binary bundle", d -> upload( files( d ), "Texts.properties", "text/plain", Base64.getEncoder().encodeToString( new byte[] { 'a', '=', 0 } ) ) );
    bad.put( "a bundle that doesn't read", d -> upload( files( d ), "Texts.properties", "text/plain", b64( "a=\\uZZZZ" ) ) );
    bad.put( "a file the report doesn't have", d -> files( d ).addObject().put( "path", "images/missing.png" ) );
    bad.put( "the same file twice", d -> {
      upload( files( d ), "images/a.png", "image/png", PaletteInsertTest.PNG );
      upload( files( d ), "images/a.png", "image/png", PNG2 );
    } );
    for ( Map.Entry<String, Consumer<ObjectNode>> b : bad.entrySet() ) {
      assertThrows( DocumentApplier.Refused.class, () -> with( blank, b.getValue() ), b.getKey() );
    }
  }

  @Test
  void aResourceBundleInUseKeepsItsLastFile() throws Exception {
    byte[] inventory = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Inventory.prpt" ).toPath() );
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    // the sticky bundles are listed; images the writer makes from elements are not
    assertEquals( List.of( "InventoryList.properties", "InventoryList_en.properties", "InventoryList_fr.properties" ), paths( files( doc ) ) );
    assertEquals( "InventoryList", BundleResources.base( "InventoryList_fr.properties" ) );
    assertEquals( "InventoryList", BundleResources.base( "InventoryList_en_US.properties" ) );

    byte[] noFrench = with( inventory, d -> files( d ).remove( 2 ) );
    assertEquals( List.of( "InventoryList.properties", "InventoryList_en.properties" ), paths( files( DocumentSaveTest.doc( noFrench ) ) ) );
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> with( inventory, d -> files( d ).removeAll() ) );
    assertTrue( r.getMessage().contains( "InventoryList" ), r.getMessage() );
  }
}
