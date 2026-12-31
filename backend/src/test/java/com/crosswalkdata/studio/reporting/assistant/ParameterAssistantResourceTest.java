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

/** CWBA-1009: the parameters endpoint shares the switch, provider, quota and audit, and reads the report as the author. */
class ParameterAssistantResourceTest {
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
    model = new ReportAssistantTest.FakeModel( ParameterAssistantTest.RANGE_AND_REGION, ParameterAssistantTest.RANGE_AND_REGION, FormulaAssistantTest.MARGIN );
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
      return ParameterAssistantTest.fields( "" );
    }, () -> List.of( "DATE", "TODAY", "YEAR" ), FormulaAssistant.ENGINE );
  }

  static String body( String request ) {
    return Json.MAPPER.createObjectNode().put( "request", request ).put( "path", "/home/suzy/a.prpt" ).toString();
  }

  @Test
  void proposesParametersAndAuditsThem() {
    ReportAssistantResource.Reply r = resource( 20 ).parameters( body( "a date range and a region" ), true );
    assertEquals( 200, r.status() );
    JsonNode answer = (JsonNode) ( (Map<?, ?>) r.body() ).get( "answer" );
    assertEquals( "parameters", answer.path( "action" ).asText() );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( List.of( "suzy", "/home/suzy/a.prpt", "parameters: a date range and a region", "parameters" ),
      List.of( e.user(), e.data(), e.request(), e.outcome() ) );
    assertEquals( "StartDate, EndDate, Regions", e.detail() );
  }

  @Test
  void theSwitchAuthorsAndTheReportApply() throws Exception {
    readable = false;
    assertEquals( 403, resource( 20 ).parameters( body( "region" ), true ).status() );
    readable = true;
    author.set( false );
    assertEquals( 403, resource( 20 ).parameters( body( "region" ), true ).status() );
    author.set( true );
    settings.write( false, "admin", 2 );
    assertEquals( 403, resource( 20 ).parameters( body( "region" ), true ).status() );
    assertEquals( 0, model.users.size(), "the model wasn't asked" );
  }

  @Test
  void badInputIsRefusedBeforeTheModel() {
    ReportAssistantResource r = resource( 20 );
    assertEquals( 422, r.parameters( body( " " ), true ).status() );
    assertEquals( 400, r.parameters( Json.MAPPER.createObjectNode().put( "request", "x" ).put( "path", "/x.txt" ).toString(), true ).status() );
    assertEquals( 0, model.users.size() );
  }

  @Test
  void parametersAndFormulasShareTheHourlyQuota() {
    ReportAssistantResource r = resource( 2 );
    assertEquals( 200, r.parameters( body( "region" ), true ).status() );
    assertEquals( 200, r.parameters( body( "region" ), true ).status() );
    assertEquals( 429, r.formula( FormulaAssistantResourceTest.body( "write", "margin %", null ), true ).status() );
  }

  /** CWBA-1415: proposed labels and the explanation come in the console's language. */
  @Test
  void toldTheAuthorsLanguageFromTheConsole() {
    var b = (com.fasterxml.jackson.databind.node.ObjectNode) Json.parse( body( "a date range and a region" ) );
    resource( 20 ).parameters( b.put( "language", "zh-CN" ).toString(), true );
    assertTrue( model.systems.get( 0 ).contains( "The author's language is Chinese (China) (zh-CN)" ), model.systems.get( 0 ) );
  }
}
