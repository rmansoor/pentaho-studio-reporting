/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review of #31: a .prpt is untrusted (any author can save one), so opening it must not make the server read local
 * files or fetch URLs: external sub-reports, stylesheets, images or XML external entities. A local HTTP server counts
 * any request the parser makes.
 */
class DocumentIOSecurityTest {
  static HttpServer http;
  static final AtomicInteger HITS = new AtomicInteger();
  static String base;
  static final File BLANK = new File( DocumentReaderTest.CORPUS, "evaluation_blank.prpt" );

  @BeforeAll
  static void start() throws Exception {
    ClassicEngineBoot.getInstance().start();
    http = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    http.createContext( "/", ex -> {
      HITS.incrementAndGet();
      byte[] body = "<!-- fetched -->".getBytes( StandardCharsets.UTF_8 );
      ex.sendResponseHeaders( 200, body.length );
      ex.getResponseBody().write( body );
      ex.close();
    } );
    http.start();
    base = "http://127.0.0.1:" + http.getAddress().getPort();
  }

  @AfterAll
  static void stop() {
    http.stop( 0 );
  }

  @BeforeEach
  void reset() {
    HITS.set( 0 );
  }

  /** The blank sample with its layout.xml rewritten. */
  static byte[] withLayout( java.util.function.UnaryOperator<String> edit ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipFile z = new ZipFile( BLANK ); ZipOutputStream zo = new ZipOutputStream( out ) ) {
      for ( Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
        ZipEntry e = en.nextElement();
        byte[] data = z.getInputStream( e ).readAllBytes();
        if ( e.getName().equals( "layout.xml" ) ) {
          data = edit.apply( new String( data, StandardCharsets.UTF_8 ) ).getBytes( StandardCharsets.UTF_8 );
        }
        zo.putNextEntry( new ZipEntry( e.getName() ) );
        zo.write( data );
        zo.closeEntry();
      }
    }
    return out.toByteArray();
  }

  static String inReportHeader( String layout, String xml ) {
    int i = layout.indexOf( "</root-level-content>" );
    return layout.substring( 0, i ) + xml + layout.substring( i );
  }

  @Test
  void noLoaderForFilesUrlsOrClasspath() {
    ResourceManager m = DocumentIO.confined();
    assertThrows( Exception.class, () -> m.createKey( "file:///etc/hosts" ) );
    assertThrows( Exception.class, () -> m.createKey( new File( "/etc/hosts" ) ) );
    assertThrows( Exception.class, () -> m.createKey( new URL( base + "/x" ) ) );
    assertThrows( Exception.class, () -> m.createKey( "res://org/pentaho/reporting/engine/classic/core/metadata/messages.properties" ) );
  }

  @Test
  void externalSubreportsAreNotLoaded() throws Exception {
    for ( String href : new String[] { base + "/sub.prpt", "file:///etc/hosts", "res://org/pentaho/x.xml" } ) {
      byte[] crafted = withLayout( l -> inReportHeader( l, "<sub-report href=\"" + href + "\"/>" ) );
      assertThrows( Exception.class, () -> DocumentIO.parse( crafted ), href );
    }
    assertEquals( 0, HITS.get(), "no request for an external sub-report" );
  }

  @Test
  void imageAndLinkReferencesStayReferences() throws Exception {
    byte[] crafted = withLayout( l -> inReportHeader( l,
      "<content><core:value>" + base + "/logo.png</core:value></content>"
        + "<content><core:value>file:///etc/hosts</core:value></content>" ) );
    ObjectNode doc = DocumentReader.read( DocumentIO.parse( crafted ), Locale.US );
    String json = doc.toString();
    assertTrue( json.contains( base + "/logo.png" ), "the reference is shown" );
    assertTrue( json.contains( "file:///etc/hosts" ), "the reference is shown" );
    assertFalse( json.contains( "localhost" + "\\t" ) || json.toLowerCase().contains( "127.0.0.1\\tlocalhost" ), "not the file's content" );
    assertEquals( 0, HITS.get(), "no request for an image" );
  }

  @Test
  void xmlExternalEntitiesAreNotResolved() throws Exception {
    byte[] crafted = withLayout( l -> {
      String decl = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>";
      String doctype = "<!DOCTYPE layout [ <!ENTITY xxe SYSTEM \"" + base + "/xxe\"> <!ENTITY local SYSTEM \"file:///etc/hosts\"> ]>";
      String body = l.substring( l.indexOf( "?>" ) + 2 );
      return decl + doctype + inReportHeader( body, "<label><core:value>&xxe;&local;</core:value></label>" );
    } );
    try {
      String json = DocumentReader.read( DocumentIO.parse( crafted ), Locale.US ).toString();
      assertFalse( json.contains( "fetched" ), "an external entity was expanded" );
      assertFalse( json.contains( "localhost" ), "a local file was read" );
    } catch ( Exception refused ) {
      // refusing the document is fine too
    }
    assertEquals( 0, HITS.get(), "no request for an external entity" );
  }

  @Test
  void theCorpusStillReadsConfined() throws Exception {
    // inner sub-reports and resources resolve through the bundle loader
    assertNotNull( DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() ) ) );
  }
}
