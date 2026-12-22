package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.reporting.prd.QuickAgain;
import org.pentaho.studio.reporting.prd.QuickReports;
import org.pentaho.studio.reporting.sources.SourcesResource;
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

  @BeforeEach
  void hooks() throws Exception {
    QuickReports.boot();
    ObjectNode file = QuickReports.ALL.get( "grouped" ).deepCopy();
    file.putObject( "source" ).put( "type", "sql" ).put( "name", "DB" ).put( "query", QUERY );
    prpt = QuickAgain.make( file, QUERY );
    IUnifiedRepository repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return PATH.equals( a[ 0 ] ) ? new RepositoryFile.Builder( "1", "Sales.prpt" ).path( PATH ).versionId( "7" ).fileSize( (long) prpt.length ).build() : null;
        case "getDataForRead":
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
  }

  @AfterEach
  void restore() {
    QuickResource.repository = repository;
    QuickBase.enabled = enabled;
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
    // the editor's own settings call still needs the right to save
    assertEquals( 403, QuickResource.settingsOf( PATH ).status() );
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
