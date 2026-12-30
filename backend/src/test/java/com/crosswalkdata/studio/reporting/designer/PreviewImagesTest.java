/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentType;

import javax.imageio.ImageIO;
import javax.swing.table.DefaultTableModel;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.1 (reviews of #41 and #52): linked images are checked when they are fetched, wherever the address comes from. */
class PreviewImagesTest {
  static final Function<String, InetAddress[]> RESOLVER = ImageValues.resolver;
  final List<String> asked = Collections.synchronizedList( new ArrayList<>() );
  HttpServer server;
  byte[] png;

  @BeforeEach
  void serve() throws Exception {
    ClassicEngineBoot.getInstance().start();
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    ImageIO.write( new BufferedImage( 3, 3, BufferedImage.TYPE_INT_RGB ), "png", b );
    png = b.toByteArray();
    server = HttpServer.create( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ), 0 );
    server.createContext( "/", x -> {
      asked.add( x.getRequestHeaders().getFirst( "Host" ) + x.getRequestURI() );
      byte[] body = png;
      int status = 200;
      if ( x.getRequestURI().getPath().equals( "/redirect" ) ) {
        x.getResponseHeaders().add( "Location", "http://" + x.getRequestURI().getQuery() + ":" + server.getAddress().getPort() + "/secret.png" );
        status = 302;
      } else if ( x.getRequestURI().getPath().equals( "/page" ) ) {
        body = "<html>internal</html>".getBytes();
      }
      x.sendResponseHeaders( status, body.length );
      x.getResponseBody().write( body );
      x.close();
    } );
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop( 0 );
    ImageValues.resolver = RESOLVER;
    System.clearProperty( ImageValues.ALLOWED_HOSTS );
  }

  String url( String host, String path ) {
    return "http://" + host + ":" + server.getAddress().getPort() + path;
  }

  static ObjectNode image( Object value ) throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    r.getReportHeader().addElement( ReportPreviewTest.below( ReportPreviewTest.element( new ContentType(), "value", value ) ) );
    return ReportPreviewTest.render( r );
  }

  static InetAddress[] at( String ip ) {
    return new InetAddress[] { ReportPreviewTest.address( ip ) };
  }

  /** The address is in the file already (uploaded, or the host moved since the save): nothing on the server's network is asked. */
  @Test
  void privateAddressesAreNeverAsked() throws Exception {
    for ( String host : new String[] { "127.0.0.1", "localhost", "[::1]", "169.254.169.254", "10.1.2.3" } ) {
      ObjectNode out = image( url( host, "/logo.png" ) );
      assertTrue( out.has( "html" ), "the report still shows" );
      assertFalse( out.get( "html" ).asText().contains( "data:image" ), host );
      assertTrue( out.get( "notes" ).toString().contains( "private network" ), host + out.get( "notes" ) );
    }
    for ( String other : new String[] { "file:///etc/passwd", "jar:file:/x.jar!/a.png", "res://org/x.png", "ftp://example.com/a.png" } ) {
      assertFalse( image( other ).get( "html" ).asText().contains( "data:image" ), other );
    }
    assertEquals( List.of(), asked );
  }

  /** DNS rebinding: public when it is checked, private a moment later. The answer that was checked is the one used. */
  @Test
  void theCheckedAddressIsTheOneConnectedTo() throws Exception {
    int[] lookups = { 0 };
    ImageValues.resolver = h -> lookups[ 0 ]++ == 0 ? at( "192.0.2.1" ) : at( "127.0.0.1" );
    ObjectNode out = image( url( "rebind.test", "/secret.png" ) );
    assertFalse( out.get( "html" ).asText().contains( "data:image" ) );
    assertEquals( 1, lookups[ 0 ], "resolved once" );
    assertEquals( List.of(), asked );
  }

  @Test
  void everyRedirectIsChecked() throws Exception {
    // the first host is on the administrator's list (so a local test server can stand for it); the redirect's isn't
    System.setProperty( ImageValues.ALLOWED_HOSTS, "cdn.test" );
    ImageValues.resolver = h -> at( "127.0.0.1" );
    ObjectNode out = image( url( "cdn.test", "/redirect?metadata.test" ) );
    assertFalse( out.get( "html" ).asText().contains( "data:image" ) );
    assertTrue( out.get( "notes" ).toString().contains( "only be linked from" ), out.get( "notes" ).toString() );
    assertEquals( 1, asked.size(), asked.toString() );
    assertTrue( asked.get( 0 ).startsWith( "cdn.test" ) );
  }

  @Test
  void anAllowedImageIsPutInThePage() throws Exception {
    System.setProperty( ImageValues.ALLOWED_HOSTS, "cdn.test" );
    ImageValues.resolver = h -> at( "127.0.0.1" );
    ObjectNode out = image( url( "cdn.test", "/logo.png" ) );
    String html = out.get( "html" ).asText();
    assertTrue( html.contains( "data:image/png;base64," ), html + out.get( "notes" ) );
    assertFalse( html.contains( "cdn.test" ), "the browser isn't sent to the address" );
    assertEquals( 1, asked.size() );
    // not an image: not shown, and its content isn't in the page
    ObjectNode page = image( url( "cdn.test", "/page" ) );
    assertFalse( page.get( "html" ).asText().contains( "internal" ) );
    assertTrue( page.get( "notes" ).toString().contains( "isn't a PNG" ), page.get( "notes" ).toString() );
  }

  /** An address that only exists when the report runs: a column of the data. */
  @Test
  void addressesFromTheDataAreCheckedToo() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    r.setDataFactory( new TableDataFactory( "q", new DefaultTableModel( new Object[][] { { url( "127.0.0.1", "/secret.png" ) } }, new String[] { "NAME" } ) ) );
    r.getItemBand().addElement( ReportPreviewTest.below( ReportPreviewTest.element( new ContentFieldType(), "field", "NAME" ) ) );
    ObjectNode out = ReportPreviewTest.render( r );
    assertTrue( out.get( "notes" ).toString().contains( "private network" ), out.toString() );
    assertEquals( List.of(), asked );
  }
}
