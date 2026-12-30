/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.LongSupplier;

/**
 * Parsed reports kept while they are being edited (RD-1.1): the canvas asks for a layout after every change, and a
 * cold open (parse plus first layout) costs up to half a second where a warm layout costs milliseconds. Keyed by
 * user, path and the file's version, so a saved or replaced file is parsed again and nobody shares another user's
 * entry (each request still reads the file's metadata as its user, so permissions apply).
 * <p>
 * Bounded three ways (review of #38): at most {@link #MAX_ENTRIES} reports, at most {@link #MAX_BYTES} of report files
 * (the .prpt size, a proxy for the parsed model's memory, which is a small multiple of it), and an entry not used
 * for {@link #IDLE_MS} is dropped. Least recently used entries go first.
 */
public final class ReportCache {
  static final int MAX_ENTRIES = 32;
  static final long MAX_BYTES = 64L * 1024 * 1024;
  static final long IDLE_MS = 30L * 60 * 1000;

  private static final class Entry {
    final MasterReport report;
    final long bytes;
    long used;

    Entry( MasterReport report, long bytes, long used ) {
      this.report = report;
      this.bytes = bytes;
      this.used = used;
    }
  }

  /** A parse that also says how many bytes the report file had. */
  public interface Parse {
    Parsed call() throws Exception;
  }

  public record Parsed( MasterReport report, long bytes ) {
  }

  private static final Map<String, Entry> CACHE = new LinkedHashMap<>( 16, 0.75f, true );
  private static long total;
  static LongSupplier clock = System::currentTimeMillis;

  private ReportCache() {
  }

  public static String key( String user, String path, String version ) {
    return user + '\n' + path + '\n' + version;
  }

  /** The cached report, or null; a hit counts as a use. */
  public static MasterReport cached( String key ) {
    synchronized ( CACHE ) {
      evict();
      Entry e = CACHE.get( key );
      if ( e == null ) {
        return null;
      }
      e.used = clock.getAsLong();
      return e.report;
    }
  }

  public static MasterReport get( String key, Parse parse ) throws Exception {
    MasterReport hit = cached( key );
    if ( hit != null ) {
      return hit;
    }
    Parsed p = parse.call();
    synchronized ( CACHE ) {
      Entry old = CACHE.put( key, new Entry( p.report(), p.bytes(), clock.getAsLong() ) );
      if ( old != null ) {
        total -= old.bytes;
      }
      total += p.bytes();
      evict();
    }
    return p.report();
  }

  /** Callable form for callers that don't know the size (counted as 0 bytes). */
  public static MasterReport get( String key, Callable<MasterReport> parse ) throws Exception {
    return get( key, () -> new Parsed( parse.call(), 0 ) );
  }

  private static void evict() {
    long now = clock.getAsLong();
    for ( Iterator<Map.Entry<String, Entry>> it = CACHE.entrySet().iterator(); it.hasNext(); ) {
      Entry e = it.next().getValue();
      boolean idle = now - e.used > IDLE_MS;
      boolean over = CACHE.size() > MAX_ENTRIES || total > MAX_BYTES;
      if ( idle || over ) {
        total -= e.bytes;
        it.remove();
      } else {
        // access order: the rest were used more recently, and nothing is over a bound
        break;
      }
    }
  }

  static int size() {
    synchronized ( CACHE ) {
      return CACHE.size();
    }
  }

  static long bytes() {
    synchronized ( CACHE ) {
      return total;
    }
  }

  static void clear() {
    synchronized ( CACHE ) {
      CACHE.clear();
      total = 0;
    }
  }
}
