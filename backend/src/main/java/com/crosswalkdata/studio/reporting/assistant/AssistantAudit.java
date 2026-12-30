/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Every report assistant request (CWBA-1007), for administrators: who asked what of which data, what came of it and
 * what it cost. The newest {@link #KEPT} since the server started are kept. The request text is kept capped and shown
 * only to administrators; the log line names no request text, only its length, so it can't leak through logs.
 */
public final class AssistantAudit {
  /** Outside org.pentaho, whose INFO lines the server's logging hides. */
  static final Log LOG = LogFactory.getLog( "helix.assistant.reporting" );
  public static final int KEPT = 1000;
  /** How much of a request the audit keeps. */
  public static final int REQUEST_CHARS = 300;

  /** One request. Never data rows: the assistant sends none. */
  public record Entry( long at, String user, String data, String request, String outcome, String detail, int calls, long inputTokens,
                       long outputTokens, String provider ) {
    Map<String, Object> view() {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "at", at );
      m.put( "user", user );
      m.put( "data", data );
      m.put( "request", request );
      m.put( "outcome", outcome );
      m.put( "detail", detail );
      m.put( "calls", calls );
      m.put( "inputTokens", inputTokens );
      m.put( "outputTokens", outputTokens );
      m.put( "provider", provider );
      return m;
    }
  }

  private final Deque<Entry> entries = new ArrayDeque<>();
  private final LongSupplier clock;

  public AssistantAudit( LongSupplier clock ) {
    this.clock = clock;
  }

  /** Records a request; {@code outcome} is draft, ask, pick, refused, off, over-quota or error. */
  public synchronized void record( String user, String data, String request, String outcome, String detail, int calls, long in, long out,
                                   String provider ) {
    String text = request == null ? "" : request;
    entries.addFirst( new Entry( clock.getAsLong(), user, data == null ? "-" : data, ReportAssistant.cap( text, REQUEST_CHARS ), outcome,
      detail == null ? null : ReportAssistant.cap( detail, 300 ), calls, in, out, provider ) );
    while ( entries.size() > KEPT ) {
      entries.removeLast();
    }
    LOG.info( "Report assistant: " + user + " on " + ( data == null ? "-" : data ) + " -> " + outcome + " (" + text.length() + " characters asked, "
      + calls + " calls, " + in + "/" + out + " tokens" + ( provider == null ? "" : ", " + provider ) + ")" );
  }

  /** The newest first: {@code limit} entries from {@code offset}, whose user contains {@code user} (any case). */
  public synchronized Map<String, Object> page( int offset, int limit, String user ) {
    String who = user == null ? "" : user.toLowerCase( java.util.Locale.ROOT );
    List<Map<String, Object>> out = new ArrayList<>();
    int matching = 0;
    for ( Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
      Entry e = it.next();
      if ( !who.isEmpty() && ( e.user() == null || !e.user().toLowerCase( java.util.Locale.ROOT ).contains( who ) ) ) {
        continue;
      }
      if ( matching >= offset && out.size() < limit ) {
        out.add( e.view() );
      }
      matching++;
    }
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "entries", out );
    m.put( "matching", matching );
    m.put( "kept", KEPT );
    return m;
  }

  synchronized List<Entry> all() {
    return new ArrayList<>( entries );
  }
}
