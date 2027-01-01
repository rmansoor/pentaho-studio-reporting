/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.util.Json;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1008: the formula endpoint shares the drafts' switch, provider, quota and audit, and reads the report as the author. */
class FormulaAssistantResourceTest {
  @TempDir
  Path dir;

  final AtomicBoolean admin = new AtomicBoolean( false );
  final AtomicBoolean author = new AtomicBoolean( true );
  final AtomicLong now = new AtomicLong( 1_000_000 );
  AssistantSettings settings;
  AssistantAudit audit;
  ReportAssistantTest.FakeModel model;
  boolean readable = true;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void setUp() throws Exception {
    settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    settings.write( true, "admin", 1 );
    audit = new AssistantAudit( now::get );
    model = new ReportAssistantTest.FakeModel( FormulaAssistantTest.MARGIN, FormulaAssistantTest.MARGIN, ReportAssistantTest.GOOD );
  }

  ReportAssistantResource resource( int hourly ) {
    AiSettings ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    return new ReportAssistantResource( settings, () -> ai, s -> model, new ReportAssistantResource.Data() {
      @Override
      public List<Map<String, Object>> readable() {
        return List.of( Map.of( "domain", "sales.xmi", "model", "BV_SALES", "name", "Sales" ) );
      }

      @Override
      public JsonNode describe( String domain, String m ) {
        return ReportAssistantTest.sales( "" );
      }
    }, () -> "suzy", admin::get, author::get, new Quota( hourly, now::get ), audit, now::get, path -> {
      if ( !readable ) {
        throw new ReportAssistantResource.NoReport( 403, "You can't open that report" );
      }
      return FormulaAssistantTest.fields( "" );
    }, () -> List.of( "SUM", "IF" ), FormulaAssistant.ENGINE );
  }

  static String body( String mode, String request, String formula ) {
    return Json.MAPPER.createObjectNode().put( "mode", mode ).put( "request", request ).put( "formula", formula ).put( "path", "/home/suzy/a.prpt" )
      .toString();
  }

  @Test
  void writesAFormulaAndAuditsIt() {
    ReportAssistantResource.Reply r = resource( 20 ).formula( body( "write", "margin %", null ), true );
    assertEquals( 200, r.status() );
    assertEquals( "formula", ( (JsonNode) ( (Map<?, ?>) r.body() ).get( "answer" ) ).path( "action" ).asText() );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( List.of( "suzy", "/home/suzy/a.prpt", "formula write: margin %", "formula" ), List.of( e.user(), e.data(), e.request(), e.outcome() ) );
  }

  @Test
  void theSwitchAuthorsAndTheReportApply() throws Exception {
    readable = false;
    assertEquals( 403, resource( 20 ).formula( body( "write", "margin %", null ), true ).status() );
    assertEquals( "refused", audit.all().get( 0 ).outcome() );
    readable = true;
    author.set( false );
    assertEquals( 403, resource( 20 ).formula( body( "write", "margin %", null ), true ).status() );
    author.set( true );
    settings.write( false, "admin", 2 );
    assertEquals( 403, resource( 20 ).formula( body( "write", "margin %", null ), true ).status() );
    assertEquals( 0, model.users.size(), "the model wasn't asked" );
  }

  @Test
  void badInputIsRefusedBeforeTheModel() {
    ReportAssistantResource r = resource( 20 );
    assertEquals( 400, r.formula( body( "translate", "x", null ), true ).status() );
    assertEquals( 422, r.formula( body( "explain", null, "" ), true ).status() );
    assertEquals( 400, r.formula( Json.MAPPER.createObjectNode().put( "mode", "write" ).put( "request", "x" ).put( "path", "../x" ).toString(), true )
      .status() );
    assertEquals( 0, model.users.size() );
  }

  @Test
  void draftsAndFormulasShareOneHourlyQuotaAndItsMessageSaysSo() {
    ReportAssistantResource r = resource( 2 );
    assertEquals( 200, r.formula( body( "write", "margin %", null ), true ).status() );
    assertEquals( 200, r.formula( body( "write", "margin %", null ), true ).status() );
    ReportAssistantResource.Reply over = r.draft( "{\"request\":\"sales\",\"data\":{\"domain\":\"sales.xmi\",\"model\":\"BV_SALES\"}}", true );
    assertEquals( 429, over.status() );
    assertEquals( "You've used 2 assistant requests this hour across report drafting, formulas, parameters and SQL. You can ask again in 60 minutes.",
      ( (Map<?, ?>) over.body() ).get( "error" ) );
  }

  /** CWBA-1450: the hourly-limit refusal says when the next request is allowed, in its text and as Retry-After, so the page doesn't retry it. */
  @Test
  void theHourlyLimitSaysWhenItResets() {
    ReportAssistantResource r = resource( 2 );
    assertEquals( 200, r.formula( body( "write", "margin %", null ), true ).status() );
    now.addAndGet( 5 * 60_000L );
    assertEquals( 200, r.formula( body( "write", "margin %", null ), true ).status() );
    now.addAndGet( 5 * 60_000L + 30_000L );
    ReportAssistantResource.Reply over = r.formula( body( "write", "margin %", null ), true );
    assertEquals( 429, over.status() );
    // the first request leaves the hour 49.5 minutes from now: the text rounds up, the header is exact
    assertEquals( "You've used 2 assistant requests this hour across report drafting, formulas, parameters and SQL. You can ask again in 50 minutes.",
      ( (Map<?, ?>) over.body() ).get( "error" ) );
    assertEquals( 2970L, over.retryAfter() );
    assertEquals( Map.of( "Retry-After", "2970" ), over.headers() );
    // other refusals carry no Retry-After: the page may retry those
    assertEquals( Map.of(), ReportAssistantResource.Reply.error( 429, "busy" ).headers() );
  }

  /** CWBA-1415: the formula assistant answers in the console's language, sent with the request. */
  @Test
  void toldTheAuthorsLanguageFromTheConsole() {
    ReportAssistantResource r = resource( 20 );
    r.sessionLocale = () -> java.util.Locale.GERMAN;
    String b = ( (com.fasterxml.jackson.databind.node.ObjectNode) Json.parse( body( "explain", null, "=UPPER([REGION])" ) ) ).put( "language", "en-US" )
      .toString();
    r.formula( b, true );
    assertTrue( model.systems.get( 0 ).contains( "The author's language is English (United States) (en-US)" ), model.systems.get( 0 ) );
    // no language sent: the session's
    r.formula( body( "write", "margin %", null ), true );
    assertTrue( model.systems.get( 1 ).contains( "The author's language is German" ), model.systems.get( 1 ) );
  }
}
