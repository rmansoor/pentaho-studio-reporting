/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.common.ai.AiSettings;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1011: what one scheduled run decides, as the schedule's owner, and what it audits. */
class SummaryRunTest {
  @TempDir
  Path dir;

  static final String PATH = "/home/suzy/weekly.xtable";
  final AtomicBoolean author = new AtomicBoolean( true );
  final AtomicLong now = new AtomicLong( 1_000_000 );
  final AtomicInteger calls = new AtomicInteger();
  SummaryStore store;
  AssistantSettings settings;
  AssistantAudit audit;
  AiSettings ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
  ReportAssistant.Model model;

  @BeforeEach
  void setUp() throws Exception {
    store = new SummaryStore( () -> dir.resolve( "scheduled-summaries.json" ) );
    store.write( List.of( new SummaryStore.Entry( "L1", "suzy", PATH, false, "admin", 1 ) ), 2 );
    settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    settings.write( true, "admin", 1 );
    audit = new AssistantAudit( now::get );
    answer( "{\"summary\":\"Sales were $3,234.50.\"}" );
  }

  void answer( String json ) {
    model = ( system, user, schema ) -> {
      calls.incrementAndGet();
      return new ReportAssistant.Completion( json, 300, 40 );
    };
  }

  SummaryRun run() {
    return new SummaryRun( store, settings, () -> ai, s -> model, author::get, audit, () -> LocalDate.of( 2026, 12, 25 ), Locale.US );
  }

  SummaryRun.Paragraph go( String lineage, String owner, String path ) {
    return run().run( lineage, owner, path, ScheduledSummaryTest.sales( 1000, 234.5, 2000 ) );
  }

  @Test
  void writesTheParagraphAndAuditsItsCost() {
    SummaryRun.Paragraph p = go( "L1", "suzy", PATH );
    assertEquals( "Summary written by the AI assistant (Dec 25, 2026)", p.label() );
    assertEquals( "Sales were $3,234.50.", p.text() );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( List.of( "suzy", PATH, "scheduled summary L1", "summary" ), List.of( e.user(), e.data(), e.request(), e.outcome() ) );
    assertEquals( 1, e.calls() );
    assertEquals( 300, e.inputTokens() );
    assertEquals( 1, store.usedOn( "2026-12-25" ) );
    assertNotNull( store.previous( "L1" ), "kept for next time's comparison" );
  }

  @Test
  void schedulesNotOptedInAreLeftAlone() {
    assertNull( go( "L2", "suzy", PATH ) );
    assertEquals( 0, calls.get() );
    assertTrue( audit.all().isEmpty() );
  }

  @Test
  void consentDoesntCarryOverToAnotherOwnerOrReport() {
    assertNull( go( "L1", "joe", PATH ) );
    assertNull( store.find( "L1" ), "taken off the list" );
    assertEquals( "refused", audit.all().get( 0 ).outcome() );
    assertEquals( 0, calls.get() );

    store = new SummaryStore( () -> dir.resolve( "other.json" ) );
    assertDoesNotThrow( () -> store.write( List.of( new SummaryStore.Entry( "L1", "suzy", PATH, false, "admin", 1 ) ), 2 ) );
    assertNull( go( "L1", "suzy", "/home/suzy/other.xtable" ) );
    assertNull( store.find( "L1" ) );
    assertEquals( 0, calls.get() );
  }

  @Test
  void theSwitchTheProviderAndTheOwnersRoleAreCheckedAtEachRun() throws Exception {
    settings.write( false, "admin", 2 );
    assertEquals( "Summary skipped: the report assistant is off or has no AI provider", go( "L1", "suzy", PATH ).text() );
    settings.write( true, "admin", 3 );
    ai = null;
    assertNull( go( "L1", "suzy", PATH ).label() );
    ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    author.set( false );
    assertEquals( "Summary skipped: the schedule's owner can't use the assistant", go( "L1", "suzy", PATH ).text() );
    assertEquals( 0, calls.get() );
    assertEquals( 0, store.usedOn( "2026-12-25" ), "nothing counted against the cap" );
  }

  @Test
  void stopsAtTheDailyCap() {
    assertNotNull( go( "L1", "suzy", PATH ).label() );
    assertNotNull( go( "L1", "suzy", PATH ).label() );
    SummaryRun.Paragraph third = go( "L1", "suzy", PATH );
    assertNull( third.label() );
    assertEquals( "Summary skipped: today's limit of summaries is reached", third.text() );
    assertEquals( 2, calls.get() );
    assertEquals( "over-quota", audit.all().get( 0 ).outcome() );
  }

  @Test
  void aSummaryWithAnUnknownNumberIsReplacedByANote() {
    answer( "{\"summary\":\"Sales will reach $9,000 next week.\"}" );
    SummaryRun.Paragraph p = go( "L1", "suzy", PATH );
    assertNull( p.label() );
    assertEquals( "Summary skipped: it named a figure the report doesn't show", p.text() );
    assertEquals( "refused", audit.all().get( 0 ).outcome() );
    assertEquals( 1, audit.all().get( 0 ).calls(), "the call still counts" );
  }

  @Test
  void aFailingProviderGivesANoteNotAFailedRun() {
    model = ( s, u, schema ) -> {
      throw new IllegalStateException( "provider down" );
    };
    SummaryRun.Paragraph p = go( "L1", "suzy", PATH );
    assertEquals( "Summary skipped: the assistant couldn't answer", p.text() );
    assertEquals( "error", audit.all().get( 0 ).outcome() );
  }

  @Test
  void comparesWithThePreviousRun() {
    go( "L1", "suzy", PATH );
    StringBuilder seen = new StringBuilder();
    model = ( s, u, schema ) -> {
      seen.append( u );
      return new ReportAssistant.Completion( "{\"summary\":\"Sales were $3,234.50, the same as last time.\"}", 1, 1 );
    };
    go( "L1", "suzy", PATH );
    assertTrue( seen.toString().contains( "<previous>" ) );
  }

  @Test
  void readsTheLineageFromTheRunsValues() {
    assertEquals( "abc", SummaryRun.lineage( java.util.Map.of( "lineage-id", "abc" ) ) );
    assertNull( SummaryRun.lineage( java.util.Map.of() ) );
    assertNull( SummaryRun.lineage( null ) );
  }
}
