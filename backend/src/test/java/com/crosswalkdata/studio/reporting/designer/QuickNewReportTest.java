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
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import com.crosswalkdata.studio.reporting.prd.QuickAgain;
import com.crosswalkdata.studio.reporting.prd.QuickReports;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-383, New › Report: a Quick report saved as a .prpt from its settings alone, made the way a Quick change is. */
class QuickNewReportTest {
  private static final String PATH = "/home/suzy/New sales.prpt";

  private final Supplier<IUnifiedRepository> repository = QuickResource.repository;
  private final Supplier<Boolean> enabled = QuickBase.enabled;
  private final Supplier<Boolean> quickWrite = QuickBase.mayWriteQueries;
  private final QuickBase.Maker maker = QuickBase.maker;
  private byte[] written;
  private boolean mayCreate = true;

  @BeforeEach
  void hooks() throws Exception {
    QuickReports.boot();
    written = null;
    IUnifiedRepository repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          if ( "/home/suzy".equals( a[ 0 ] ) ) {
            return new RepositoryFile.Builder( "f", "suzy" ).path( "/home/suzy" ).folder( true ).build();
          }
          return PATH.equals( a[ 0 ] ) && written != null ? new RepositoryFile.Builder( "1", "New sales.prpt" ).path( PATH ).build() : null;
        case "getReservedChars":
          return List.of( '/' );
        case "createFile":
          if ( !mayCreate ) {
            throw new org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException( "no" );
          }
          written = ( (SimpleRepositoryFileData) a[ 2 ] ).getInputStream().readAllBytes();
          return new RepositoryFile.Builder( "1", "New sales.prpt" ).path( PATH ).build();
        default:
          throw new AssertionError( "creating a report called " + m.getName() );
      }
    } );
    QuickResource.repository = () -> repo;
    QuickBase.enabled = () -> true;
    QuickBase.mayWriteQueries = () -> true;
    QuickBase.maker = QuickAgain::make;
    QuickBase.clear();
  }

  @AfterEach
  void restore() {
    QuickResource.repository = repository;
    QuickBase.enabled = enabled;
    QuickBase.mayWriteQueries = quickWrite;
    QuickBase.maker = maker;
    QuickBase.clear();
  }

  private static ObjectNode settings() {
    return QuickReports.ALL.get( "grouped" ).deepCopy();
  }

  private static String request( JsonNode settings ) {
    ObjectNode req = Json.MAPPER.createObjectNode().put( "path", PATH );
    req.set( "settings", settings );
    return req.toString();
  }

  @Test
  void aNewQuickReportOpensInQuickAndInDesigner() throws Exception {
    Answer a = QuickResource.created( request( settings() ) );
    assertEquals( 200, a.status(), a.body().toString() );
    assertEquals( PATH, a.body().path( "path" ).asText() );
    MasterReport report = DocumentIO.parse( written );
    // Quick: its settings, and nothing edited by hand
    assertNotNull( QuickSettings.open( report ).settings );
    ObjectNode mode = QuickSettings.mode( report );
    assertEquals( "quick", mode.path( "mode" ).asText(), mode.toString() );
    assertTrue( mode.path( "hasSettings" ).asBoolean(), mode.toString() );
    assertEquals( settings().get( "columns" ), QuickSettings.full( report, QuickSettings.open( report ).settings ).get( "columns" ) );
    // Designer: the document it opens
    assertTrue( DocumentReader.read( report, Locale.US ).at( "/report/children" ).size() > 0 );
    // the same report a Quick change makes from these settings
    assertArrayEquals( QuickBase.fresh( settings() ), written );
  }

  @Test
  void withoutCreateContentNothingIsWritten() throws Exception {
    // CWBA-783: refused with a plain 403 before the repository is asked
    java.util.function.BooleanSupplier was = DesignerResource.mayCreate;
    DesignerResource.mayCreate = () -> false;
    try {
      Answer a = QuickResource.created( request( settings() ) );
      assertEquals( 403, a.status() );
      assertEquals( DesignerResource.NEEDS_CREATE, a.body().path( "error" ).asText() );
      assertNull( written );
    } finally {
      DesignerResource.mayCreate = was;
    }
  }

  @Test
  void contractFourHoldsOnTheNewReport() throws Exception {
    assertEquals( 200, QuickResource.created( request( settings() ) ).status() );
    ObjectNode change = settings();
    change.put( "title", "Another" );
    ObjectNode req = Json.MAPPER.createObjectNode().put( "path", PATH );
    req.set( "document", DocumentSaveTest.doc( written ) );
    req.set( "settings", settings() );
    ObjectNode first = QuickBase.change( written, req, change, Locale.US );
    // the first Quick change gives the ids that stay, and the state it was sent
    assertTrue( first.has( "before" ), first.fieldNames().toString() );
    assertEquals( "quick", first.at( "/quick/mode" ).asText() );
    assertEquals( "Another", first.at( "/settings/title" ).asText() );
    assertTrue( first.at( "/document/report/children/0/id" ).asText().contains( ":" ), "lasting ids" );
    // and unchanged settings (the step before a first change of the data) answer the state sent
    ObjectNode same = QuickBase.change( written, req, settings(), Locale.US );
    assertEquals( settings(), same.at( "/before/settings" ) );
  }

  /** New › Report › Quick report: without a field there is no report to make; the chooser asks for the first fields. */
  @Test
  void aReportWithoutFieldsIsRefused() throws Exception {
    ObjectNode empty = (ObjectNode) Json.parse( "{\"version\":1,\"kind\":\"report\",\"title\":\"Claims\",\"domain\":\"claims.xmi\",\"model\":\"BV\","
      + "\"modelName\":\"Claims\",\"columns\":[],\"groups\":[],\"filters\":[],\"options\":{\"distinct\":true,\"rowLimit\":1000,"
      + "\"pageSize\":50,\"template\":\"clean\",\"showGrandTotal\":true,\"showRowNumbers\":false},\"exec\":{\"query\":{\"columns\":[]}}}" );
    for ( QuickBase.Maker m : new QuickBase.Maker[] { maker } ) {
      written = null;
      QuickBase.maker = m;
      QuickBase.clear();
      Answer a = QuickResource.created( request( empty ) );
      assertEquals( 400, a.status(), a.body().toString() );
      assertEquals( null, written, "nothing is created" );
    }
  }

  @Test
  void whatCantBeCreatedIsRefused() {
    assertEquals( 400, QuickResource.created( "{" ).status() );
    assertEquals( 400, QuickResource.created( "{\"path\":\"" + PATH + "\"}" ).status() );
    ObjectNode noExec = settings();
    noExec.remove( "exec" );
    assertEquals( 400, QuickResource.created( request( noExec ) ).status(), "settings without exec" );
    ObjectNode query = settings();
    query.putObject( "source" ).put( "type", "sql" ).put( "name", "DB" ).put( "query", "SELECT 1" );
    QuickBase.mayWriteQueries = () -> false;
    assertEquals( 403, QuickResource.created( request( query ) ).status(), "a query needs Write Report Queries" );
    QuickBase.mayWriteQueries = () -> true;
    mayCreate = false;
    assertEquals( 403, QuickResource.created( request( settings() ) ).status() );
    mayCreate = true;
    assertEquals( 200, QuickResource.created( request( settings() ) ).status() );
    assertEquals( 409, QuickResource.created( request( settings() ) ).status(), "a file is already there" );
    QuickBase.enabled = () -> false;
    assertEquals( 404, QuickResource.created( request( settings() ) ).status() );
  }
}
