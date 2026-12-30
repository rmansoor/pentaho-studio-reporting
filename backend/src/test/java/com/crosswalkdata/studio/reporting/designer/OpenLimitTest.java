/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-825: after a save the browser reads the document, its layout and its parameters again, and a preview compiles
 * the report: more reads at once than the user's two slots. Reads wait their turn instead of answering 429.
 */
class OpenLimitTest {

  private final Duration before = OpenLimit.readWait;
  private final ExecutorService pool = Executors.newCachedThreadPool();

  @AfterEach
  void restore() {
    OpenLimit.readWait = before;
    pool.shutdownNow();
  }

  @Test
  void slotsComeBackAfterEachRequest() {
    String user = "suzy-" + System.nanoTime();
    for ( int i = 0; i < 10; i++ ) {
      Semaphore a = OpenLimit.acquire( user );
      Semaphore b = OpenLimit.acquire( user );
      assertNotNull( a );
      assertNotNull( b );
      assertNull( OpenLimit.acquire( user ), "two at a time" );
      OpenLimit.release( a );
      OpenLimit.release( b );
    }
  }

  @Test
  void aReadAfterASaveWaitsForASlotInsteadOfBeingRefused() throws Exception {
    OpenLimit.readWait = Duration.ofSeconds( 5 );
    String user = "suzy-" + System.nanoTime();
    // the document and the parameters are being read; the layout read comes third
    Semaphore document = OpenLimit.acquire( user );
    Semaphore parameters = OpenLimit.acquire( user );
    assertNull( OpenLimit.acquire( user ), "an immediate try is still refused" );
    Future<Semaphore> layout = pool.submit( () -> OpenLimit.acquireRead( user ) );
    Thread.sleep( 150 );
    assertFalse( layout.isDone(), "it waits" );
    OpenLimit.release( document );
    Semaphore got = layout.get( 2, TimeUnit.SECONDS );
    assertNotNull( got, "it gets the slot the document read gave back" );
    OpenLimit.release( got );
    OpenLimit.release( parameters );
    // and every slot is back
    Semaphore a = OpenLimit.acquire( user );
    Semaphore b = OpenLimit.acquire( user );
    assertNotNull( a );
    assertNotNull( b );
    OpenLimit.release( a );
    OpenLimit.release( b );
  }

  @Test
  void aReadThatWaitsTooLongIsRefusedAndTakesNoSlot() {
    OpenLimit.readWait = Duration.ofMillis( 100 );
    String user = "suzy-" + System.nanoTime();
    Semaphore a = OpenLimit.acquire( user );
    Semaphore b = OpenLimit.acquire( user );
    assertNull( OpenLimit.acquireRead( user ) );
    OpenLimit.release( a );
    OpenLimit.release( b );
    Semaphore c = OpenLimit.acquire( user );
    Semaphore d = OpenLimit.acquire( user );
    assertNotNull( c );
    assertNotNull( d );
    OpenLimit.release( c );
    OpenLimit.release( d );
  }

  @Test
  void onlyAFewReadsOfOneUserWaitAtATime() throws Exception {
    OpenLimit.readWait = Duration.ofSeconds( 5 );
    String user = "suzy-" + System.nanoTime();
    Semaphore a = OpenLimit.acquire( user );
    Semaphore b = OpenLimit.acquire( user );
    // each waiting read, once it has a slot, works a moment and gives it back
    List<Future<Boolean>> waiting = new ArrayList<>();
    for ( int i = 0; i < OpenLimit.MAX_WAITING_PER_USER; i++ ) {
      waiting.add( pool.submit( () -> {
        Semaphore s = OpenLimit.acquireRead( user );
        if ( s == null ) {
          return false;
        }
        Thread.sleep( 50 );
        OpenLimit.release( s );
        return true;
      } ) );
    }
    Thread.sleep( 200 );
    // one more is refused at once, not after the wait
    long start = System.nanoTime();
    assertNull( OpenLimit.acquireRead( user ) );
    assertTrue( TimeUnit.NANOSECONDS.toMillis( System.nanoTime() - start ) < 1000 );
    // another user isn't held up
    String other = "tiffany-" + System.nanoTime();
    Semaphore theirs = OpenLimit.acquireRead( other );
    assertNotNull( theirs );
    OpenLimit.release( theirs );
    // the waiting reads get their turn as slots come back
    OpenLimit.release( a );
    OpenLimit.release( b );
    for ( Future<Boolean> w : waiting ) {
      assertTrue( w.get( 5, TimeUnit.SECONDS ) );
    }
  }
}
