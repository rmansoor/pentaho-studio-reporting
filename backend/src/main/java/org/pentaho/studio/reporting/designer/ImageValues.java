package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.parser.base.ClassicEngineFactoryParameters;
import org.pentaho.reporting.libraries.resourceloader.LoaderParameterKey;
import org.pentaho.studio.reporting.designer.DocumentApplier.Refused;

import java.net.URI;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Image values the web designer sets (RD-1.3, CWBA-232): attributes whose engine role is "Resource" (an image's
 * value, its null value). A value is one of:
 * <ul>
 * <li>an http(s) address, linked as Report Designer links one;</li>
 * <li>the path of a file already in the report bundle (as an embedded image reads back, {@code {"$resource": …}});</li>
 * <li>{@code {"$embed": {"name", "mimeType", "data"}}}: an uploaded PNG, JPEG or GIF (base64), embedded as Report
 * Designer embeds one: a key over the bytes that the bundle writer stores as {@code resources/image<n>.<ext>}.</li>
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
    try {
      URI u = new URI( s );
      String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase( Locale.ROOT );
      if ( ( "http".equals( scheme ) || "https".equals( scheme ) ) && u.getHost() != null && !u.getHost().isBlank() ) {
        return s;
      }
    } catch ( Exception ignored ) {
      // not an address
    }
    throw new Refused( where + ": an image is a web address (http or https), a file in the report, or an uploaded image" );
  }

  private static boolean inBundle( MasterReport report, String path ) {
    return report.getBundle() != null && !path.contains( ".." ) && report.getBundle().isEntryExists( path );
  }

  private static Object embed( MasterReport report, JsonNode n, String where ) {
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
