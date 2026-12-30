/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.studio.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The scheduled summaries' settings and state (CWBA-1011), kept beside the assistant's switch: which schedules an
 * administrator opted in (each tied to the owner and report it was opted in for), the server-wide daily cap and today's
 * count, and each opted-in schedule's figures from its last run ("what changed since last time"). Only administrators
 * change the list; a schedule's owner can't, since it isn't a job parameter.
 */
public class SummaryStore {
  public static final String PATH = "system/studio-reporting-settings/scheduled-summaries.json";
  public static final int DEFAULT_DAILY_CAP = 50;
  public static final int MAX_DAILY_CAP = 10_000;

  /** An opted-in schedule: its lineage id, the owner and report it was opted in for, and whether group names go too. */
  public record Entry( String lineage, String owner, String path, boolean groupNames, String by, long at ) {
  }

  private final Supplier<Path> file;

  public SummaryStore() {
    this( () -> Path.of( PentahoSystem.getApplicationContext().getSolutionPath( PATH ) ) );
  }

  public SummaryStore( Supplier<Path> file ) {
    this.file = file;
  }

  private ObjectNode load() {
    Path f = file.get();
    try {
      if ( Files.exists( f ) ) {
        JsonNode n = Json.parse( Files.readString( f, StandardCharsets.UTF_8 ) );
        if ( n.isObject() ) {
          return (ObjectNode) n;
        }
      }
    } catch ( IOException | RuntimeException e ) {
      // unreadable: as if nothing was opted in
    }
    return Json.MAPPER.createObjectNode();
  }

  private void save( ObjectNode n ) throws IOException {
    Path f = file.get();
    Files.createDirectories( f.getParent() );
    Path tmp = Files.createTempFile( f.getParent(), "summaries", ".tmp" );
    Files.writeString( tmp, n.toString(), StandardCharsets.UTF_8 );
    Files.move( tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
  }

  public synchronized int dailyCap() {
    int cap = load().path( "dailyCap" ).asInt( DEFAULT_DAILY_CAP );
    return Math.max( 0, Math.min( MAX_DAILY_CAP, cap ) );
  }

  public synchronized List<Entry> entries() {
    List<Entry> out = new ArrayList<>();
    for ( JsonNode e : load().path( "schedules" ) ) {
      out.add( new Entry( Json.text( e, "lineage", "" ), Json.text( e, "owner", "" ), Json.text( e, "path", "" ), e.path( "groupNames" ).asBoolean( false ),
        Json.text( e, "by", "" ), e.path( "at" ).asLong( 0 ) ) );
    }
    return out;
  }

  public synchronized Entry find( String lineage ) {
    return lineage == null ? null : entries().stream().filter( e -> e.lineage().equals( lineage ) ).findFirst().orElse( null );
  }

  /** Replaces the list and the cap (the caller is an administrator and resolved owner and path from the scheduler). */
  public synchronized void write( List<Entry> entries, int dailyCap ) throws IOException {
    ObjectNode n = load();
    n.put( "dailyCap", Math.max( 0, Math.min( MAX_DAILY_CAP, dailyCap ) ) );
    ArrayNode list = n.putArray( "schedules" );
    List<String> kept = new ArrayList<>();
    for ( Entry e : entries ) {
      list.addObject().put( "lineage", e.lineage() ).put( "owner", e.owner() ).put( "path", e.path() ).put( "groupNames", e.groupNames() )
        .put( "by", e.by() ).put( "at", e.at() );
      kept.add( e.lineage() );
    }
    // the figures of schedules no longer opted in go too
    ObjectNode prev = n.with( "previous" );
    List<String> gone = new ArrayList<>();
    prev.fieldNames().forEachRemaining( k -> {
      if ( !kept.contains( k ) ) {
        gone.add( k );
      }
    } );
    prev.remove( gone );
    save( n );
  }

  /** Takes a schedule off the list (its owner or report changed: consent doesn't carry over). */
  public synchronized void drop( String lineage ) throws IOException {
    List<Entry> left = new ArrayList<>( entries() );
    if ( left.removeIf( e -> e.lineage().equals( lineage ) ) ) {
      write( left, dailyCap() );
    }
  }

  /** Counts one summary against today's cap: false when the cap is reached (nothing counted). */
  public synchronized boolean take( String day ) throws IOException {
    ObjectNode n = load();
    int cap = dailyCap();
    int used = day.equals( Json.text( n.path( "usage" ), "day", "" ) ) ? n.path( "usage" ).path( "count" ).asInt( 0 ) : 0;
    if ( used >= cap ) {
      return false;
    }
    n.putObject( "usage" ).put( "day", day ).put( "count", used + 1 );
    save( n );
    return true;
  }

  public synchronized int usedOn( String day ) {
    JsonNode u = load().path( "usage" );
    return day.equals( Json.text( u, "day", "" ) ) ? u.path( "count" ).asInt( 0 ) : 0;
  }

  /** The figures this schedule's last run sent, or null. */
  public synchronized JsonNode previous( String lineage ) {
    JsonNode p = load().path( "previous" ).path( lineage );
    return p.isObject() ? p : null;
  }

  public synchronized void remember( String lineage, JsonNode figures ) throws IOException {
    if ( find( lineage ) == null ) {
      return;
    }
    ObjectNode n = load();
    n.with( "previous" ).set( lineage, figures );
    save( n );
  }
}
