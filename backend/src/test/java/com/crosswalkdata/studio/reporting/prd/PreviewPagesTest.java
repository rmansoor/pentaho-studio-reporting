/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-827: the editor's print layout keeps a paginated report per user, roles and request. */
class PreviewPagesTest {

  private final AtomicLong now = new AtomicLong( 1_800_000_000_000L );
  private final PreviewPages pages = new PreviewPages( now::get );
  private final AtomicInteger compiled = new AtomicInteger();

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private PreviewPages.Compile report( int rows ) {
    return () -> {
      compiled.incrementAndGet();
      return ReportRenderResourceTest.report( rows );
    };
  }

  private static String fresh( int rows, int page ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ReportRenderResource.pagedHtml( ReportRenderResourceTest.report( rows ), page, out );
    return out.toString( StandardCharsets.UTF_8 );
  }

  /** Page HTML without the engine's generated ids, which differ from run to run. */
  private static String plain( String html ) {
    return html.replaceAll( "(?s)<style.*?</style>", "" ).replaceAll( "<[^>]+>", " " ).replaceAll( "\\s+", " " );
  }

  @Test
  void turningPagesPaginatesOnceAndShowsWhatAFreshRunShows() throws Exception {
    String key = PreviewPages.key( "suzy", List.of( "Report Author" ), "spec" );
    PreviewPages.Page first = pages.page( key, "suzy", 0, report( 200 ) );
    assertTrue( first.pages() > 2 );
    PreviewPages.Page second = pages.page( key, "suzy", 1, report( 200 ) );
    PreviewPages.Page last = pages.page( key, "suzy", first.pages() - 1, report( 200 ) );
    PreviewPages.Page again = pages.page( key, "suzy", 0, report( 200 ) );
    assertEquals( 1, compiled.get(), "compiled and paginated once" );
    assertEquals( plain( fresh( 200, 0 ) ), plain( new String( first.html(), StandardCharsets.UTF_8 ) ) );
    assertEquals( plain( fresh( 200, 1 ) ), plain( new String( second.html(), StandardCharsets.UTF_8 ) ) );
    assertEquals( plain( fresh( 200, first.pages() - 1 ) ), plain( new String( last.html(), StandardCharsets.UTF_8 ) ) );
    assertArrayEquals( first.html(), again.html() );
    assertThrows( Json.BadRequest.class, () -> pages.page( key, "suzy", 999, report( 200 ) ) );
  }

  @Test
  void neverSharedAcrossUsersOrRoles() throws Exception {
    String suzy = PreviewPages.key( "suzy", List.of( "Sales" ), "spec" );
    assertNotEquals( suzy, PreviewPages.key( "joe", List.of( "Sales" ), "spec" ) );
    assertNotEquals( suzy, PreviewPages.key( "suzy", List.of( "Sales", "Finance" ), "spec" ), "row rules differ by role" );
    assertNotEquals( suzy, PreviewPages.key( "suzy", List.of( "Sales" ), "other spec" ) );
    assertEquals( suzy, PreviewPages.key( "suzy", List.of( "Sales" ), "spec" ) );
    assertEquals( PreviewPages.key( "suzy", List.of( "A", "B" ), "s" ), PreviewPages.key( "suzy", List.of( "B", "A" ), "s" ) );

    pages.page( suzy, "suzy", 0, report( 20 ) );
    // a request naming suzy's key as another user still compiles its own
    pages.page( suzy, "joe", 0, report( 20 ) );
    assertEquals( 2, compiled.get() );
  }

  @Test
  void droppedAfterFiveMinutesUnused() throws Exception {
    String key = PreviewPages.key( "suzy", List.of(), "spec" );
    pages.page( key, "suzy", 0, report( 20 ) );
    now.addAndGet( PreviewPages.TTL_MILLIS - 1000 );
    pages.page( key, "suzy", 0, report( 20 ) );
    assertEquals( 1, compiled.get(), "using it keeps it" );
    now.addAndGet( PreviewPages.TTL_MILLIS );
    pages.page( key, "suzy", 0, report( 20 ) );
    assertEquals( 2, compiled.get(), "made again after the time-out" );
  }

  @Test
  void boundedInReportsPerUserReportsAndBytes() throws Exception {
    for ( int i = 0; i < PreviewPages.MAX_PER_USER + 2; i++ ) {
      now.incrementAndGet();
      pages.page( PreviewPages.key( "suzy", List.of(), "spec" + i ), "suzy", 0, report( 5 ) );
    }
    assertEquals( PreviewPages.MAX_PER_USER, pages.size(), "a user keeps at most " + PreviewPages.MAX_PER_USER );
    for ( int i = 0; i < PreviewPages.MAX_REPORTS + 4; i++ ) {
      now.incrementAndGet();
      pages.page( PreviewPages.key( "user" + i, List.of(), "spec" ), "user" + i, 0, report( 5 ) );
    }
    assertEquals( PreviewPages.MAX_REPORTS, pages.size() );
    assertTrue( pages.bytes() > 0 && pages.bytes() <= PreviewPages.MAX_BYTES );
    // the oldest went first: suzy's are gone, the newest user's stays
    int before = compiled.get();
    pages.page( PreviewPages.key( "user" + ( PreviewPages.MAX_REPORTS + 3 ), List.of(), "spec" ), "user" + ( PreviewPages.MAX_REPORTS + 3 ), 0, report( 5 ) );
    assertEquals( before, compiled.get() );
    pages.page( PreviewPages.key( "suzy", List.of(), "spec0" ), "suzy", 0, report( 5 ) );
    assertEquals( before + 1, compiled.get() );
    pages.clear();
    assertEquals( 0, pages.size() );
    assertEquals( 0, pages.bytes() );
  }

  @Test
  void boundedInBytesOfWrittenPages() throws Exception {
    PreviewPages small = new PreviewPages( now::get, 1 ); // any second report's pages are over the budget
    small.page( PreviewPages.key( "a", List.of(), "s" ), "a", 0, report( 5 ) );
    now.incrementAndGet();
    small.page( PreviewPages.key( "b", List.of(), "s" ), "b", 0, report( 5 ) );
    assertEquals( 1, small.size(), "the longest unused goes; the one being read stays" );
    int before = compiled.get();
    small.page( PreviewPages.key( "b", List.of(), "s" ), "b", 0, report( 5 ) );
    assertEquals( before, compiled.get() );
    small.clear();
  }
}
