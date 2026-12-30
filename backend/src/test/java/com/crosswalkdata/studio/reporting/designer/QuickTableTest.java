/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import com.crosswalkdata.studio.reporting.prd.QuickAgain;
import com.crosswalkdata.studio.reporting.prd.QuickReports;
import com.crosswalkdata.studio.reporting.sources.SourcesResource;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-706: a dashboard's viewers see a .prpt report widget as a table, from its Quick settings, with read access only. */
class QuickTableTest {
  private static final String PATH = "/public/Sales.prpt";
  private static final String QUERY = "SELECT T, C, P, S, Q FROM SALES ORDER BY T, C, P";

  private final Supplier<IUnifiedRepository> repository = QuickResource.repository;
  private final Supplier<Boolean> enabled = QuickBase.enabled;
  private EnumSet<RepositoryFilePermission> granted = EnumSet.of( RepositoryFilePermission.READ );
  private byte[] prpt;
  private String version = "7";
  private final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();

  @BeforeEach
  void hooks() throws Exception {
    QuickReports.boot();
    ObjectNode file = QuickReports.ALL.get( "grouped" ).deepCopy();
    file.putObject( "source" ).put( "type", "sql" ).put( "name", "DB" ).put( "query", QUERY );
    prpt = QuickAgain.make( file, QUERY );
    IUnifiedRepository repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return PATH.equals( a[ 0 ] ) ? new RepositoryFile.Builder( "1", "Sales.prpt" ).path( PATH ).versionId( version ).fileSize( (long) prpt.length ).build() : null;
        case "getDataForRead":
          reads.incrementAndGet();
          return new SimpleRepositoryFileData( new ByteArrayInputStream( prpt ), "UTF-8", "application/zip" );
        case "hasAccess":
          @SuppressWarnings( "unchecked" ) EnumSet<RepositoryFilePermission> wanted = (EnumSet<RepositoryFilePermission>) a[ 1 ];
          return granted.containsAll( wanted );
        default:
          throw new AssertionError( "reading a report's table called " + m.getName() );
      }
    } );
    QuickResource.repository = () -> repo;
    QuickBase.enabled = () -> true;
    QuickReadCache.clear();
  }

  @AfterEach
  void restore() {
    QuickResource.repository = repository;
    QuickBase.enabled = enabled;
    QuickReadCache.clear();
  }

  /** CWBA-708: one parse per version of the file, however many widgets and calls read it. */
  @Test
  void aVersionIsParsedOnce() {
    for ( int i = 0; i < 5; i++ ) {
      assertEquals( 200, QuickResource.tableOf( PATH ).status() );
      assertEquals( "Grouped", QuickResource.readableSettings( PATH ).path( "title" ).asText() );
    }
    assertEquals( 1, reads.get() );
    // the cached answer is the same as a parsed one, and nothing a caller changes leaks into the next answer
    ( (ObjectNode) QuickResource.tableOf( PATH ).body().get( "settings" ) ).put( "title", "changed" );
    assertEquals( "Grouped", QuickResource.tableOf( PATH ).body().at( "/settings/title" ).asText() );
    assertFalse( QuickResource.tableOf( PATH ).body().toString().contains( "SALES" ) );
    // a saved change is a new version: parsed again
    version = "8";
    assertEquals( 200, QuickResource.tableOf( PATH ).status() );
    assertEquals( 2, reads.get() );
  }

  /** Security: the access check runs on every call, also when the settings are cached. */
  @Test
  void aCachedReportStillNeedsReadAccess() {
    assertEquals( 200, QuickResource.tableOf( PATH ).status() );
    granted = EnumSet.noneOf( RepositoryFilePermission.class );
    Answer a = QuickResource.tableOf( PATH );
    assertEquals( 403, a.status() );
    assertFalse( a.body().has( "settings" ) );
    assertThrows( SecurityException.class, () -> QuickResource.readableSettings( PATH ) );
    QuickBase.enabled = () -> false;
    granted = EnumSet.of( RepositoryFilePermission.READ );
    assertEquals( 404, QuickResource.tableOf( PATH ).status() );
  }

  /** CWBA-708: a reader whose parse slots are busy waits for one, instead of a 429 at once. */
  @Test
  void aReaderWaitsForAParseSlot() throws Exception {
    java.time.Duration wait = QuickResource.readWait;
    java.util.concurrent.Semaphore one = OpenLimit.acquire( DesignerResource.currentUser() );
    java.util.concurrent.Semaphore two = OpenLimit.acquire( DesignerResource.currentUser() );
    try {
      QuickResource.readWait = java.time.Duration.ofMillis( 50 );
      assertEquals( 429, QuickResource.tableOf( PATH ).status(), "no slot comes free in time" );
      QuickResource.readWait = java.time.Duration.ofSeconds( 10 );
      Thread freer = new Thread( () -> {
        try {
          Thread.sleep( 200 );
        } catch ( InterruptedException e ) {
          Thread.currentThread().interrupt();
        }
        OpenLimit.release( one );
      } );
      freer.start();
      assertEquals( 200, QuickResource.tableOf( PATH ).status() );
      freer.join();
      // cached now: no slot needed at all, though one is still taken
      assertEquals( 200, QuickResource.tableOf( PATH ).status() );
      assertEquals( 1, reads.get() );
    } finally {
      QuickResource.readWait = wait;
      OpenLimit.release( two );
    }
  }

  @Test
  void aReaderGetsTheSettingsWithoutTheQueryText() {
    Answer a = QuickResource.tableOf( PATH );
    assertEquals( 200, a.status(), a.body().toString() );
    assertEquals( "Grouped", a.body().at( "/settings/title" ).asText() );
    assertEquals( "DB", a.body().at( "/settings/source/name" ).asText() );
    // security: no query text and no connection details go to the browser
    assertTrue( a.body().at( "/settings/source/query" ).asText( "" ).isEmpty(), a.body().toString() );
    assertFalse( a.body().toString().contains( "SALES" ), a.body().toString() );
    assertFalse( a.body().toString().toLowerCase().contains( "jdbc" ), a.body().toString() );
    // CWBA-903: the editor's own settings call answers a reader too, read-only and without the query text
    Answer editor = QuickResource.settingsOf( PATH );
    assertEquals( 200, editor.status(), editor.body().toString() );
    assertFalse( editor.body().path( "mayChange" ).asBoolean( true ) );
    assertTrue( editor.body().at( "/settings/source/query" ).asText( "" ).isEmpty(), editor.body().toString() );
    assertFalse( editor.body().toString().contains( "SALES" ), editor.body().toString() );
    assertFalse( editor.body().toString().toLowerCase().contains( "jdbc" ), editor.body().toString() );
  }

  /** Security: without read access, or with the setting off, nothing of the report comes back. */
  @Test
  void notWithoutReadAccessNorWithTheSettingOff() {
    granted = EnumSet.noneOf( RepositoryFilePermission.class );
    Answer a = QuickResource.tableOf( PATH );
    assertEquals( 403, a.status() );
    assertTrue( !a.body().has( "settings" ) );
    assertThrows( SecurityException.class, () -> QuickResource.readableSettings( PATH ) );
    granted = EnumSet.of( RepositoryFilePermission.READ );
    assertEquals( 400, QuickResource.tableOf( "/public/Sales.xtable" ).status() );
    QuickBase.enabled = () -> false;
    assertEquals( 404, QuickResource.tableOf( PATH ).status() );
    assertThrows( Json.BadRequest.class, () -> QuickResource.readableSettings( PATH ) );
  }

  /** The bean Studio Dashboards' PDFs read a .prpt widget through: the same access rules. */
  @Test
  void theDashboardBeanReadsWithTheSameRules() {
    QuickTableProvider bean = new QuickTableProvider();
    JsonNode s = Json.parse( bean.apply( "{\"path\":\"" + PATH + "\"}" ) );
    assertEquals( "Grouped", s.path( "title" ).asText() );
    // the dashboard runs it as a saved report, which needs its exec; a .prpt keeps none, so it is worked out
    assertEquals( QuickExec.of( s ), s.path( "exec" ) );
    assertTrue( s.at( "/exec/query" ).isObject(), s.toString() );
    assertFalse( QuickResource.tableOf( PATH ).body().path( "settings" ).has( "exec" ) );
    granted = EnumSet.noneOf( RepositoryFilePermission.class );
    assertThrows( SecurityException.class, () -> bean.apply( "{\"path\":\"" + PATH + "\"}" ) );
    assertThrows( IllegalArgumentException.class, () -> bean.apply( "{}" ) );
  }

  /** A viewer runs the query saved in the .prpt, never one in the request. */
  @Test
  void aViewerRunsTheQuerySavedInTheReport() {
    JsonNode asked = Json.MAPPER.createObjectNode().put( "type", "sql" ).put( "name", "DB" ).put( "query", "SELECT * FROM SECRETS" );
    JsonNode run = SourcesResource.sourceFor( asked, PATH, false );
    assertEquals( QUERY, run.path( "query" ).asText() );
    granted = EnumSet.noneOf( RepositoryFilePermission.class );
    assertThrows( SecurityException.class, () -> SourcesResource.sourceFor( asked, PATH, false ) );
  }
}
