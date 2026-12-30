/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The Quick settings parsed from .prpt files, one entry per version of a file (CWBA-708), for readers only
 * ({@code designer/quick/table} and the saved-query runs). A dashboard with several report widgets on .prpt files, and
 * each widget's settings and rows, then parse each file once instead of every time, which kept running into the
 * per-user parse limit ({@link OpenLimit}).
 *
 * <p>The cache holds no access decision: the caller checks read access on every call before asking it. An entry is found
 * only for the same file id, version, last-modified time and size, so a saved change is parsed again. Small and
 * bounded: the settings of a Quick report are a few kilobytes.
 */
final class QuickReadCache {
  static final int MAX_ENTRIES = 128;

  /** What a reader can get from one version of a file: the stored settings and the full ones; both null without. */
  record Parsed( JsonNode settings, JsonNode full ) {
  }

  private static final Map<String, Parsed> ENTRIES = new LinkedHashMap<>( 16, 0.75f, true ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, Parsed> eldest ) {
      return size() > MAX_ENTRIES;
    }
  };

  private QuickReadCache() {
  }

  /** The key of one version of a file. */
  static String key( RepositoryFile f ) {
    return f.getId() + "|" + f.getVersionId() + "|" + ( f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime() )
      + "|" + f.getFileSize();
  }

  static synchronized Parsed get( String key ) {
    return ENTRIES.get( key );
  }

  static synchronized void put( String key, Parsed parsed ) {
    ENTRIES.put( key, parsed );
  }

  /** For tests. */
  static synchronized void clear() {
    ENTRIES.clear();
  }

  /** Parses a stored .prpt: its Quick settings while its data is still Quick's, else none. */
  static Parsed parse( byte[] stored ) throws Exception {
    MasterReport report = DocumentIO.parse( stored );
    QuickSettings.Opened o = QuickSettings.open( report );
    if ( o.settings == null || o.edits.dataChanged() ) {
      return new Parsed( null, null );
    }
    return new Parsed( o.settings.deepCopy(), QuickSettings.full( report, o.settings ) );
  }
}
