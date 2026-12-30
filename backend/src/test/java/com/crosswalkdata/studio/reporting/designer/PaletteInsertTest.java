/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;

import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.3 (CWBA-232): every palette type inserts with Report Designer's defaults and saves. */
class PaletteInsertTest {
  static final String CORE = DocumentSaveTest.CORE;
  /** A 1 x 1 PNG. */
  static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==";
  static byte[] blank;
  static Map<String, JsonNode> palette = new HashMap<>();

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    blank = BlankReport.create( "Palette" );
    // no network in tests: example.com is a public address, intranet.example.com a private one, the rest as the JVM resolves
    ImageValues.resolver = h -> {
      try {
        if ( "example.com".equals( h ) ) return new java.net.InetAddress[] { java.net.InetAddress.getByAddress( h, new byte[] { 93, (byte) 184, (byte) 215, 14 } ) };
        if ( "intranet.example.com".equals( h ) ) return new java.net.InetAddress[] { java.net.InetAddress.getByAddress( h, new byte[] { 93, (byte) 184, (byte) 215, 15 } ), java.net.InetAddress.getByAddress( h, new byte[] { 10, 1, 2, 3 } ) };
        if ( "nowhere.invalid".equals( h ) ) throw new java.net.UnknownHostException( h );
        return java.net.InetAddress.getAllByName( h );
      } catch ( java.net.UnknownHostException ex ) {
        throw new IllegalArgumentException( ex );
      }
    };
    for ( JsonNode n : DesignerMetadata.get( Locale.US ).get( "elements" ) ) {
      if ( n.path( "insertable" ).asBoolean() ) {
        palette.put( n.get( "name" ).asText(), n );
      }
    }
  }

  @Test
  void thePaletteHasReportDesignersDefaults() {
    assertEquals( WebEditable.PALETTE.size(), palette.size(), "every palette type is offered: " + palette.keySet() );
    JsonNode label = palette.get( "label" ).get( "defaults" );
    assertEquals( "Label", label.at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    assertEquals( 100.0, label.at( "/styles/min-width" ).asDouble() );
    assertEquals( 20.0, label.at( "/styles/min-height" ).asDouble() );
    assertEquals( "Message", palette.get( "message" ).get( "defaults" ).at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    JsonNode image = palette.get( "content" ).get( "defaults" ).get( "styles" );
    assertEquals( 50.0, image.get( "min-width" ).asDouble(), "an image is 50 x 50 pt" );
    assertEquals( "true", image.get( "scale" ).asText() );
    assertEquals( "true", image.get( "keepAspectRatio" ).asText() );
    assertEquals( 0.0, palette.get( "horizontal-line" ).get( "defaults" ).at( "/styles/min-height" ).asDouble() );
    assertEquals( 0.0, palette.get( "vertical-line" ).get( "defaults" ).at( "/styles/min-width" ).asDouble() );
    assertEquals( "true", palette.get( "rectangle" ).get( "defaults" ).at( "/styles/draw-shape" ).asText() );
    assertEquals( 100.0, palette.get( "band" ).get( "defaults" ).at( "/styles/min-width" ).asDouble() );
    assertTrue( palette.get( "band" ).get( "container" ).asBoolean() );
    assertEquals( 280.0, palette.get( "legacy-chart" ).get( "defaults" ).at( "/styles/min-width" ).asDouble(), "a chart is 280 x 190 pt" );
    assertFalse( palette.containsKey( "sub-report" ), "sub-reports come later" );
  }

  static ObjectNode insert( ArrayNode into, String type, int i ) {
    ObjectNode n = into.addObject();
    n.put( "id", "new:p-" + i ).put( "type", type );
    JsonNode d = palette.get( type ).get( "defaults" );
    n.set( "attributes", d.get( "attributes" ).deepCopy() );
    ObjectNode st = d.get( "styles" ).deepCopy();
    st.put( "x", String.valueOf( 10 * i ) ).put( "y", "4" );
    n.set( "styles", st );
    n.putObject( "attributeExpressions" );
    if ( ChartSources.TYPE.equals( type ) ) {
      ( (ObjectNode) n.get( "attributeExpressions" ) ).putObject( CORE ).putObject( "value" ).put( "class", ChartEditTest.P + "BarChartExpression" ).putObject( "properties" );
    }
    n.putObject( "styleExpressions" );
    if ( "band".equals( type ) ) {
      n.putArray( "children" );
    }
    return n;
  }

  static ObjectNode details( ObjectNode doc ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> "itemband".equals( n.path( "type" ).asText() ) );
  }

  static ObjectNode core( ObjectNode el ) {
    ObjectNode a = (ObjectNode) el.get( "attributes" );
    return a.has( CORE ) ? (ObjectNode) a.get( CORE ) : a.putObject( CORE );
  }

  @Test
  void eachTypeInsertsWithItsDefaultsAndSaves() throws Exception {
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ArrayNode kids = (ArrayNode) details( edited ).withArray( "children" );
    int i = 0;
    for ( String type : WebEditable.PALETTE ) {
      ObjectNode n = insert( kids, type, i++ );
      if ( type.endsWith( "-field" ) ) {
        core( n ).put( "field", "CUSTOMERNAME" );
      }
    }
    ObjectNode url = insert( kids, "content", i++ );
    core( url ).put( "value", "https://example.com/logo.png" );
    ObjectNode embedded = insert( kids, "content", i++ );
    core( embedded ).putObject( "value" ).putObject( "$embed" ).put( "name", "logo.png" ).put( "mimeType", "image/png" ).put( "data", PNG );

    // the edited document lays out, embedded image included
    MasterReport copy = DocumentIO.parse( blank );
    Map<org.pentaho.reporting.engine.classic.core.Element, String> ids = new java.util.IdentityHashMap<>();
    DocumentApplier.apply( copy, DocumentSaveTest.doc( blank ), edited, ids );
    JsonNode layout = DesignLayout.layout( copy, ids );
    assertTrue( layout.get( "elements" ).has( "new:p-0" ), "new elements are laid out under the designer's ids" );
    assertEquals( 100.0, layout.get( "elements" ).get( "new:p-0" ).get( "width" ).asDouble(), 0.01, "a label is 100 pt wide" );

    byte[] saved = DocumentSave.save( blank, edited );
    ObjectNode reopened = DocumentSaveTest.doc( saved );
    JsonNode got = details( reopened ).get( "children" );
    assertEquals( WebEditable.PALETTE.size() + 2, got.size() );
    for ( int k = 0; k < WebEditable.PALETTE.size(); k++ ) {
      String type = WebEditable.PALETTE.get( k );
      JsonNode g = got.get( k );
      assertEquals( type, g.get( "type" ).asText() );
      palette.get( type ).get( "defaults" ).get( "styles" ).fields().forEachRemaining( s ->
        assertEquals( s.getValue().asText(), g.get( "styles" ).path( s.getKey() ).asText(), type + " keeps " + s.getKey() ) );
      assertEquals( 10.0 * k, g.at( "/styles/x" ).asDouble(), type + " is where it was dropped" );
    }
    assertEquals( "Label", got.get( 0 ).at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    assertEquals( "CUSTOMERNAME", got.get( WebEditable.PALETTE.indexOf( "content-field" ) ).at( "/attributes" ).get( CORE ).get( "field" ).asText() );
    assertEquals( "https://example.com/logo.png", got.get( WebEditable.PALETTE.size() ).at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    // embedded as Report Designer embeds: a bundle entry (the engine reads it back as the image's bytes)
    String entry = null;
    for ( JsonNode b : reopened.get( "bundle" ) ) {
      if ( b.get( "path" ).asText().matches( "resources/image\\d*\\.png" ) && "image/png".equals( b.get( "mimeType" ).asText() ) ) {
        entry = b.get( "path" ).asText();
      }
    }
    assertNotNull( entry, "the upload is embedded in the bundle: " + reopened.get( "bundle" ) );
    MasterReport again = DocumentIO.parse( saved );
    assertArrayEquals( Base64.getDecoder().decode( PNG ), again.getBundle().getEntryAsStream( entry ).readAllBytes() );
    Object key = again.getItemBand().getElement( WebEditable.PALETTE.size() + 1 ).getAttribute( CORE, "value" );
    assertTrue( key instanceof org.pentaho.reporting.libraries.resourceloader.ResourceKey, "the image's value is its key: " + key );
    assertArrayEquals( Base64.getDecoder().decode( PNG ), (byte[]) ( (org.pentaho.reporting.libraries.resourceloader.ResourceKey) key ).getIdentifier() );

    // saving again without changes keeps the embedded image as it is
    assertNull( DocumentSave.save( saved, reopened ) );
  }

  @Test
  void imageValuesThatAreNotWebAddressesOrRealImagesAreRefused() throws Exception {
    Map<String, java.util.function.Consumer<ObjectNode>> bad = new java.util.LinkedHashMap<>();
    bad.put( "a local file", n -> core( n ).put( "value", "file:/etc/passwd" ) );
    bad.put( "a jar address", n -> core( n ).put( "value", "jar:file:/x.jar!/a.png" ) );
    bad.put( "a relative path outside the report", n -> core( n ).put( "value", "../../secret.png" ) );
    bad.put( "an SVG", n -> core( n ).putObject( "value" ).putObject( "$embed" ).put( "mimeType", "image/svg+xml" )
      .put( "data", Base64.getEncoder().encodeToString( "<svg/>".getBytes() ) ) );
    bad.put( "bytes that aren't the claimed type", n -> core( n ).putObject( "value" ).putObject( "$embed" ).put( "mimeType", "image/png" )
      .put( "data", Base64.getEncoder().encodeToString( "GIF89a....".getBytes() ) ) );
    bad.put( "a file the report doesn't have", n -> core( n ).putObject( "value" ).put( "$resource", "resources/missing.png" ) );
    bad.put( "too large", n -> core( n ).putObject( "value" ).putObject( "$embed" ).put( "mimeType", "image/png" )
      .put( "data", "A".repeat( ( ImageValues.MAX_BYTES / 3 + 2 ) * 4 ) ) );
    // review of #41: links that would make the server call itself or its private network when the report runs
    for ( String u : new String[] { "http://localhost/a.png", "http://127.0.0.1/a.png", "http://169.254.169.254/latest/meta-data/",
      "http://[::1]/a.png", "http://10.0.0.5/a.png", "http://192.168.1.1/a.png", "http://172.16.0.1/a.png", "http://0.0.0.0/a.png",
      "http://[fd00::1]/a.png", "http://[::ffff:127.0.0.1]/a.png", "http://100.64.0.1/a.png", "https://user:pw@example.com/a.png",
      "https://intranet.example.com/a.png", "https://nowhere.invalid/a.png" } ) {
      bad.put( u, n -> core( n ).put( "value", u ) );
    }
    bad.put( "an image with more pixels than the cap", n -> core( n ).putObject( "value" ).putObject( "$embed" ).put( "mimeType", "image/png" )
      .put( "data", Base64.getEncoder().encodeToString( hugePng() ) ) );
    for ( Map.Entry<String, java.util.function.Consumer<ObjectNode>> b : bad.entrySet() ) {
      ObjectNode edited = DocumentSaveTest.doc( blank );
      ObjectNode n = insert( (ArrayNode) details( edited ).withArray( "children" ), "content", 0 );
      b.getValue().accept( n );
      DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, edited ), b.getKey() );
      if ( b.getKey().startsWith( "http" ) ) {
        assertTrue( r.getMessage().matches( ".*(private network|couldn't be found|user name).*" ), b.getKey() + ": " + r.getMessage() );
      }
      if ( b.getKey().contains( "pixels" ) ) {
        assertTrue( r.getMessage().contains( "megapixels" ), r.getMessage() );
      }
    }
  }

  /** A few kilobytes that decode to 50 megapixels. */
  static byte[] hugePng() {
    try {
      java.awt.image.BufferedImage img = new java.awt.image.BufferedImage( 10_000, 5_000, java.awt.image.BufferedImage.TYPE_BYTE_BINARY );
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      javax.imageio.ImageIO.write( img, "png", out );
      assertTrue( out.size() < ImageValues.MAX_BYTES, "small file" );
      return out.toByteArray();
    } catch ( java.io.IOException ex ) {
      throw new IllegalStateException( ex );
    }
  }

  @Test
  void anAdministratorCanLimitImagesToListedHosts() {
    java.net.URI intranet = java.net.URI.create( "https://images.corp.local/logo.png" );
    try {
      System.setProperty( ImageValues.ALLOWED_HOSTS, "*.corp.local, cdn.example.com" );
      ImageValues.publicHost( intranet, "t" );
      ImageValues.publicHost( java.net.URI.create( "https://cdn.example.com/a.png" ), "t" );
      assertThrows( DocumentApplier.Refused.class, () -> ImageValues.publicHost( java.net.URI.create( "https://example.com/a.png" ), "t" ), "not listed" );
      assertThrows( DocumentApplier.Refused.class, () -> ImageValues.publicHost( java.net.URI.create( "https://u:p@cdn.example.com/a.png" ), "t" ), "user-info still refused" );
    } finally {
      System.clearProperty( ImageValues.ALLOWED_HOSTS );
    }
    assertThrows( DocumentApplier.Refused.class, () -> ImageValues.publicHost( intranet, "t" ), "unlisted and unresolvable without the setting" );
  }

  @Test
  void addressesAreClassified() throws Exception {
    for ( String a : new String[] { "93.184.215.14", "8.8.8.8", "2606:4700:4700::1111" } ) {
      assertTrue( ImageValues.isPublic( java.net.InetAddress.getByName( a ) ), a );
    }
    for ( String a : new String[] { "127.0.0.1", "10.1.1.1", "172.31.255.255", "192.168.0.1", "169.254.169.254", "0.0.0.0", "100.100.1.1",
      "224.0.0.1", "255.255.255.255", "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:10.0.0.1", "64:ff9b::a00:1", "2002:a00:1::" } ) {
      assertFalse( ImageValues.isPublic( java.net.InetAddress.getByName( a ) ), a );
    }
  }
}
