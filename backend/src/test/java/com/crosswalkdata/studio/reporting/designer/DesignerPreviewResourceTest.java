/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.1 (CWBA-259): the preview endpoint reads the repository as the caller, never writes, and gives nothing away. */
class DesignerPreviewResourceTest {
  static final String PATH = "/public/Sales.prpt";
  static final Supplier<IUnifiedRepository> REPOSITORY = DesignerPreviewResource.repository;
  final List<String> called = new ArrayList<>();
  byte[] stored;
  boolean mayWrite;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void repository() throws Exception {
    mayWrite = true;
    stored = DocumentWriter.write( ReportPreviewTest.report( 3 ) );
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.admin = () -> false;
    ConnectionRules.mayWriteQueries = () -> true;
    IUnifiedRepository repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      called.add( m.getName() );
      switch ( m.getName() ) {
        case "getFile":
          return PATH.equals( a[ 0 ] ) ? new RepositoryFile.Builder( "1", "Sales.prpt" ).path( PATH ).versionId( "7" ).fileSize( stored.length ).build() : null;
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( stored ), "UTF-8", "application/zip" );
        case "hasAccess":
          return mayWrite;
        default:
          throw new AssertionError( "the preview called " + m.getName() );
      }
    } );
    DesignerPreviewResource.repository = () -> repo;
  }

  @AfterEach
  void reset() {
    DesignerPreviewResource.repository = REPOSITORY;
    assertEquals( 0, PreviewRun.running() );
  }

  ObjectNode request( boolean edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    if ( edit ) {
      ObjectNode label = DocumentSaveTest.find( doc.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
      ( (ObjectNode) label.get( "attributes" ).get( DocumentSaveTest.CORE ) ).put( "value", "Edited, not saved" );
    }
    ObjectNode req = Json.MAPPER.createObjectNode().put( "path", PATH ).put( "fileVersion", "7" ).put( "view", "main-1" ).put( "seq", 1 );
    req.set( "document", doc );
    return req;
  }

  static Set<String> temporary() {
    String[] names = new File( System.getProperty( "java.io.tmpdir" ) ).list( ( d, n ) -> n.startsWith( "studio-" ) );
    return new TreeSet<>( Arrays.asList( names == null ? new String[ 0 ] : names ) );
  }

  @Test
  void previewsWithoutWritingAnything() throws Exception {
    Set<String> before = temporary();
    Answer a = DesignerPreviewResource.answer( request( true ).toString() );
    assertEquals( 200, a.status(), a.body().toString() );
    assertTrue( a.body().get( "html" ).asText().contains( "Edited, not saved" ) );
    assertEquals( List.of( "getFile", "getDataForRead", "hasAccess" ), called, "the repository is only read" );
    assertEquals( before, temporary(), "no temporary files" );
  }

  /** A save by someone who can't write the file is refused, so running their edits is too; the stored report still shows. */
  @Test
  void editsNeedWriteAccess() throws Exception {
    mayWrite = false;
    Answer edited = DesignerPreviewResource.answer( request( true ).toString() );
    assertEquals( 403, edited.status(), edited.body().toString() );
    Answer same = DesignerPreviewResource.answer( request( false ).toString() );
    assertEquals( 200, same.status(), same.body().toString() );
    assertTrue( same.body().get( "html" ).asText().contains( "Stored title" ) );
  }

  @Test
  void refusesBadRequestsAndAChangedFile() throws Exception {
    assertEquals( 409, DesignerPreviewResource.answer( request( true ).put( "fileVersion", "6" ).toString() ).status() );
    assertEquals( 404, DesignerPreviewResource.answer( request( true ).put( "path", "/public/Other.prpt" ).toString() ).status() );
    assertEquals( 400, DesignerPreviewResource.answer( request( true ).put( "path", "/public/Sales.txt" ).toString() ).status() );
    assertEquals( 400, DesignerPreviewResource.answer( request( true ).put( "view", "" ).toString() ).status() );
    assertEquals( 400, DesignerPreviewResource.answer( request( true ).without( List.of( "document" ) ).toString() ).status() );
    assertEquals( 400, DesignerPreviewResource.answer( "not json" ).status() );
    assertEquals( 413, DesignerPreviewResource.answer( " ".repeat( DesignerResource.MAX_SAVE_CHARS + 1 ) ).status() );
    ObjectNode refused = request( true );
    ( (ObjectNode) refused.get( "document" ) ).put( "version", 99 );
    assertEquals( 400, DesignerPreviewResource.answer( refused.toString() ).status() );
  }

  /** A failing query: an id for the author; the connection, its password and the SQL stay on the server. */
  @Test
  void failuresDontLeak() throws Exception {
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
    ConnectionRules.admin = () -> true;
    DriverConnectionProvider c = new DriverConnectionProvider();
    c.setDriver( "org.hsqldb.jdbc.JDBCDriver" );
    c.setUrl( "jdbc:hsqldb:mem:rd71leak" );
    c.setProperty( "user", "SA" );
    c.setProperty( "password", "" );
    SQLReportDataFactory sql = new SQLReportDataFactory( c );
    sql.setQuery( "q", "SELECT SALARY AS NAME FROM SECRET_TABLE", null, null );
    MasterReport r = ReportPreviewTest.report( 1 );
    r.setDataFactory( sql );
    stored = DocumentWriter.write( r );
    Answer a = DesignerPreviewResource.answer( request( true ).toString() );
    assertEquals( 422, a.status(), a.body().toString() );
    String message = a.body().get( "error" ).asText();
    assertTrue( message.matches( "A query of the report couldn't be run \\(error [0-9a-f]{8}\\)" ), message );
    // a file that isn't a report
    stored = "not a report".getBytes();
    ObjectNode req = request( Json.MAPPER.createObjectNode() );
    Answer broken = DesignerPreviewResource.answer( req.toString() );
    assertEquals( 500, broken.status() );
    assertTrue( broken.body().get( "error" ).asText().matches( "The report couldn't be previewed \\(error [0-9a-f]{8}\\)" ), broken.body().toString() );
  }

  static ObjectNode request( ObjectNode document ) {
    ObjectNode req = Json.MAPPER.createObjectNode().put( "path", PATH ).put( "fileVersion", "7" ).put( "view", "main-1" );
    req.set( "document", document );
    return req;
  }
}
