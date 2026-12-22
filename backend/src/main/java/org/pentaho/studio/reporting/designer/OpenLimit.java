package org.pentaho.studio.reporting.designer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * How many reports one user may be parsing at a time (review of #31 and #38): parsing costs memory and CPU, so
 * opening, saving and laying out a report that isn't cached share one limit per user.
 */
public final class OpenLimit {
  public static final int MAX_PARALLEL_PER_USER = 2;
  private static final Map<String, Semaphore> SLOTS = new ConcurrentHashMap<>();

  private OpenLimit() {
  }

  /** A slot for this user, or null when they already use all of theirs; release it with {@link #release}. */
  public static Semaphore acquire( String user ) {
    Semaphore s = SLOTS.computeIfAbsent( user == null ? "" : user, u -> new Semaphore( MAX_PARALLEL_PER_USER ) );
    return s.tryAcquire() ? s : null;
  }

  /**
   * A slot for this user, waiting up to {@code wait} for one to come free (CWBA-708: a dashboard's report widgets read
   * their settings at the same time); null when none did, or when the thread was interrupted.
   */
  public static Semaphore acquire( String user, java.time.Duration wait ) {
    Semaphore s = SLOTS.computeIfAbsent( user == null ? "" : user, u -> new Semaphore( MAX_PARALLEL_PER_USER ) );
    try {
      return s.tryAcquire( wait.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS ) ? s : null;
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  public static void release( Semaphore slot ) {
    if ( slot != null ) {
      slot.release();
    }
  }

  public static String busyMessage() {
    return "You are already opening " + MAX_PARALLEL_PER_USER + " reports; try again in a moment";
  }
}
