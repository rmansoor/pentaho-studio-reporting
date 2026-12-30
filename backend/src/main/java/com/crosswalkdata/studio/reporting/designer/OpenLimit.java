/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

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

  /**
   * CWBA-825: how long a read the designer makes by itself waits for a slot. After a save the browser reads the
   * document, the layout and the parameters again (CWBA-429), and a preview compiles the report too: more than the
   * user's slots at once. Those reads now wait their turn on the server instead of answering 429.
   */
  static java.time.Duration readWait = java.time.Duration.ofSeconds( 5 );
  /** How many of one user's reads may wait at a time; past that a read is refused at once, so no user ties up threads. */
  static final int MAX_WAITING_PER_USER = 4;
  private static final Map<String, java.util.concurrent.atomic.AtomicInteger> WAITING = new ConcurrentHashMap<>();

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

  /**
   * CWBA-825: a slot for a read (the document, its layout, its parameters), waiting up to {@link #readWait} for one;
   * null when none came free in that time, or when {@link #MAX_WAITING_PER_USER} of the user's reads already wait.
   */
  public static Semaphore acquireRead( String user ) {
    Semaphore now = acquire( user );
    if ( now != null ) {
      return now;
    }
    java.util.concurrent.atomic.AtomicInteger waiting =
      WAITING.computeIfAbsent( user == null ? "" : user, u -> new java.util.concurrent.atomic.AtomicInteger() );
    if ( waiting.incrementAndGet() > MAX_WAITING_PER_USER ) {
      waiting.decrementAndGet();
      return null;
    }
    try {
      return acquire( user, readWait );
    } finally {
      waiting.decrementAndGet();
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
