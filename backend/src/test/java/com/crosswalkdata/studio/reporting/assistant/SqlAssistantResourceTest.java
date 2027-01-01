/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.crosswalkdata.studio.reporting.designer.DesignerSqlSchema;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.util.Json;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1010: the SQL endpoint shares the switch, provider, quota and audit, and reads the source as the author. */
class SqlAssistantResourceTest {
  @TempDir
  Path dir;

  final AtomicBoolean admin = new AtomicBoolean( false );
  final AtomicBoolean author = new AtomicBoolean( true );
  final AtomicLong now = new AtomicLong( 1_000_000 );
  final List<String> opened = new ArrayList<>();
  AssistantSettings settings;
  AssistantAudit audit;
  ReportAssistantTest.FakeModel model;
  int refuse;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void setUp() throws Exception {
    settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    settings.write( true, "admin", 1 );
    audit = new AssistantAudit( now::get );
    model = new ReportAssistantTest.FakeModel( SqlAssistantTest.TOTALS, SqlAssistantTest.TOTALS, SqlAssistantTest.TOTALS, FormulaAssistantTest.MARGIN );
  }

  ReportAssistantResource resource( int hourly ) {
    AiSettings ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    ReportAssistantResource r = new ReportAssistantResource( settings, () -> ai, s -> model, new ReportAssistantResource.Data() {
      @Override
      public List<Map<String, Object>> readable() {
        return List.of();
      }

      @Override
      public JsonNode describe( String domain, String m ) {
        return ReportAssistantTest.sales( "" );
      }
    }, () -> "suzy", admin::get, author::get, new Quota( hourly, now::get ), audit, now::get,
      path -> ParameterAssistantTest.fields( "" ), () -> List.of( "DATE", "TODAY", "YEAR" ), FormulaAssistant.ENGINE );
    r.sqlSource = ( path, source ) -> {
      opened.add( path + " " + source );
      if ( refuse != 0 ) {
        throw new ReportAssistantResource.NoReport( refuse, refuse == 403 ? "The SQL helper needs the Write Report Queries permission"
          : "The connection jdbc/X isn't approved for report queries" );
      }
      return new ReportAssistantResource.SqlOpened( SqlAssistantTest.TABLES, List.of( "Region" ),
        names -> sql -> DesignerSqlSchema.problem( sql, names, SqlAssistantTest.TABLES ) );
    };
    return r;
  }

  static String body( String mode, String request, String sql ) {
    var b = Json.MAPPER.createObjectNode().put( "mode", mode ).put( "path", "/home/suzy/a.prpt" ).put( "source", "d0" );
    if ( request != null ) {
      b.put( "request", request );
    }
    if ( sql != null ) {
      b.put( "sql", sql );
    }
    return b.toString();
  }

  @Test
  void writesAQueryAndAuditsIt() {
    ReportAssistantResource.Reply r = resource( 20 ).sql( body( "write", "sales per region", null ), true );
    assertEquals( 200, r.status() );
    JsonNode answer = (JsonNode) ( (Map<?, ?>) r.body() ).get( "answer" );
    assertEquals( "sql", answer.path( "action" ).asText() );
    assertEquals( List.of( "/home/suzy/a.prpt d0" ), opened );
    AssistantAudit.Entry e = audit.all().get( 0 );
    assertEquals( List.of( "suzy", "/home/suzy/a.prpt", "sql write: sales per region", "sql" ), List.of( e.user(), e.data(), e.request(), e.outcome() ) );
    assertTrue( e.detail().startsWith( "SELECT REGION" ) );
  }

  static final String BY_YEAR = SqlAssistantTest.answer( "sql", "SELECT REGION, SUM(TOTAL) AS TOTAL FROM ORDERS WHERE YEAR_ID = ${Year} GROUP BY REGION",
    "Totals per region for the year in ${Year}." );

  static String withParameters( String body, String... names ) {
    var b = (com.fasterxml.jackson.databind.node.ObjectNode) Json.parse( body );
    var a = b.putArray( "parameters" );
    for ( String n : names ) {
      a.add( n );
    }
    return b.toString();
  }

  /**
   * CWBA-1448: the editor sends the report's parameters as they are in the editor, saved or not, so a query that uses a
   * parameter added but not saved yet is offered (Apply, Run query and Save check it again against what is saved).
   */
  @Test
  void usesTheEditorsUnsavedParametersAndAuditsThatItDid() {
    model = new ReportAssistantTest.FakeModel( BY_YEAR, BY_YEAR );
    ReportAssistantResource r = resource( 20 );
    ReportAssistantResource.Reply ok = r.sql( withParameters( body( "write", "totals per region in ${Year}", null ), "Region", "Year" ), true );
    assertEquals( 200, ok.status() );
    JsonNode answer = (JsonNode) ( (Map<?, ?>) ok.body() ).get( "answer" );
    assertEquals( "sql", answer.path( "action" ).asText(), answer.toString() );
    // the model is told about the editor's parameters
    assertTrue( model.users.get( 0 ).contains( "\"parameters\":[\"Region\",\"Year\"]" ), model.users.get( 0 ) );
    AssistantAudit.Entry e = audit.all().get( 0 );
    // the audit says unsaved parameters were used, without naming them
    assertEquals( "sql write: totals per region in ${Year} (with unsaved parameters)", e.request() );
    assertEquals( "sql", e.outcome() );
  }

  @Test
  void withoutTheEditorsParametersTheSavedOnesApply() {
    model = new ReportAssistantTest.FakeModel( BY_YEAR, BY_YEAR );
    ReportAssistantResource.Reply r = resource( 20 ).sql( body( "write", "totals per region in ${Year}", null ), true );
    JsonNode answer = (JsonNode) ( (Map<?, ?>) r.body() ).get( "answer" );
    assertEquals( "unchecked", answer.path( "action" ).asText() );
    assertEquals( "${Year} is not a declared parameter", answer.path( "error" ).asText() );
    assertEquals( "sql write: totals per region in ${Year}", audit.all().get( 0 ).request() );
  }

  @Test
  void theSameParametersAsSavedAreNotMarkedUnsaved() {
    resource( 20 ).sql( withParameters( body( "write", "sales per region", null ), "Region" ), true );
    assertEquals( "sql write: sales per region", audit.all().get( 0 ).request() );
  }

  @Test
  void theEditorsParametersAreNamesOnlyAndCapped() {
    ReportAssistantResource r = resource( 20 );
    assertEquals( 400, r.sql( body( "write", "x", null ).replace( "}", ",\"parameters\":\"Year\"}" ), true ).status() );
    assertEquals( 400, r.sql( body( "write", "x", null ).replace( "}", ",\"parameters\":[1]}" ), true ).status() );
    assertEquals( 400, r.sql( withParameters( body( "write", "x", null ), "Ye}ar" ), true ).status() );
    assertEquals( 400, r.sql( withParameters( body( "write", "x", null ), "" ), true ).status() );
    assertEquals( 400, r.sql( withParameters( body( "write", "x", null ), "a\nb" ), true ).status() );
    assertEquals( 400, r.sql( withParameters( body( "write", "x", null ), "x".repeat( 101 ) ), true ).status() );
    assertEquals( 400, r.sql( withParameters( body( "write", "x", null ), java.util.stream.IntStream.range( 0, 201 ).mapToObj( i -> "p" + i )
      .toArray( String[]::new ) ), true ).status() );
    // a report's parameter names may have spaces, as in Report Designer
    assertEquals( 200, r.sql( withParameters( body( "write", "x", null ), "Region", "Order year" ), true ).status() );
    assertEquals( 1, model.users.size(), "only the good request reached the model" );
  }

  @Test
  void theSwitchAuthorsPermissionAndApprovalApply() throws Exception {
    refuse = 403;
    assertEquals( 403, resource( 20 ).sql( body( "write", "x", null ), true ).status() );
    refuse = 400;
    ReportAssistantResource.Reply r = resource( 20 ).sql( body( "write", "x", null ), true );
    assertEquals( 400, r.status() );
    assertTrue( String.valueOf( ( (Map<?, ?>) r.body() ).get( "error" ) ).contains( "isn't approved" ) );
    refuse = 0;
    author.set( false );
    assertEquals( 403, resource( 20 ).sql( body( "write", "x", null ), true ).status() );
    author.set( true );
    settings.write( false, "admin", 2 );
    assertEquals( 403, resource( 20 ).sql( body( "write", "x", null ), true ).status() );
    assertEquals( 0, model.users.size(), "the model wasn't asked" );
  }

  @Test
  void badInputIsRefusedBeforeTheModel() {
    ReportAssistantResource r = resource( 20 );
    assertEquals( 422, r.sql( body( "write", " ", null ), true ).status() );
    assertEquals( 400, r.sql( body( "drop", "x", null ), true ).status() );
    assertEquals( 400, r.sql( body( "write", "x", null ).replace( "\"d0\"", "\"../x\"" ), true ).status() );
    assertEquals( 400, r.sql( body( "write", "x", null ).replace( "a.prpt", "a.txt" ), true ).status() );
    assertEquals( 0, model.users.size() );
    assertEquals( List.of(), opened );
  }

  @Test
  void sqlSharesTheHourlyQuota() {
    ReportAssistantResource r = resource( 2 );
    assertEquals( 200, r.sql( body( "write", "a", null ), true ).status() );
    assertEquals( 200, r.sql( body( "write", "b", null ), true ).status() );
    ReportAssistantResource.Reply over = r.formula( FormulaAssistantResourceTest.body( "write", "margin %", null ), true );
    assertEquals( 429, over.status() );
  }

  /** CWBA-1415: the SQL helper answers (and asks) in the console's language. */
  @Test
  void toldTheAuthorsLanguageFromTheConsole() {
    ReportAssistantResource r = resource( 20 );
    r.sessionLocale = () -> java.util.Locale.ENGLISH;
    var b = (com.fasterxml.jackson.databind.node.ObjectNode) Json.parse( body( "write", "number of encounters per facility", null ) );
    r.sql( b.put( "language", "es-ES" ).toString(), true );
    assertTrue( model.systems.get( 0 ).contains( "The author's language is Spanish (Spain) (es-ES)" ), model.systems.get( 0 ) );
    assertTrue( model.systems.get( 0 ).startsWith( SqlAssistant.INSTRUCTIONS ) );
  }
}
