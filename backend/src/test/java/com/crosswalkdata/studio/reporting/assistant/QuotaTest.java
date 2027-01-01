/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-1450: how long until a user over the hourly limit may ask again. */
class QuotaTest {
  final AtomicLong now = new AtomicLong( 10_000_000 );

  @Test
  void waitIsUntilTheOldestRequestLeavesTheHour() {
    Quota q = new Quota( 2, now::get );
    assertEquals( 0, q.waitMillis( "suzy" ) );
    assertTrue( q.take( "suzy" ) );
    now.addAndGet( 60_000 );
    assertTrue( q.take( "suzy" ) );
    assertEquals( 0, q.waitMillis( "joe" ) );
    now.addAndGet( 60_000 );
    assertFalse( q.take( "suzy" ) );
    assertEquals( 3_600_000 - 120_000, q.waitMillis( "suzy" ) );
    now.addAndGet( 3_600_000 - 120_000 );
    assertEquals( 0, q.waitMillis( "suzy" ) );
    assertTrue( q.take( "suzy" ) );
  }
}
