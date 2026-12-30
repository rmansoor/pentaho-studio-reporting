/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * One preview run and its limits (RD-7.1, CWBA-259).
 * <ul>
 *   <li><b>Replaced:</b> a view (the designer's preview panel; the chart dialog has its own) has one run at a time. A
 *   newer one stops the older one and waits for it to end. {@code seq} orders a view's requests, so one that arrives
 *   late can't stop a newer one.</li>
 *   <li><b>Time:</b> a run is stopped after its time limit.</li>
 *   <li><b>Parallel:</b> a user has at most {@value #MAX_PER_USER} runs at once, over all views.</li>
 * </ul>
 * The report runs on the request's own thread, so it has exactly the caller's session. Stopping a run never interrupts
 * that thread: an interrupt in the middle of a repository read can close the repository's files for everyone. Instead
 * what is running registers how to stop it ({@link #onStop}): the report processor, database connections, downloads.
 */
final class PreviewRun implements AutoCloseable {
  private static final Log LOG = LogFactory.getLog( PreviewRun.class );
  static final int MAX_PER_USER = 2;
  static final long TIMEOUT_MILLIS = 60_000;
  /** How long a newer preview waits for the one it replaces to end. */
  static final long REPLACE_MILLIS = 10_000;

  enum Reason {
    REPLACED( 409, "A newer preview replaced this one" ),
    BUSY( 429, "You already have " + MAX_PER_USER + " previews running; try again in a moment" ),
    TIME( 422, "The preview took longer than " + TIMEOUT_MILLIS / 1000 + " seconds and was stopped. Filter the report's data, or set a row limit, to preview it" ),
    PAGES( 422, "The report has more than " + ReportPreview.MAX_PAGES + " pages, more than the preview shows. Filter the report's data, or set a row limit, to preview it" ),
    SIZE( 422, "This page is too large to preview" );

    final int status;
    final String message;

    Reason( int status, String message ) {
      this.status = status;
      this.message = message;
    }
  }

  /** The run was stopped, or couldn't start; the reason's message is for the author. */
  static final class Stopped extends RuntimeException {
    final Reason reason;

    Stopped( Reason reason ) {
      super( reason.message );
      this.reason = reason;
    }
  }

  private static final Map<String, PreviewRun> RUNNING = new HashMap<>();
  private static final Map<String, Semaphore> PER_USER = new ConcurrentHashMap<>();
  private static final ScheduledThreadPoolExecutor CLOCK = new ScheduledThreadPoolExecutor( 1, r -> daemon( r, "studio-reporting-preview-clock" ) );

  static {
    CLOCK.setRemoveOnCancelPolicy( true );
  }

  private final String key;
  private final long seq;
  private final CountDownLatch ended = new CountDownLatch( 1 );
  private final List<Runnable> stops = new ArrayList<>();
  private Semaphore slot;
  private ScheduledFuture<?> timer;
  private Reason reason;
  private boolean closed;

  private PreviewRun( String key, long seq ) {
    this.key = key;
    this.seq = seq;
  }

  static PreviewRun start( String user, String view, long seq ) {
    return start( user, view, seq, TIMEOUT_MILLIS );
  }

  /** Starts a run, stopping the view's older one; {@link Stopped} when a newer one is there or the user has too many. */
  static PreviewRun start( String user, String view, long seq, long timeoutMillis ) {
    PreviewRun run = new PreviewRun( user + '\n' + view, seq );
    PreviewRun old;
    synchronized ( RUNNING ) {
      old = RUNNING.get( run.key );
      if ( old != null && old.seq > seq ) {
        throw new Stopped( Reason.REPLACED );
      }
      RUNNING.put( run.key, run );
    }
    try {
      if ( old != null ) {
        old.stop( Reason.REPLACED );
        old.ended.await( REPLACE_MILLIS, TimeUnit.MILLISECONDS );
      }
      run.check();
      Semaphore s = PER_USER.computeIfAbsent( user, u -> new Semaphore( MAX_PER_USER ) );
      if ( !s.tryAcquire() ) {
        throw new Stopped( Reason.BUSY );
      }
      run.slot = s;
      run.timer = CLOCK.schedule( () -> run.stop( Reason.TIME ), timeoutMillis, TimeUnit.MILLISECONDS );
      return run;
    } catch ( InterruptedException e ) {
      run.close();
      Thread.currentThread().interrupt();
      throw new Stopped( Reason.REPLACED );
    } catch ( RuntimeException e ) {
      run.close();
      throw e;
    }
  }

  /** How to stop something that runs now; called at once when the run is already stopped. */
  void onStop( Runnable how ) {
    boolean now;
    synchronized ( this ) {
      now = reason != null;
      if ( !now ) {
        stops.add( how );
      }
    }
    if ( now ) {
      quietly( how );
    }
  }

  void stop( Reason why ) {
    List<Runnable> all;
    synchronized ( this ) {
      if ( closed || reason != null ) {
        return;
      }
      reason = why;
      all = new ArrayList<>( stops );
      stops.clear();
    }
    if ( !all.isEmpty() ) {
      // on a thread of its own: a driver may take its time to close a connection
      daemon( () -> all.forEach( PreviewRun::quietly ), "studio-reporting-preview-stop" ).start();
    }
  }

  synchronized Reason stopped() {
    return reason;
  }

  /** Throws when the run was stopped. */
  void check() {
    Reason r = stopped();
    if ( r != null ) {
      throw new Stopped( r );
    }
  }

  @Override
  public void close() {
    synchronized ( this ) {
      if ( closed ) {
        return;
      }
      closed = true;
      stops.clear();
    }
    if ( timer != null ) {
      timer.cancel( false );
    }
    if ( slot != null ) {
      slot.release();
    }
    synchronized ( RUNNING ) {
      RUNNING.remove( key, this );
    }
    ended.countDown();
  }

  private static void quietly( Runnable r ) {
    try {
      r.run();
    } catch ( RuntimeException | LinkageError e ) {
      LOG.debug( "Stopping a part of a preview failed", e );
    }
  }

  private static Thread daemon( Runnable r, String name ) {
    Thread t = new Thread( r, name );
    t.setDaemon( true );
    return t;
  }

  static int running() {
    synchronized ( RUNNING ) {
      return RUNNING.size();
    }
  }
}
