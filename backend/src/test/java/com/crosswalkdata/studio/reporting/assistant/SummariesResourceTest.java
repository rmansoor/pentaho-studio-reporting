/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.util.Json;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1011: only administrators choose which schedules get a summary; owner and report come from the scheduler. */
class SummariesResourceTest {
  @TempDir
  Path dir;

  final AtomicBoolean admin = new AtomicBoolean( true );
  final AtomicLong now = new AtomicLong( 1_000_000 );
  final List<ReportAssistantResource.QuickSchedule> jobs = new ArrayList<>( List.of(
    new ReportAssistantResource.QuickSchedule( "L1", "Weekly sales", "suzy", "/home/suzy/weekly.xtable" ),
    new ReportAssistantResource.QuickSchedule( "L2", "Monthly", "joe", "/public/monthly.xtable" ) ) );
  SummaryStore store;

  @BeforeEach
  void setUp() {
    store = new SummaryStore( () -> dir.resolve( "scheduled-summaries.json" ) );
  }

  ReportAssistantResource resource() {
    AssistantSettings settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    AiSettings ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    ReportAssistantResource r = new ReportAssistantResource( settings, () -> ai, s -> null, null, () -> "admin", admin::get, () -> true,
      new Quota( 20, now::get ), new AssistantAudit( now::get ), now::get );
    r.summaryStore = store;
    r.quickSchedules = () -> List.copyOf( jobs );
    r.summaryDay = () -> java.time.LocalDate.of( 2026, 12, 25 ).toEpochDay();
    return r;
  }

  @SuppressWarnings( "unchecked" )
  static List<Map<String, Object>> schedules( ReportAssistantResource.Reply r ) {
    return (List<Map<String, Object>>) ( (Map<String, Object>) r.body() ).get( "schedules" );
  }

  @Test
  void listsTheQuickSchedulesOffByDefault() {
    ReportAssistantResource.Reply r = resource().getSummaries( true );
    assertEquals( 200, r.status() );
    Map<?, ?> body = (Map<?, ?>) r.body();
    assertEquals( SummaryStore.DEFAULT_DAILY_CAP, body.get( "dailyCap" ) );
    assertEquals( 0, body.get( "usedToday" ) );
    assertEquals( 2, schedules( r ).size() );
    assertEquals( false, schedules( r ).get( 0 ).get( "summary" ) );
  }

  @Test
  void savesTheListWithOwnerAndReportFromTheScheduler() {
    ReportAssistantResource.Reply r = resource().putSummaries(
      "{\"dailyCap\":10,\"schedules\":[{\"lineage\":\"L1\",\"groupNames\":true,\"owner\":\"admin\",\"path\":\"/etc/x\"}]}", true );
    assertEquals( 200, r.status() );
    SummaryStore.Entry e = store.find( "L1" );
    assertEquals( List.of( "suzy", "/home/suzy/weekly.xtable", "admin" ), List.of( e.owner(), e.path(), e.by() ) );
    assertTrue( e.groupNames() );
    assertEquals( 10, store.dailyCap() );
    assertEquals( true, schedules( r ).get( 0 ).get( "summary" ) );
    assertEquals( false, schedules( r ).get( 1 ).get( "summary" ) );
  }

  @Test
  void refusesNonAdministratorsAndBadInput() {
    admin.set( false );
    assertEquals( 403, resource().getSummaries( true ).status() );
    assertEquals( 403, resource().putSummaries( "{\"dailyCap\":1,\"schedules\":[]}", true ).status() );
    admin.set( true );
    assertEquals( 400, resource().putSummaries( "{\"dailyCap\":-1,\"schedules\":[]}", true ).status() );
    assertEquals( 400, resource().putSummaries( "{\"dailyCap\":\"9\",\"schedules\":[]}", true ).status() );
    assertEquals( 400, resource().putSummaries( "{\"dailyCap\":5}", true ).status() );
    assertEquals( 400, resource().putSummaries( "{\"dailyCap\":5,\"schedules\":[{\"lineage\":\"nope\"}]}", true ).status() );
    assertEquals( 400, resource().putSummaries( "not json", true ).status() );
    assertTrue( store.entries().isEmpty() );
  }

  @Test
  void dropsASchedulesConsentWhenItsOwnerOrReportChanges() {
    resource().putSummaries( "{\"dailyCap\":5,\"schedules\":[{\"lineage\":\"L1\"},{\"lineage\":\"L2\"}]}", true );
    jobs.set( 0, new ReportAssistantResource.QuickSchedule( "L1", "Weekly sales", "joe", "/home/suzy/weekly.xtable" ) );
    jobs.set( 1, new ReportAssistantResource.QuickSchedule( "L2", "Monthly", "joe", "/public/other.xtable" ) );
    ReportAssistantResource.Reply r = resource().getSummaries( true );
    assertTrue( store.entries().isEmpty() );
    assertEquals( false, schedules( r ).get( 0 ).get( "summary" ) );
    assertEquals( false, schedules( r ).get( 1 ).get( "summary" ) );
  }

  @Test
  void dropsRemovedSchedulesAndTheirFigures() throws Exception {
    resource().putSummaries( "{\"dailyCap\":5,\"schedules\":[{\"lineage\":\"L1\"}]}", true );
    store.remember( "L1", Json.parse( "{\"totals\":[]}" ) );
    jobs.remove( 0 );
    resource().getSummaries( true );
    assertNull( store.find( "L1" ) );
    assertNull( store.previous( "L1" ) );
  }

  @Test
  void keepsWhoOptedInWhenNothingChanged() {
    resource().putSummaries( "{\"dailyCap\":5,\"schedules\":[{\"lineage\":\"L1\"}]}", true );
    long first = store.find( "L1" ).at();
    now.addAndGet( 5000 );
    resource().putSummaries( "{\"dailyCap\":6,\"schedules\":[{\"lineage\":\"L1\"}]}", true );
    assertEquals( first, store.find( "L1" ).at() );
  }
}
