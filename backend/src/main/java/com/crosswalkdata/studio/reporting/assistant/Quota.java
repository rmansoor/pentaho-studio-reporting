/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Requests one user may make in an hour (CWBA-1007), so one person can't run up the AI provider's bill. */
final class Quota {
  private static final long HOUR = 3_600_000L;
  private final int limit;
  private final LongSupplier clock;
  private final Map<String, Deque<Long>> used = new HashMap<>();

  Quota( int limit, LongSupplier clock ) {
    this.limit = limit;
    this.clock = clock;
  }

  int limit() {
    return limit;
  }

  /** Counts a request; false when the user made {@link #limit} in the last hour. */
  synchronized boolean take( String user ) {
    long now = clock.getAsLong();
    Deque<Long> times = used.computeIfAbsent( user, k -> new ArrayDeque<>() );
    while ( !times.isEmpty() && times.peekFirst() <= now - HOUR ) {
      times.removeFirst();
    }
    if ( times.size() >= limit ) {
      return false;
    }
    times.addLast( now );
    return true;
  }

  /** CWBA-1450: how long until the user may make another request (0 when they may now): until their oldest request leaves the hour. */
  synchronized long waitMillis( String user ) {
    Deque<Long> times = used.get( user );
    if ( times == null ) {
      return 0;
    }
    long now = clock.getAsLong();
    while ( !times.isEmpty() && times.peekFirst() <= now - HOUR ) {
      times.removeFirst();
    }
    return times.size() < limit ? 0 : times.peekFirst() + HOUR - now;
  }
}
