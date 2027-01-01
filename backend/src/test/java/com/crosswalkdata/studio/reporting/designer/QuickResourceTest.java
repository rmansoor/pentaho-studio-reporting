/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import com.crosswalkdata.studio.reporting.prd.QuickAgain;
import com.crosswalkdata.studio.reporting.prd.QuickReports;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-384: who may make a Quick change of a report, and when; it never writes the file. */
class QuickResourceTest {
  private static final String PATH = "/home/suzy/Sales.prpt";
  private static byte[] prpt;

  private final Supplier<IUnifiedRepository> repository = QuickResource.repository;
  private final Supplier<Boolean> enabled = QuickBase.enabled;
  private final Supplier<Boolean> quickWrite = QuickBase.mayWriteQueries;
  private final Supplier<Boolean> mayWrite = ConnectionRules.mayWriteQueries;
  private final Supplier<Boolean> admin = ConnectionRules.admin;
  private final QuickBase.Maker maker = QuickBase.maker;
  private boolean mayChange = true;
  private IUnifiedRepository repo;

  @BeforeEach
  void hooks() throws Exception {
    QuickReports.boot();
    prpt = prpt == null ? QuickAgain.make( QuickReports.ALL.get( "grouped" ) ) : prpt;
    repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return PATH.equals( a[ 0 ] ) ? new RepositoryFile.Builder( "1", "Sales.prpt" ).path( PATH ).versionId( "7" ).fileSize( (long) prpt.length ).build() : null;
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( prpt ), "UTF-8", "application/zip" );
        case "hasAccess":
          return mayChange;
        default:
          throw new AssertionError( "a Quick change called " + m.getName() );
      }
    } );
    QuickResource.repository = () -> repo;
    QuickBase.enabled = () -> true;
    QuickBase.mayWriteQueries = () -> true;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> true;
    QuickBase.maker = QuickAgain::make;
    QuickBase.clear();
  }

  @AfterEach
  void restore() {
    QuickResource.repository = repository;
    QuickBase.enabled = enabled;
    QuickBase.mayWriteQueries = quickWrite;
    ConnectionRules.mayWriteQueries = mayWrite;
    ConnectionRules.admin = admin;
    QuickBase.maker = maker;
    QuickBase.clear();
  }

  private static ObjectNode request() throws Exception {
    ObjectNode settings = QuickReports.ALL.get( "grouped" ).deepCopy();
    ObjectNode change = settings.deepCopy();
    change.put( "title", "Another" );
    ObjectNode req = Json.MAPPER.createObjectNode().put( "path", PATH ).put( "fileVersion", "7" );
    req.set( "document", DocumentSaveTest.doc( prpt ) );
    req.set( "settings", settings );
    req.set( "change", change );
    return req;
  }

  @Test
  void theAuthorIsToldWhichSavedHeadingsStayAsTheyAre() {
    // CWBA-518: a report saved before headings followed the reader's language
    java.util.function.BiFunction<String, String, org.pentaho.metadata.model.LogicalModel> models = QuickResource.models;
    try {
      QuickResource.models = ( d, m ) -> com.crosswalkdata.studio.reporting.prd.ModelHeadingsTest.model();
      ObjectNode settings = (ObjectNode) Json.parse( "{\"domain\":\"meridian.xmi\",\"model\":\"MODEL_1\",\"columns\":["
        + "{\"id\":\"a\",\"column\":\"LC_CATEGORY\",\"caption\":\"Laborbereich\"},"
        + "{\"id\":\"c\",\"column\":\"LC_ABNORMAL\",\"caption\":\"Out of range\"}],\"groups\":[]}" );
      ObjectNode out = Json.MAPPER.createObjectNode();
      QuickResource.keptHeadings( settings, out );
      assertEquals( "[{\"part\":\"columns\",\"id\":\"c\",\"column\":\"LC_ABNORMAL\",\"caption\":\"Out of range\"}]", out.path( "keptHeadings" ).toString() );

      // nothing to say once the author has chosen, or when the model can't be read
      ((ObjectNode) settings.at( "/columns/1" )).put( "modelLabel", false );
      out = Json.MAPPER.createObjectNode();
      QuickResource.keptHeadings( settings, out );
      assertFalse( out.has( "keptHeadings" ) );
      QuickResource.models = ( d, m ) -> {
        throw new IllegalStateException( "no access" );
      };
      ((ObjectNode) settings.at( "/columns/1" )).remove( "modelLabel" );
      QuickResource.keptHeadings( settings, out );
      assertFalse( out.has( "keptHeadings" ) );
    } finally {
      QuickResource.models = models;
    }
  }

  /** CWBA-1413: Quick shows a German reader the model's German names, as the report does when it runs. */
  @Test
  void quickShowsHeadingsThatFollowTheModelInTheReadersLanguage() throws Exception {
    java.util.function.BiFunction<String, String, org.pentaho.metadata.model.LogicalModel> models = QuickResource.models;
    java.util.function.Supplier<String> locale = QuickResource.locale;
    byte[] before = prpt;
    try {
      ObjectNode settings = QuickReports.ALL.get( "grouped" ).deepCopy();
      settings.put( "domain", "meridian.xmi" ).put( "model", "MODEL_1" );
      ( (ObjectNode) settings.at( "/columns/0" ) ).put( "column", "LC_CATEGORY" ).put( "caption", "Lab Category" ).put( "modelLabel", true );
      prpt = QuickAgain.make( settings );
      QuickResource.models = ( d, m ) -> com.crosswalkdata.studio.reporting.prd.ModelHeadingsTest.model();
      QuickResource.locale = () -> "de_DE";
      Answer a = QuickResource.settingsOf( PATH );
      assertEquals( 200, a.status(), a.body().toString() );
      assertEquals( "Laborbereich", a.body().at( "/settings/columns/0/caption" ).asText(), a.body().at( "/settings/columns" ).toString() );
      assertTrue( a.body().at( "/settings/columns/0/modelLabel" ).asBoolean() );
      // the author's English, for an English reader; as stored when the model can't be read
      QuickResource.locale = () -> "en_US";
      assertEquals( "Lab Category", QuickResource.settingsOf( PATH ).body().at( "/settings/columns/0/caption" ).asText() );
      QuickResource.locale = () -> "de_DE";
      QuickResource.models = ( d, m ) -> {
        throw new IllegalStateException( "no access" );
      };
      assertEquals( "Lab Category", QuickResource.settingsOf( PATH ).body().at( "/settings/columns/0/caption" ).asText() );
    } finally {
      QuickResource.models = models;
      QuickResource.locale = locale;
      prpt = before;
    }
  }

  @Test
  void theSettingsComeWithTheVersionTheyAreFrom() {
    Answer a = QuickResource.settingsOf( PATH );
    assertEquals( 200, a.status(), a.body().toString() );
    assertEquals( "7", a.body().path( "fileVersion" ).asText() );
    assertEquals( QuickReports.ALL.get( "grouped" ).get( "columns" ), a.body().at( "/settings/columns" ) );
    assertFalse( a.body().get( "settings" ).has( "exec" ) );
    assertTrue( a.body().path( "mayChange" ).asBoolean( false ) );
    assertEquals( 404, QuickResource.settingsOf( "/home/suzy/None.prpt" ).status() );
    assertEquals( 400, QuickResource.settingsOf( "/home/suzy/Sales.xtable" ).status() );
    // no access at all (this fake grants every permission or none)
    mayChange = false;
    assertEquals( 403, QuickResource.settingsOf( PATH ).status() );
  }

  @Test
  void aChangeAnswersTheNewStateAndWritesNothing() throws Exception {
    Answer a = QuickResource.change( request().toString(), true );
    assertEquals( 200, a.status(), a.body().toString() );
    for ( String k : new String[] { "document", "settings", "rebuilt", "quick", "kept", "both", "lost", "before" } ) {
      assertTrue( a.body().has( k ), k );
    }
    assertEquals( "Another", a.body().at( "/settings/title" ).asText() );
    assertEquals( 200, QuickResource.change( request().toString(), false ).status() );
  }

  @Test
  void whatMayNotOrCannotBeChangedIsRefused() throws Exception {
    assertEquals( 409, QuickResource.change( request().put( "fileVersion", "6" ).toString(), true ).status() );
    assertEquals( 409, QuickResource.change( request().put( "fileVersion", "6" ).toString(), false ).status() );
    assertEquals( 404, QuickResource.change( request().put( "path", "/home/suzy/None.prpt" ).toString(), true ).status() );
    assertEquals( 400, QuickResource.change( "{", true ).status() );
    ObjectNode none = request();
    none.remove( "change" );
    assertEquals( 400, QuickResource.change( none.toString(), true ).status() );
    ObjectNode deep = request();
    deep.with( "change" ).set( "x", Json.parse( "[".repeat( 60 ) + "]".repeat( 60 ) ) );
    assertEquals( 400, QuickResource.change( deep.toString(), true ).status() );
    ObjectNode query = request();
    query.with( "change" ).putObject( "source" ).put( "type", "sql" ).put( "name", "DB" ).put( "query", "SELECT 1" );
    QuickBase.mayWriteQueries = () -> false;
    assertEquals( 403, QuickResource.change( query.toString(), true ).status() );
    mayChange = false;
    assertEquals( 403, QuickResource.change( request().toString(), true ).status() );
    assertThrows( SecurityException.class, () -> QuickBase.report( repo, repo.getFile( PATH ), "suzy", request() ), "nor the fields of unsaved settings" );
    QuickBase.enabled = () -> false;
    assertEquals( 404, QuickResource.change( request().toString(), true ).status() );
  }
}
