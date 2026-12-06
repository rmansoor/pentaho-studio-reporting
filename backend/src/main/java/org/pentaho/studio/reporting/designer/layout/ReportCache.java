package org.pentaho.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Parsed reports kept while they are being edited (RD-1.1): the canvas asks for a layout after every change, and a
 * cold open (parse plus first layout) costs up to half a second where a warm layout costs milliseconds. Keyed by
 * user, path and the file's version, so a saved or replaced file is parsed again and nobody shares another user's
 * entry (each request still reads the file's metadata as its user, so permissions apply). Bounded; least recently
 * used entries go first.
 */
public final class ReportCache {
  static final int MAX = 32;
  private static final Map<String, MasterReport> CACHE = new LinkedHashMap<>( 16, 0.75f, true ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, MasterReport> eldest ) {
      return size() > MAX;
    }
  };

  private ReportCache() {
  }

  public static String key( String user, String path, String version ) {
    return user + '\n' + path + '\n' + version;
  }

  public static MasterReport get( String key, Callable<MasterReport> parse ) throws Exception {
    synchronized ( CACHE ) {
      MasterReport r = CACHE.get( key );
      if ( r != null ) {
        return r;
      }
    }
    MasterReport r = parse.call();
    synchronized ( CACHE ) {
      CACHE.put( key, r );
    }
    return r;
  }

  static int size() {
    synchronized ( CACHE ) {
      return CACHE.size();
    }
  }

  static void clear() {
    synchronized ( CACHE ) {
      CACHE.clear();
    }
  }
}
