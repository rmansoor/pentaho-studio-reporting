/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.docbundle.WriteableDocumentBundle;
import com.crosswalkdata.studio.reporting.prd.QuickIds;
import org.pentaho.studio.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The Quick settings a report was made from, kept inside its .prpt (CWBA-384), so that one file can be edited in Quick
 * and in Designer. Two entries, marked so that the engine's writer and Report Designer carry them over:
 * <ul>
 * <li>{@link #SETTINGS}: {"format": 1, "settings": the Quick report without its stored queries and the text of its own
 * query, which is read from the report's data source};</li>
 * <li>{@link #GENERATED}: {"format": 1, "settings": the checksum of those settings, and a {@link QuickPrint}}.</li>
 * </ul>
 * The file may come from anyone. Entries that are too large, too deep, damaged or don't belong together count as no Quick
 * settings. Both are plain JSON and refer to nothing outside.
 */
public final class QuickSettings {
  /**
   * Administrator setting, on unless {@code false} (CWBA-707; off by default before): write the Quick settings into
   * reports, and open such reports in Quick. The switch stays for one release so an administrator can turn it off.
   */
  static final String ENABLED = "studio.reporting.quickInPrpt";
  static final int FORMAT = 1;
  static final String SETTINGS = "studio/quick-report.json";
  static final String GENERATED = "studio/generated.json";
  static final int MAX_BYTES = 4 * 1024 * 1024;
  static final int MAX_DEPTH = 40;
  static final int MAX_TOKENS = 400_000;
  private static final int MAX_REASONS = 20;
  private static final Log LOG = LogFactory.getLog( QuickSettings.class );
  private static final ObjectMapper STRICT = new ObjectMapper( JsonFactory.builder()
    .streamReadConstraints( StreamReadConstraints.builder().maxNestingDepth( MAX_DEPTH ).build() )
    .enable( StreamReadFeature.STRICT_DUPLICATE_DETECTION ).build() ).enable( DeserializationFeature.FAIL_ON_TRAILING_TOKENS );

  private QuickSettings() {
  }

  public static boolean enabled() {
    return !"false".equalsIgnoreCase( System.getProperty( ENABLED, "true" ).trim() );
  }

  // ------------------------------------------------------------------------------------------------------ writing

  /** Adds the entries to a bundle just written from a report with {@link QuickIds}; without them when it is too large. */
  public static void add( WriteableDocumentBundle bundle, JsonNode file ) throws Exception {
    java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
    BundleUtilities.writeAsZip( zip, bundle );
    // what a reader of the file sees: a .prpt keeps three decimals of a width, for one
    QuickPrint print = QuickPrint.of( DocumentIO.parse( zip.toByteArray() ) );
    JsonNode settings = stored( file );
    byte[] first = Json.MAPPER.createObjectNode().put( "format", FORMAT ).set( "settings", settings ).toString().getBytes( StandardCharsets.UTF_8 );
    ObjectNode generated = Json.MAPPER.createObjectNode().put( "format", FORMAT ).put( "settings", checksum( settings ) );
    generated.setAll( print.toJson() );
    byte[] second = generated.toString().getBytes( StandardCharsets.UTF_8 );
    if ( parse( first ) == null || parse( second ) == null || QuickPrint.from( generated ) == null ) {
      LOG.warn( "A report is too large to keep its Quick settings in the .prpt; it opens in Designer" );
      return;
    }
    entry( bundle, SETTINGS, first );
    entry( bundle, GENERATED, second );
  }

  private static void entry( WriteableDocumentBundle b, String name, byte[] data ) throws IOException {
    b.removeEntry( name ); // the engine's writer may have carried over an earlier one
    try ( OutputStream o = b.createEntry( name, "application/json" ) ) {
      o.write( data );
    }
    b.getWriteableDocumentMetaData().setEntryAttribute( name, BundleUtilities.STICKY_FLAG, "true" );
  }

  /** The settings as they are kept: no stored queries, no text of the report's own query, nothing called a password. */
  static JsonNode stored( JsonNode file ) {
    JsonNode out = file.deepCopy();
    strip( out );
    if ( out.path( "source" ).isObject() ) {
      ( (ObjectNode) out.get( "source" ) ).remove( "query" );
    }
    return out;
  }

  private static void strip( JsonNode n ) {
    if ( n.isObject() ) {
      ( (ObjectNode) n ).remove( "exec" );
      List<String> secret = new ArrayList<>();
      n.fieldNames().forEachRemaining( k -> {
        if ( k.toLowerCase( Locale.ROOT ).contains( "password" ) ) {
          secret.add( k );
        }
      } );
      ( (ObjectNode) n ).remove( secret );
    }
    n.forEach( QuickSettings::strip );
  }

  private static String checksum( JsonNode settings ) {
    return QuickPrint.sum( settings.toString() );
  }

  // ------------------------------------------------------------------------------------------------------ reading

  /** How a report opens. */
  static final class Opened {
    /** Why it opens in Designer; empty when it opens in Quick. */
    final List<QuickEdits.Reason> reasons = new ArrayList<>();
    /** The settings as stored; null when the report has none that can be used. */
    JsonNode settings;
    QuickEdits edits;

    boolean quick() {
      return settings != null && reasons.isEmpty();
    }

    private static Opened none( String code ) {
      Opened o = new Opened();
      o.reasons.add( new QuickEdits.Reason( code, null ) );
      return o;
    }
  }

  static Opened open( MasterReport report ) {
    DocumentBundle b = report.getBundle();
    if ( b == null || !b.isEntryExists( SETTINGS ) && !b.isEntryExists( GENERATED ) ) {
      return Opened.none( "no-settings" );
    }
    JsonNode s = entry( b, SETTINGS );
    JsonNode g = entry( b, GENERATED );
    if ( newer( s ) || newer( g ) ) {
      return Opened.none( "newer-version" );
    }
    QuickPrint base = s == null || g == null || format( s ) != FORMAT || format( g ) != FORMAT || !s.path( "settings" ).isObject()
      || !checksum( s.get( "settings" ) ).equals( g.path( "settings" ).textValue() ) ? null : QuickPrint.from( g );
    if ( base == null ) {
      return Opened.none( "unreadable-settings" );
    }
    Opened o = new Opened();
    o.settings = s.get( "settings" );
    o.edits = QuickEdits.between( base, QuickPrint.of( report ) );
    o.reasons.addAll( o.edits.layout );
    return o;
  }

  private static int format( JsonNode n ) {
    return n != null && n.path( "format" ).isInt() ? n.get( "format" ).intValue() : 0;
  }

  private static boolean newer( JsonNode n ) {
    return n != null && n.path( "format" ).isIntegralNumber() && n.get( "format" ).bigIntegerValue().compareTo( java.math.BigInteger.valueOf( FORMAT ) ) > 0;
  }

  private static JsonNode entry( DocumentBundle b, String name ) {
    if ( !b.isEntryExists( name ) ) {
      return null;
    }
    try ( InputStream in = b.getEntryAsStream( name ) ) {
      return parse( in.readNBytes( MAX_BYTES + 1 ) );
    } catch ( IOException e ) {
      return null;
    }
  }

  /** Null when it is over a limit or not JSON. The limits are checked on the text, before anything is built from it. */
  static JsonNode parse( byte[] data ) {
    if ( data.length > MAX_BYTES ) {
      return null;
    }
    try {
      try ( JsonParser p = STRICT.getFactory().createParser( data ) ) {
        for ( int n = 0; p.nextToken() != null; n++ ) {
          if ( n > MAX_TOKENS ) {
            return null;
          }
        }
      }
      return STRICT.readTree( data );
    } catch ( IOException e ) {
      return null;
    }
  }

  /**
   * For the document: {"mode": "quick" or "designer", "hasSettings", "reasons": [{"code", "kind", "name", "text"}]}. The
   * browser writes the text in the user's language from the code, kind and name; the English one is for codes it
   * doesn't know.
   */
  static ObjectNode mode( MasterReport report ) {
    Opened o;
    try {
      o = open( report );
    } catch ( RuntimeException e ) {
      LOG.warn( "A report's Quick settings couldn't be compared with it; it opens in Designer", e );
      o = Opened.none( "unreadable-settings" );
    }
    ObjectNode n = Json.MAPPER.createObjectNode();
    n.put( "mode", o.quick() ? "quick" : "designer" );
    n.put( "hasSettings", o.settings != null );
    ArrayNode a = n.putArray( "reasons" );
    reasons( o.reasons, o.settings, a );
    while ( a.size() > MAX_REASONS ) {
      a.remove( a.size() - 1 );
    }
    return n;
  }

  /** Adds the reasons, each text once. */
  static void reasons( List<QuickEdits.Reason> reasons, JsonNode settings, ArrayNode out ) {
    Set<String> seen = new LinkedHashSet<>();
    for ( QuickEdits.Reason r : reasons ) {
      String[] w = "function".equals( r.code ) || "parameter".equals( r.code ) ? new String[] { r.code, r.what } : what( r.what, settings );
      String text = text( r.code, words( w ) );
      if ( seen.add( text ) ) {
        out.addObject().put( "code", r.code ).put( "kind", w[ 0 ] ).put( "name", w[ 1 ] ).put( "text", text );
      }
    }
  }

  /** Adds the changes: {"code", "property", "kind", "name", "text"}. */
  static void changes( List<QuickEdits.Change> changes, JsonNode settings, ArrayNode out ) {
    Set<String> seen = new LinkedHashSet<>();
    for ( QuickEdits.Change c : changes ) {
      String[] w = c.id == null ? new String[] { "function", c.key } : what( c.id, settings );
      String[] k = c.key.split( " ", 4 );
      String code = "property";
      String property = k[ k.length - 1 ];
      if ( c.id == null ) {
        code = "function";
        property = null;
      } else if ( "style".equals( k[ 0 ] ) || "rule".equals( k[ 0 ] ) ) {
        code = k[ 0 ];
      } else if ( "formula".equals( k[ 0 ] ) && "chart".equals( w[ 0 ] ) ) {
        code = "chart";
      } else if ( "format-string".equals( property ) ) {
        code = "format";
      }
      String text = capital( words( w ) ) + ( property == null ? "" : ": " + ( "rule".equals( code ) ? "conditional " : "" )
        + ( "format".equals( code ) ? "number format" : property.replace( '-', ' ' ) ) );
      if ( seen.add( c.id + text ) ) {
        out.addObject().put( "code", code ).put( "property", property ).put( "kind", w[ 0 ] ).put( "name", w[ 1 ] ).put( "text", text );
      }
    }
  }

  private static String text( String code, String what ) {
    switch ( code ) {
      case "no-settings":
        return "This report wasn't made in Quick";
      case "newer-version":
        return "The Quick settings were written by a newer version";
      case "unreadable-settings":
        return "The Quick settings in this report can't be read";
      case "data":
        return "The data source or query was changed";
      case "parameter":
      case "function":
        return capital( what ) + " was changed";
      case "added":
        return "An element was added to " + what;
      case "deleted":
        return capital( what ) + " was deleted";
      case "order":
        return "The order in " + what + " was changed";
      case "moved":
        return capital( what ) + " was moved or resized";
      default:
        return capital( what ) + " shows something else";
    }
  }

  private static String capital( String s ) {
    return s.substring( 0, 1 ).toUpperCase( Locale.ROOT ) + s.substring( 1 );
  }

  /** An element in the author's words, as {kind, name}: its column, group or chart, else its band. */
  private static String[] what( String id, JsonNode settings ) {
    if ( id == null || settings == null || QuickIds.REPORT.equals( id ) ) {
      return new String[] { "report", null };
    }
    String last = id.substring( id.lastIndexOf( '/' ) + 1 ).replaceAll( "#\\d+$", "" );
    if ( id.contains( "!" ) || last.startsWith( "n:studio-sub-" ) ) {
      return new String[] { "sub-report", null };
    }
    if ( last.startsWith( "c:" ) ) {
      return new String[] { "column", named( settings.path( "columns" ), last.substring( 2 ), "caption" ) };
    }
    if ( last.startsWith( "n:studio-chart-" ) ) {
      return new String[] { "chart", named( settings.path( "charts" ), last.substring( 15 ), "title" ) };
    }
    if ( id.startsWith( "details" ) ) {
      return new String[] { "details", null };
    }
    if ( id.startsWith( "g:" ) ) {
      return new String[] { "group", named( settings.path( "groups" ), id.substring( 2 ).replaceAll( "/.*$", "" ), "caption" ) };
    }
    return new String[] { "band", id.replaceAll( "/.*$", "" ).replaceAll( "^\\w:", "" ) };
  }

  private static String words( String[] w ) {
    switch ( w[ 0 ] ) {
      case "report":
        return "the report";
      case "details":
        return "the detail row";
      case "band":
        return "the " + w[ 1 ].replace( '-', ' ' );
      default:
        return w[ 1 ] == null ? "a " + w[ 0 ] : "the " + w[ 0 ] + " " + w[ 1 ];
    }
  }

  private static String named( JsonNode list, String id, String key ) {
    for ( JsonNode x : list ) {
      if ( id.equals( Json.text( x, "id", "" ) ) && !Json.text( x, key, "" ).isEmpty() ) {
        return Json.text( x, key, "" );
      }
    }
    return null;
  }

  // ------------------------------------------------------------------------------------------------ after an edit

  /**
   * Before a report edited in Designer is written: settings made for another data source or query are of no use any more
   * and would keep the names of its tables and columns, so they go. Those of a newer version stay as they are.
   */
  static void dropStale( MasterReport report ) {
    dropStale( report, QuickSettings::open );
  }

  /** Runs in every save, also with the setting off: whatever is in the entries, it must not make the save fail. */
  static void dropStale( MasterReport report, java.util.function.Function<MasterReport, Opened> open ) {
    try {
      Opened o = open.apply( report );
      if ( o.edits != null && o.edits.dataChanged() ) {
        WriteableDocumentBundle w = ReportSettings.writeable( report );
        w.removeEntry( SETTINGS );
        w.removeEntry( GENERATED );
      }
    } catch ( Exception | StackOverflowError e ) {
      LOG.warn( "A report's Quick settings couldn't be checked against its data source; they stay as they are", e );
    }
  }

  /** The entries of {@code from} in place of those of {@code to}. */
  static void copy( MasterReport from, MasterReport to ) throws IOException {
    WriteableDocumentBundle w = ReportSettings.writeable( to );
    for ( String name : new String[] { SETTINGS, GENERATED } ) {
      try ( InputStream in = from.getBundle().getEntryAsStream( name ) ) {
        entry( w, name, in.readAllBytes() );
      }
    }
  }

  /** The stored settings with the report's own query, which is kept only in its data source. */
  static JsonNode full( MasterReport report, JsonNode stored ) {
    ObjectNode out = stored.deepCopy();
    if ( !out.path( "source" ).isObject() ) {
      return out;
    }
    JsonNode doc = DocumentReader.read( report, Locale.ROOT ).path( "report" );
    for ( JsonNode d : doc.path( "dataSources" ) ) {
      for ( String kind : new String[] { "sql", "mdx" } ) {
        JsonNode text = d.path( kind ).path( "texts" ).path( doc.path( "query" ).asText() );
        if ( text.isTextual() ) {
          ( (ObjectNode) out.get( "source" ) ).put( "query", text.textValue() );
        }
      }
    }
    return out;
  }
}
