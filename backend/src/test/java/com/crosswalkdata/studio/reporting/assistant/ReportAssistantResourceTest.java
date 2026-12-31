/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.util.Json;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-1007: who may use the assistant, when, on what data, and that every request is audited. */
class ReportAssistantResourceTest {
  @TempDir
  Path dir;

  final AtomicBoolean admin = new AtomicBoolean( false );
  final AtomicBoolean author = new AtomicBoolean( true );
  final AtomicLong now = new AtomicLong( 1_000_000 );
  AiSettings ai;
  AssistantSettings settings;
  AssistantAudit audit;
  ReportAssistantTest.FakeModel model;
  boolean salesReadable = true;

  final ReportAssistantResource.Data data = new ReportAssistantResource.Data() {
    @Override
    public List<Map<String, Object>> readable() {
      return salesReadable ? List.of( Map.of( "domain", "sales.xmi", "model", "BV_SALES", "name", "Sales" ) ) : List.of();
    }

    @Override
    public JsonNode describe( String domain, String m ) {
      if ( !salesReadable || !"BV_SALES".equals( m ) ) {
        throw new SecurityException( "no" );
      }
      return ReportAssistantTest.sales( "" );
    }
  };

  @BeforeEach
  void setUp() {
    ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    audit = new AssistantAudit( now::get );
    model = new ReportAssistantTest.FakeModel( ReportAssistantTest.GOOD );
  }

  ReportAssistantResource resource( int hourly ) {
    return new ReportAssistantResource( settings, () -> ai, s -> model, data, () -> "suzy", admin::get, author::get, new Quota( hourly,
      now::get ), audit, now::get );
  }

  ReportAssistantResource resource() {
    return resource( 20 );
  }

  void turnOn() throws Exception {
    settings.write( true, "admin", 1 );
  }

  static String body( String request, String data ) {
    return "{\"request\":" + Json.MAPPER.valueToTree( request ) + ( data == null ? "" : ",\"data\":" + data ) + "}";
  }

  static final String SALES = "{\"domain\":\"sales.xmi\",\"model\":\"BV_SALES\"}";

  @Test
  void isOffUntilAnAdministratorTurnsItOn() throws Exception {
    ReportAssistantResource r = resource();
    @SuppressWarnings( "unchecked" ) Map<String, Object> status = (Map<String, Object>) r.status( true ).body();
    assertEquals( false, status.get( "available" ) );
    assertEquals( true, status.get( "providerReady" ) );
    assertEquals( false, status.get( "admin" ) ); // the designer offers the settings to administrators only
    assertEquals( 403, r.draft( body( "sales by region", SALES ), true ).status() );
    assertTrue( model.users.isEmpty() );
    assertEquals( "off", audit.all().get( 0 ).outcome() );

    assertEquals( 403, r.putSettings( "{\"enabled\":true}", true ).status() ); // not an administrator
    admin.set( true );
    assertEquals( 200, r.putSettings( "{\"enabled\":true}", true ).status() );
    @SuppressWarnings( "unchecked" ) Map<String, Object> on = (Map<String, Object>) r.status( true ).body();
    assertEquals( true, on.get( "available" ) );
  }

  @Test
  void needsTheSharedProvider() throws Exception {
    turnOn();
    ai = AiSettings.none();
    ReportAssistantResource.Reply r = resource().draft( body( "sales", SALES ), true );
    assertEquals( 503, r.status() );
    assertTrue( model.users.isEmpty() );
  }

  @Test
  void onlyAuthorsMayUseIt() throws Exception {
    turnOn();
    author.set( false );
    assertEquals( 403, resource().draft( body( "sales", SALES ), true ).status() );
    assertTrue( model.users.isEmpty() );
  }

  @Test
  void draftsOnTheChosenDataAndAuditsIt() throws Exception {
    turnOn();
    ReportAssistantResource.Reply r = resource().draft( body( "monthly sales by region", SALES ), true );
    assertEquals( 200, r.status() );
    JsonNode answer = Json.MAPPER.valueToTree( r.body() ).path( "answer" );
    assertEquals( "draft", answer.path( "action" ).asText() );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( "suzy", e.user() );
    assertEquals( "sales.xmi/BV_SALES", e.data() );
    assertEquals( "monthly sales by region", e.request() );
    assertEquals( "draft", e.outcome() );
    assertEquals( 1, e.calls() );
    assertEquals( 100, e.inputTokens() );
    assertEquals( "claude/claude-x", e.provider() );
  }

  @Test
  void picksTheDataWhenNoneIsChosen() throws Exception {
    turnOn();
    model = new ReportAssistantTest.FakeModel( "{\"action\":\"pick\",\"id\":\"sales.xmi|BV_SALES\",\"question\":null}", ReportAssistantTest.GOOD );
    JsonNode out = Json.MAPPER.valueToTree( resource().draft( body( "monthly sales by region", null ), true ).body() );
    assertEquals( "BV_SALES", out.path( "data" ).path( "model" ).asText() );
    assertEquals( "draft", out.path( "answer" ).path( "action" ).asText() );
    assertEquals( 2, audit.all().get( 0 ).calls() );
  }

  @Test
  void dataTheAuthorCantOpenIsRefusedBeforeTheModelSeesIt() throws Exception {
    turnOn();
    salesReadable = false;
    ReportAssistantResource.Reply r = resource().draft( body( "sales", SALES ), true );
    assertEquals( 403, r.status() );
    assertTrue( model.users.isEmpty() );
    assertEquals( "refused", audit.all().get( 0 ).outcome() );
  }

  @Test
  void aDraftNamingOtherFieldsIsRefusedAndAudited() throws Exception {
    turnOn();
    String bad = ReportAssistantTest.GOOD.replace( "CAT|SALES\",\"aggregation\":\"SUM\"", "CAT|SALARY\",\"aggregation\":\"SUM\"" );
    model = new ReportAssistantTest.FakeModel( bad, bad );
    ReportAssistantResource.Reply r = resource().draft( body( "sales", SALES ), true );
    assertEquals( 422, r.status() );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( "refused", e.outcome() );
    assertEquals( 2, e.calls() );
  }

  @Test
  void limitsRequestsPerHour() throws Exception {
    turnOn();
    model = new ReportAssistantTest.FakeModel( ReportAssistantTest.GOOD, ReportAssistantTest.GOOD );
    ReportAssistantResource r = resource( 1 );
    assertEquals( 200, r.draft( body( "sales", SALES ), true ).status() );
    assertEquals( 429, r.draft( body( "sales", SALES ), true ).status() );
    now.addAndGet( 3_600_001 );
    assertEquals( 200, r.draft( body( "sales", SALES ), true ).status() );
  }

  @Test
  void theAuditKeepsTheRequestCappedAndShowsItToAdministratorsOnly() throws Exception {
    turnOn();
    String longRequest = "sales by region ".repeat( 60 ).trim(); // under MAX_REQUEST, over the audit's cap
    resource().draft( body( longRequest, SALES ), true );
    assertTrue( audit.all().get( 0 ).request().length() <= AssistantAudit.REQUEST_CHARS );
    assertEquals( 403, resource().audit( 0, null, true ).status() );
    admin.set( true );
    JsonNode page = Json.MAPPER.valueToTree( resource().audit( 0, "suz", true ).body() );
    assertEquals( 1, page.path( "matching" ).asInt() );
    assertEquals( "suzy", page.path( "entries" ).get( 0 ).path( "user" ).asText() );
  }

  @Test
  void settingsShowTheProviderWithoutItsKey() throws Exception {
    admin.set( true );
    JsonNode s = Json.MAPPER.valueToTree( resource().getSettings( true ).body() );
    assertFalse( s.path( "enabled" ).asBoolean() );
    assertEquals( "claude", s.path( "provider" ).path( "provider" ).asText() );
    assertFalse( s.toString().contains( "\"k\"" ) );
    admin.set( false );
    assertEquals( 403, resource().getSettings( true ).status() );
  }

  @Test
  void anUnreadableSettingsFileIsOff() throws Exception {
    java.nio.file.Files.writeString( dir.resolve( "assistant.json" ), "{not json" );
    assertFalse( settings.read().enabled() );
    assertNull( settings.read().updatedBy() );
  }

  /** CWBA-1415: drafts too: the console's language, else the session's. */
  @Test
  void draftsAreToldTheAuthorsLanguage() throws Exception {
    turnOn();
    model = new ReportAssistantTest.FakeModel( ReportAssistantTest.GOOD, ReportAssistantTest.GOOD );
    ReportAssistantResource r = resource();
    r.sessionLocale = () -> java.util.Locale.ITALIAN;
    String b = body( "monthly sales by region", SALES );
    r.draft( b.substring( 0, b.length() - 1 ) + ",\"language\":\"de-DE\"}", true );
    assertTrue( model.systems.get( 0 ).contains( "The author's language is German (Germany) (de-DE)" ), model.systems.get( 0 ) );
    r.draft( b, true );
    assertTrue( model.systems.get( 1 ).contains( "The author's language is Italian (it)" ), model.systems.get( 1 ) );
  }
}
