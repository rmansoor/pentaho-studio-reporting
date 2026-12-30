/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory;
import org.pentaho.studio.util.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * The scriptable data source (RD-13.4, CWBA-277): queries that are scripts, as {"script": {"language": "javascript",
 * "init": text, "shutdown": text, "queries": {name: script}}}.
 * <ul>
 * <li>Off by default. Scripting is allowed only when {@code scripting.json} in the server's report settings folder
 * (pentaho-solutions/system/studio-reporting-settings) holds {@code {"enabled": true}}. The file is changed on the
 * server's file system only; nothing on the web writes it. Any other content, or a file that can't be read, means
 * off.</li>
 * <li>With scripting allowed, administrators (only) add scriptable sources and change their language (JavaScript or
 * Groovy), scripts and queries. Otherwise a scriptable source is read-only and a save leaves it exactly as it was.</li>
 * <li>The web designer never runs a scriptable source (fields, previews), whatever the setting: it isn't on
 * {@link DesignerFields#QUERYABLE}.</li>
 * </ul>
 */
public final class ScriptSources {
  static final String TYPE = ScriptableDataFactory.class.getName();
  static final Set<String> LANGUAGES = Set.of( "javascript", "groovy" );
  static final int MAX_SCRIPT = 100_000;
  static final String OFF = "Scriptable data sources are edited on the web only when an administrator allows scripting on the server; edit it in Report Designer";
  static final String ADMINS = "Only administrators change scriptable data sources";
  static final String NOT_RUN = "The web designer doesn't run scriptable data sources; preview it in Report Designer";
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  /** The settings file on the server's file system; replaceable in tests. */
  static java.util.function.Supplier<Path> file = () -> org.pentaho.studio.common.ApprovedSources.file().resolveSibling( "scripting.json" );
  /** Whether scripting is allowed (the file says so); replaceable in tests. */
  static BooleanSupplier enabled = ScriptSources::fromFile;

  private ScriptSources() {
  }

  static boolean fromFile() {
    try {
      Path f = file.get();
      if ( f == null || !Files.isRegularFile( f ) || Files.size( f ) > 4096 ) {
        return false;
      }
      JsonNode n = Json.parse( Files.readString( f, StandardCharsets.UTF_8 ) );
      return n != null && n.path( "enabled" ).isBoolean() && n.get( "enabled" ).asBoolean();
    } catch ( Exception | LinkageError e ) {
      return false;
    }
  }

  /** Whether scripting is allowed on this server (for the designer's menus; saves check again). */
  public static boolean allowed() {
    return enabled.getAsBoolean();
  }

  static boolean handles( Object df ) {
    return df instanceof ScriptableDataFactory;
  }

  /** Whether the signed-in user may change scriptable sources now: scripting allowed and an administrator. */
  static boolean mayEdit() {
    return enabled.getAsBoolean() && Boolean.TRUE.equals( ConnectionRules.admin.get() ); // the setting first: off means no other question
  }

  /** Why the signed-in user may not change a scriptable source, or null. */
  static String reason() {
    if ( !enabled.getAsBoolean() ) {
      return OFF;
    }
    return Boolean.TRUE.equals( ConnectionRules.admin.get() ) ? null : ADMINS;
  }

  static void require( String id ) {
    String why = reason();
    if ( why != null ) {
      throw new DocumentApplier.Refused( id + ": " + why );
    }
  }

  static ObjectNode read( ScriptableDataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "language", df.getLanguage() );
    n.put( "init", df.getScript() );
    n.put( "shutdown", df.getShutdownScript() );
    ObjectNode qs = n.putObject( "queries" );
    for ( String q : df.getQueryNames() ) {
      qs.put( q, df.getQuery( q ) );
    }
    return n;
  }

  /** A new scriptable data source: administrators only, with scripting allowed. */
  static ScriptableDataFactory create( String id, JsonNode a ) {
    require( id );
    ScriptableDataFactory df = new ScriptableDataFactory();
    df.setLanguage( "javascript" );
    JsonNode names = a.path( "queries" );
    if ( !names.isArray() || names.isEmpty() || names.size() > 100 ) {
      throw new DocumentApplier.Refused( id + ": a scriptable data source has 1 to 100 queries" );
    }
    for ( JsonNode q : names ) {
      ReportData.name( q.asText(), id + ": scriptable" );
      df.setQuery( q.asText(), "" );
    }
    apply( id, df, F.objectNode(), a.path( "script" ) );
    return df;
  }

  /** Applies the language and the scripts that changed; administrators only, with scripting allowed. */
  static int apply( String id, ScriptableDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() || after.equals( before ) ) {
      return 0;
    }
    require( id );
    int changes = 0;
    JsonNode lang = after.get( "language" );
    if ( lang != null && !lang.equals( before.get( "language" ) ) ) {
      String l = lang.asText( "" ).trim().toLowerCase( Locale.ROOT );
      if ( !LANGUAGES.contains( l ) ) {
        throw new DocumentApplier.Refused( id + ": a script is JavaScript or Groovy" );
      }
      df.setLanguage( l );
      changes++;
    }
    for ( String part : new String[] { "init", "shutdown" } ) {
      JsonNode v = after.get( part );
      if ( v != null && !v.equals( before.get( part ) ) ) {
        String text = script( id, v );
        if ( part.equals( "init" ) ) {
          df.setScript( text );
        } else {
          df.setShutdownScript( text );
        }
        changes++;
      }
    }
    JsonNode qs = after.path( "queries" );
    for ( Iterator<String> it = qs.fieldNames(); it.hasNext(); ) {
      String q = it.next();
      if ( df.getQuery( q ) == null ) {
        throw new DocumentApplier.Refused( id + ": the scriptable data source has no query " + q );
      }
      String text = script( id + ": " + q, qs.get( q ) );
      if ( !Objects.equals( text, df.getQuery( q ) ) ) {
        df.setQuery( q, text == null ? "" : text );
        changes++;
      }
    }
    String l = df.getLanguage() == null ? "" : df.getLanguage().toLowerCase( Locale.ROOT );
    if ( changes > 0 && !LANGUAGES.contains( l ) ) {
      throw new DocumentApplier.Refused( id + ": a script edited on the web is JavaScript or Groovy; choose one" );
    }
    return changes;
  }

  private static String script( String where, JsonNode v ) {
    if ( v.isNull() ) {
      return null;
    }
    if ( !v.isTextual() || v.asText().length() > MAX_SCRIPT ) {
      throw new DocumentApplier.Refused( where + ": a script is text of at most " + MAX_SCRIPT + " characters" );
    }
    return v.asText();
  }
}
