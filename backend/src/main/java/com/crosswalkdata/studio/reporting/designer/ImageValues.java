/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentType;
import org.pentaho.reporting.engine.classic.core.metadata.AttributeMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ElementMetaData;
import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.parser.base.ClassicEngineFactoryParameters;
import org.pentaho.reporting.libraries.resourceloader.LoaderParameterKey;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.net.URI;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Image values the web designer sets (RD-1.3, CWBA-232): attributes whose engine role is "Resource" (an image's
 * value, its null value). A value is one of:
 * <ul>
 * <li>an http(s) address on the public internet, linked as Report Designer links one (see {@link #publicHost});</li>
 * <li>the path of a file already in the report bundle (as an embedded image reads back, {@code {"$resource": …}});</li>
 * <li>{@code {"$embed": {"name", "mimeType", "data"}}}: an uploaded PNG, JPEG or GIF (base64), embedded as Report
 * Designer embeds one: a key over the bytes that the bundle writer stores as {@code resources/image<n>.<ext>}; at most
 * {@value #MAX_BYTES} bytes and {@value #MAX_PIXELS} pixels.</li>
 * </ul>
 * Anything else is refused: file, jar and other local addresses would let a report read the server's own files when
 * it runs, and the bytes must be the image type they claim (no SVG: it can carry scripts and external references).
 */
final class ImageValues {
  static final String ROLE = "Resource";
  static final String EMBED = "$embed";
  static final String RESOURCE = "$resource";
  /** The largest image that can be embedded from the web designer. */
  static final int MAX_BYTES = 5 * 1024 * 1024;
  private static final Map<String, String> EXTENSIONS = Map.of( "image/png", ".png", "image/jpeg", ".jpg", "image/gif", ".gif" );

  private ImageValues() {
  }

  /**
   * Whether the server may fetch an attribute's value when the report runs, so that it goes through the checks here and
   * no formula computes it: the Resource role, and what the engine fetches without declaring it (RD-8.3): the null value
   * of every element that draws content (a barcode's is declared as text), and the address others are relative to.
   */
  static boolean fetched( ElementMetaData md, String ns, String name ) {
    AttributeMetaData am = md == null ? null : md.getAttributeDescription( ns, name );
    if ( am != null && ROLE.equals( am.getValueRole() ) ) {
      return true;
    }
    if ( !AttributeNames.Core.NAMESPACE.equals( ns ) ) {
      return false;
    }
    if ( AttributeNames.Core.CONTENT_BASE.equals( name ) ) {
      return true;
    }
    try {
      return AttributeNames.Core.NULL_VALUE.equals( name ) && md != null && md.create() instanceof ContentType;
    } catch ( InstantiationException e ) {
      return true; // not known: checked
    }
  }

  /** Whether a value is the reader's mark for an image embedded in the report ({"$embedded": name}). */
  static boolean embedded( JsonNode v ) {
    return v != null && v.isObject() && v.size() == 1 && v.has( DocumentReader.EMBEDDED );
  }

  /** Whether the designer may set or replace this value as an image (a missing value counts). */
  static boolean editable( JsonNode v ) {
    return v == null || v.isTextual() || ( v.isObject() && v.size() == 1 && ( v.has( EMBED ) || v.path( RESOURCE ).isTextual() ) );
  }

  static Object toValue( MasterReport report, JsonNode v, String where ) {
    if ( v.has( EMBED ) ) {
      return embed( report, v.get( EMBED ), where );
    }
    String s = v.isTextual() ? v.asText().trim() : v.get( RESOURCE ).asText();
    if ( s.isEmpty() ) {
      return null;
    }
    if ( inBundle( report, s ) ) {
      return s;
    }
    if ( !v.isTextual() ) {
      throw new Refused( where + ": the report has no file " + s );
    }
    URI u;
    try {
      u = new URI( s );
    } catch ( Exception ex ) {
      u = null;
    }
    String scheme = u == null || u.getScheme() == null ? "" : u.getScheme().toLowerCase( Locale.ROOT );
    if ( !( "http".equals( scheme ) || "https".equals( scheme ) ) || u.getHost() == null || u.getHost().isBlank() ) {
      throw new Refused( where + ": an image is a web address (http or https), a file in the report, or an uploaded image" );
    }
    publicHost( u, where );
    return s;
  }

  /**
   * The server fetches a linked image whenever the report runs (viewer, schedules, exports), so a link must not make it
   * call itself or its private network (review of #41): no user-info, and every address the host resolves to must be
   * public, literal IPs included. Hosts an administrator lists in {@value #ALLOWED_HOSTS} (comma-separated; "*.x.com"
   * for subdomains) are the only ones allowed when the list is set, and are trusted even on a private network.
   * The check is at save time; a host that later resolves elsewhere (DNS rebinding) is for the fetch-time check, which
   * the preview does ({@link PreviewImages}, RD-7.1).
   */
  static void publicHost( URI u, String where ) {
    if ( u.getRawUserInfo() != null ) {
      throw new Refused( where + ": an image address can't carry a user name or password" );
    }
    addresses( u.getHost(), where );
  }

  /** A host's addresses, once its images may be linked (see {@link #publicHost}); refused otherwise. */
  static java.net.InetAddress[] addresses( String name, String where ) {
    String host = name.toLowerCase( Locale.ROOT );
    if ( host.startsWith( "[" ) && host.endsWith( "]" ) ) {
      host = host.substring( 1, host.length() - 1 );
    }
    java.util.List<String> allowed = allowedHosts();
    boolean trusted = false;
    for ( String a : allowed ) {
      trusted |= a.startsWith( "*." ) ? host.endsWith( a.substring( 1 ) ) : host.equals( a );
    }
    if ( !allowed.isEmpty() && !trusted ) {
      throw new Refused( where + ": images can only be linked from " + String.join( ", ", allowed ) + " (set by the administrator)" );
    }
    java.net.InetAddress[] addresses;
    try {
      addresses = resolver.apply( host );
    } catch ( Exception ex ) {
      addresses = null;
    }
    if ( trusted ) {
      return addresses == null ? new java.net.InetAddress[ 0 ] : addresses; // saved even when it can't be found now
    }
    if ( addresses == null || addresses.length == 0 ) {
      throw new Refused( where + ": the image's host " + host + " couldn't be found" );
    }
    for ( java.net.InetAddress a : addresses ) {
      if ( !isPublic( a ) ) {
        throw new Refused( where + ": the image's host " + host + " is on the server's own or a private network; link an image on the public web, or embed it" );
      }
    }
    return addresses;
  }

  /** Administrator setting: the only hosts images may be linked from (empty: any public host). */
  static final String ALLOWED_HOSTS = "studio.reporting.designer.imageHosts";

  static java.util.List<String> allowedHosts() {
    String v = System.getProperty( ALLOWED_HOSTS, "" );
    java.util.List<String> out = new java.util.ArrayList<>();
    for ( String h : v.split( "," ) ) {
      if ( !h.isBlank() ) {
        out.add( h.trim().toLowerCase( Locale.ROOT ) );
      }
    }
    return out;
  }

  /** How hosts are resolved: the JVM's resolver, as the engine's fetch uses (tests replace it). */
  static java.util.function.Function<String, java.net.InetAddress[]> resolver = h -> {
    try {
      return java.net.InetAddress.getAllByName( h );
    } catch ( java.net.UnknownHostException ex ) {
      throw new IllegalArgumentException( ex );
    }
  };

  /** Whether an address is on the public internet. */
  static boolean isPublic( java.net.InetAddress a ) {
    if ( a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress() ) {
      return false;
    }
    byte[] b = a.getAddress();
    if ( b.length == 4 ) {
      int x = b[0] & 0xff;
      int y = b[1] & 0xff;
      return !( x == 0 || x == 10 || x == 127 || ( x == 100 && y >= 64 && y < 128 ) // this network, private, loopback, CGNAT
        || ( x == 169 && y == 254 ) || ( x == 172 && y >= 16 && y < 32 ) || ( x == 192 && y == 168 ) // link-local, private
        || ( x == 192 && y == 0 && ( b[2] & 0xff ) == 0 ) || ( x == 198 && ( y == 18 || y == 19 ) ) // IETF, benchmarking
        || x >= 224 ); // multicast, reserved, broadcast
    }
    // IPv6: unique-local fc00::/7, IPv4-compatible/mapped forms of a private IPv4, NAT64 and 6to4 with a private IPv4
    if ( ( b[0] & 0xfe ) == 0xfc ) {
      return false;
    }
    boolean v4tail = true;
    for ( int i = 0; i < 10; i++ ) {
      v4tail &= b[i] == 0;
    }
    if ( v4tail && ( ( b[10] == 0 && b[11] == 0 ) || ( ( b[10] & 0xff ) == 0xff && ( b[11] & 0xff ) == 0xff ) ) ) {
      return isPublic( v4( b, 12 ) );
    }
    if ( ( b[0] & 0xff ) == 0x00 && ( b[1] & 0xff ) == 0x64 && ( b[2] & 0xff ) == 0xff && ( b[3] & 0xff ) == 0x9b ) {
      return isPublic( v4( b, 12 ) ); // 64:ff9b::/96
    }
    if ( ( b[0] & 0xff ) == 0x20 && ( b[1] & 0xff ) == 0x02 ) {
      return isPublic( v4( b, 2 ) ); // 2002::/16
    }
    return true;
  }

  private static java.net.InetAddress v4( byte[] b, int at ) {
    try {
      return java.net.InetAddress.getByAddress( new byte[] { b[at], b[at + 1], b[at + 2], b[at + 3] } );
    } catch ( java.net.UnknownHostException ex ) {
      throw new IllegalStateException( ex );
    }
  }

  private static boolean inBundle( MasterReport report, String path ) {
    return report.getBundle() != null && !path.contains( ".." ) && report.getBundle().isEntryExists( path );
  }

  private static Object embed( MasterReport report, JsonNode n, String where ) {
    String mime = n.path( "mimeType" ).asText().toLowerCase( Locale.ROOT );
    String ext = EXTENSIONS.get( mime );
    byte[] bytes = image( n, where );
    String name = n.path( "name" ).asText();
    Map<LoaderParameterKey, Object> params = new HashMap<>();
    params.put( ClassicEngineFactoryParameters.EMBED, "true" );
    params.put( ClassicEngineFactoryParameters.MIME_TYPE, mime );
    params.put( ClassicEngineFactoryParameters.PATTERN, "resources/image{0}" + ext );
    params.put( ClassicEngineFactoryParameters.ORIGINAL_VALUE, name.isBlank() ? "image" + ext : name.replaceAll( "[\\\\/]", "_" ) );
    try {
      return report.getResourceManager().createKey( bytes, params );
    } catch ( Exception ex ) {
      throw new Refused( where + ": the image couldn't be embedded" );
    }
  }

  /** The extension of an image type that can be embedded ({@code .png}, {@code .jpg}, {@code .gif}), or null. */
  static String extension( String mimeType ) {
    return mimeType == null ? null : EXTENSIONS.get( mimeType.toLowerCase( Locale.ROOT ) );
  }

  /**
   * The bytes of an uploaded image ({"name", "mimeType", "data"}), once they are a PNG, JPEG or GIF of the type they
   * claim, within {@value #MAX_BYTES} bytes and {@value #MAX_PIXELS} pixels; refused otherwise.
   */
  static byte[] image( JsonNode n, String where ) {
    String mime = n.path( "mimeType" ).asText().toLowerCase( Locale.ROOT );
    String ext = EXTENSIONS.get( mime );
    if ( ext == null ) {
      throw new Refused( where + ": only PNG, JPEG and GIF images can be embedded" );
    }
    String data = n.path( "data" ).asText();
    if ( data.length() > ( MAX_BYTES / 3 + 1 ) * 4 ) {
      throw new Refused( where + ": the image is larger than " + MAX_BYTES / ( 1024 * 1024 ) + " MB" );
    }
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode( data );
    } catch ( IllegalArgumentException ex ) {
      throw new Refused( where + ": the image data isn't valid base64" );
    }
    if ( bytes.length == 0 || bytes.length > MAX_BYTES ) {
      throw new Refused( where + ": the image is empty or larger than " + MAX_BYTES / ( 1024 * 1024 ) + " MB" );
    }
    if ( !mime.equals( sniff( bytes ) ) ) {
      throw new Refused( where + ": the file isn't the " + ext.substring( 1 ).toUpperCase( Locale.ROOT ) + " image it claims to be" );
    }
    long pixels = pixels( bytes );
    if ( pixels < 0 || pixels > MAX_PIXELS ) {
      throw new Refused( where + ": " + ( pixels < 0 ? "the image can't be read" : "the image is larger than " + MAX_PIXELS / 1_000_000 + " megapixels" ) );
    }
    return bytes;
  }

  /** The most pixels an embedded image may have: a small file can decode to gigabytes (review of #41). */
  static final long MAX_PIXELS = 40_000_000L;

  /** Width x height from the image's header, without decoding it; -1 when unreadable. */
  static long pixels( byte[] bytes ) {
    try ( javax.imageio.stream.ImageInputStream in = javax.imageio.ImageIO.createImageInputStream( new java.io.ByteArrayInputStream( bytes ) ) ) {
      java.util.Iterator<javax.imageio.ImageReader> it = javax.imageio.ImageIO.getImageReaders( in );
      if ( !it.hasNext() ) {
        return -1;
      }
      javax.imageio.ImageReader r = it.next();
      try {
        r.setInput( in, true, true );
        return (long) r.getWidth( 0 ) * r.getHeight( 0 );
      } finally {
        r.dispose();
      }
    } catch ( Exception ex ) {
      return -1;
    }
  }

  /** The image type the bytes start with, or null. */
  static String sniff( byte[] b ) {
    if ( b.length >= 8 && ( b[0] & 0xff ) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G' ) {
      return "image/png";
    }
    if ( b.length >= 3 && ( b[0] & 0xff ) == 0xff && ( b[1] & 0xff ) == 0xd8 && ( b[2] & 0xff ) == 0xff ) {
      return "image/jpeg";
    }
    if ( b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' ) {
      return "image/gif";
    }
    return null;
  }
}
