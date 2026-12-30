/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.SinglePageFlowSelector;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.PageableHtmlOutputProcessor;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The editor's print layout pages (CWBA-827): one report paginated once, its pages written as they are asked for.
 * Turning pages doesn't run the report's query or lay it out again.
 * <p>
 * A report is kept for one user with exactly their roles (row rules depend on them), for the same report and prompt
 * values; never for anyone else. Bounded three ways: {@link #TTL_MILLIS} after last use, at most {@link #MAX_REPORTS}
 * reports (and {@link #MAX_PER_USER} per user), and at most {@link #MAX_BYTES} of written pages; past a bound the
 * longest unused goes first. Per server node, in memory only.
 */
public final class PreviewPages {

  static final long TTL_MILLIS = TimeUnit.MINUTES.toMillis( 5 );
  static final int MAX_REPORTS = 16;
  static final int MAX_PER_USER = 3;
  static final long MAX_BYTES = 64L * 1024 * 1024;

  private static final PreviewPages SHARED = new PreviewPages( System::currentTimeMillis );

  static PreviewPages shared() {
    return SHARED;
  }

  /** Drops every kept report: the plugin is unloading. */
  public static void clearShared() {
    SHARED.clear();
  }

  /** A page and the report's page count. */
  record Page( byte[] html, int pages ) {
  }

  /** Compiles the report on a miss. */
  @FunctionalInterface
  interface Compile {
    MasterReport report() throws Exception;
  }

  private static final class Entry {
    final String user;
    final MasterReport report;
    PageableReportProcessor processor;
    int pages;
    final Map<Integer, byte[]> written = new HashMap<>();
    long bytes;
    long used;
    boolean closed;

    Entry( String user, MasterReport report ) {
      this.user = user;
      this.report = report;
    }
  }

  private final LongSupplier clock;
  /** In access order: the first is the longest unused. */
  private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>( 16, 0.75f, true );
  private long bytes;

  private final long maxBytes;

  PreviewPages( LongSupplier clock ) {
    this( clock, MAX_BYTES );
  }

  PreviewPages( LongSupplier clock, long maxBytes ) {
    this.clock = clock;
    this.maxBytes = maxBytes;
  }

  /** The key for a user, their roles and the request (the report and the prompt values, the page left out). */
  static String key( String user, List<String> roles, String request ) {
    try {
      MessageDigest d = MessageDigest.getInstance( "SHA-256" );
      List<String> sorted = new ArrayList<>( roles );
      sorted.sort( null );
      d.update( ( user + "\n" + String.join( "\n", sorted ) + "\n\n" + request ).getBytes( StandardCharsets.UTF_8 ) );
      return user + ":" + HexFormat.of().formatHex( d.digest() );
    } catch ( java.security.NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /**
   * Page {@code page} (0-based) of the report under {@code key}, compiled and paginated on the first call.
   *
   * @throws Json.BadRequest for a page out of range
   */
  Page page( String key, String user, int page, Compile compile ) throws Exception {
    for ( int attempt = 0; ; attempt++ ) {
      List<Entry> evicted = new ArrayList<>();
      try {
        Entry e = entry( key, user, compile, evicted );
        synchronized ( e ) {
          if ( e.closed ) {
            if ( attempt < 2 ) {
              continue; // dropped meanwhile: make it again
            }
            throw new IllegalStateException( "The report preview was dropped while it was read" );
          }
          if ( page < 0 || page >= Math.max( 1, e.pages ) ) {
            throw new Json.BadRequest( "Page " + page + " is out of range (0.." + ( e.pages - 1 ) + ")" );
          }
          byte[] html = e.written.get( page );
          if ( html == null ) {
            html = write( e, page );
            e.written.put( page, html );
            e.bytes += html.length;
            synchronized ( this ) {
              bytes += html.length;
              limit( null, e, evicted );
            }
          }
          e.used = clock.getAsLong();
          return new Page( html, e.pages );
        }
      } finally {
        for ( Entry x : evicted ) {
          synchronized ( x ) {
            close( x );
          }
        }
      }
    }
  }

  private Entry entry( String key, String user, Compile compile, List<Entry> evicted ) throws Exception {
    synchronized ( this ) {
      sweep( evicted );
      Entry e = entries.get( key );
      if ( e != null && e.user.equals( user ) ) {
        e.used = clock.getAsLong();
        return e;
      }
    }
    Entry made = new Entry( user, compile.report() );
    paginate( made );
    synchronized ( this ) {
      Entry raced = entries.get( key );
      if ( raced != null && raced.user.equals( user ) ) {
        evicted.add( made );
        return raced;
      }
      Entry old = entries.put( key, made ); // never another user's: keys start with the user
      if ( old != null ) {
        bytes -= old.bytes;
        evicted.add( old );
      }
      limit( user, made, evicted );
      return made;
    }
  }

  /** How many reports are kept. */
  synchronized int size() {
    return entries.size();
  }

  /** Bytes of written pages kept. */
  synchronized long bytes() {
    return bytes;
  }

  /** Drops everything (tests, and the plugin unloading). */
  void clear() {
    List<Entry> all;
    synchronized ( this ) {
      all = new ArrayList<>( entries.values() );
      entries.clear();
      bytes = 0;
    }
    for ( Entry e : all ) {
      synchronized ( e ) {
        close( e );
      }
    }
  }

  private void paginate( Entry e ) throws Exception {
    File tmp = Files.createTempDirectory( "studio-html" ).toFile();
    try {
      PageableHtmlOutputProcessor out = new PageableHtmlOutputProcessor( e.report.getConfiguration() );
      out.setPrinter( InlineHtml.printer( e.report, new ByteArrayOutputStream(), tmp ) );
      e.processor = new PageableReportProcessor( e.report, out );
      e.processor.paginate();
      e.pages = e.processor.getLogicalPageCount();
      e.used = clock.getAsLong();
    } catch ( Exception x ) {
      close( e );
      throw x;
    } finally {
      InlineHtml.delete( tmp );
    }
  }

  /** One page from the paginated report: a new writer for this page, the layout kept. */
  private static byte[] write( Entry e, int page ) throws Exception {
    File tmp = Files.createTempDirectory( "studio-html" ).toFile();
    try {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      PageableHtmlOutputProcessor out = (PageableHtmlOutputProcessor) e.processor.getOutputProcessor();
      out.setPrinter( InlineHtml.printer( e.report, buf, tmp ) );
      out.setFlowSelector( new SinglePageFlowSelector( page ) );
      e.processor.processReport();
      return buf.toByteArray();
    } finally {
      InlineHtml.delete( tmp );
    }
  }

  /** Takes out what is past its time; called with the lock held. */
  private void sweep( List<Entry> evicted ) {
    long now = clock.getAsLong();
    for ( Iterator<Entry> it = entries.values().iterator(); it.hasNext(); ) {
      Entry e = it.next();
      if ( now - e.used >= TTL_MILLIS ) {
        it.remove();
        bytes -= e.bytes;
        evicted.add( e );
      }
    }
  }

  /**
   * Keeps within the bounds, the longest unused going first, never {@code keep} (the report being read); called with
   * the lock held. What is taken out is closed by the caller, outside the lock.
   */
  private void limit( String user, Entry keep, List<Entry> evicted ) {
    sweep( evicted );
    if ( user != null ) {
      int mine = 0;
      for ( Entry e : entries.values() ) {
        mine += e.user.equals( user ) ? 1 : 0;
      }
      for ( Iterator<Entry> it = entries.values().iterator(); mine > MAX_PER_USER && it.hasNext(); ) {
        Entry e = it.next();
        if ( e.user.equals( user ) && e != keep ) {
          it.remove();
          bytes -= e.bytes;
          evicted.add( e );
          mine--;
        }
      }
    }
    for ( Iterator<Entry> it = entries.values().iterator(); ( entries.size() > MAX_REPORTS || bytes > maxBytes ) && it.hasNext(); ) {
      Entry e = it.next();
      if ( e == keep ) {
        continue;
      }
      it.remove();
      bytes -= e.bytes;
      evicted.add( e );
    }
  }

  private static void close( Entry e ) {
    e.closed = true;
    if ( e.processor != null ) {
      e.processor.close();
      e.processor = null;
    }
  }
}
