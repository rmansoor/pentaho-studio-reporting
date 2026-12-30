/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Report templates (RD-12.1, CWBA-271). */
class ReportTemplatesTest {
  private static final String FOLDER = ReportTemplates.DEFAULT_FOLDER;
  /** The fake repository's files: path to bytes (null for a folder). */
  private final Map<String, byte[]> files = new LinkedHashMap<>();
  private boolean mayWrite = true;
  private IUnifiedRepository repo;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void fake() {
    files.clear();
    mayWrite = true;
    repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return file( (String) a[ 0 ] );
        case "getChildren": {
          List<RepositoryFile> out = new ArrayList<>();
          String dir = (String) a[ 0 ];
          for ( String f : files.keySet() ) {
            if ( f.startsWith( dir + "/" ) && f.indexOf( '/', dir.length() + 1 ) < 0 ) {
              out.add( file( f ) );
            }
          }
          return out;
        }
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( files.get( (String) a[ 0 ] ) ), "UTF-8", "application/zip" );
        case "getReservedChars":
          return List.of( '/', '\\', ':' );
        case "createFile":
        case "updateFile": {
          if ( !mayWrite ) {
            throw new org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException( "no" );
          }
          String path = "createFile".equals( m.getName() ) ? a[ 0 ] + "/" + ( (RepositoryFile) a[ 1 ] ).getName() : ( (RepositoryFile) a[ 0 ] ).getPath();
          files.put( path, ( (SimpleRepositoryFileData) a[ "createFile".equals( m.getName() ) ? 2 : 1 ] ).getInputStream().readAllBytes() );
          return file( path );
        }
        default:
          throw new AssertionError( "templates called " + m.getName() );
      }
    } );
  }

  /** A file of the fake repository; ids are paths. */
  private RepositoryFile file( String path ) {
    if ( !files.containsKey( path ) ) {
      return null;
    }
    String name = path.substring( path.lastIndexOf( '/' ) + 1 );
    return new RepositoryFile.Builder( path, name ).path( path ).folder( files.get( path ) == null ).build();
  }

  private static byte[] shippedFromCorpus( String id ) throws Exception {
    return Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "templates/" + id + "_4_left_aligned_grid.prpt" ).toPath() );
  }

  /** The story's acceptance: each of the four templates makes the report Report Designer makes from it. */
  @Test
  void theShippedTemplatesMakeReportsLikeReportDesigner() throws Exception {
    for ( String id : ReportTemplates.SHIPPED ) {
      byte[] template = ReportTemplates.bytes( repo, ReportTemplates.SHIPPED_PREFIX + id );
      assertArrayEquals( shippedFromCorpus( id ), template, id + ": the template as Report Designer ships it" );
      byte[] made = ReportTemplates.create( template, "Sales by line" );
      JsonNode want = DocumentSaveTest.doc( template );
      ObjectNode got = DocumentSaveTest.doc( made );
      assertEquals( "Sales by line", got.at( "/report/name" ).asText(), id );
      // everything but the name is the template's: bands, styles, page, data source, functions, its own files
      ( (ObjectNode) got.get( "report" ) ).set( "name", want.at( "/report/name" ) );
      assertEquals( List.of(), DocumentSaveTest.diff( want, got ), id );
      assertTrue( entries( made ).contains( "translations.properties" ), id + " keeps the template's own files" );
    }
  }

  @Test
  void theListHasTheShippedTemplatesThenTheFoldersReports() throws Exception {
    JsonNode none = ReportTemplates.list( repo );
    assertFalse( none.get( "folderExists" ).asBoolean() );
    assertEquals( List.of( "Cobalt", "Jade", "Maple", "Nickel" ), names( none ) );

    files.put( FOLDER, null );
    files.put( FOLDER + "/Invoice.prpt", shippedFromCorpus( "jade" ) );
    files.put( FOLDER + "/notes.txt", new byte[ 0 ] );
    files.put( FOLDER + "/Old", null );
    JsonNode some = ReportTemplates.list( repo );
    assertTrue( some.get( "folderExists" ).asBoolean() );
    assertEquals( List.of( "Cobalt", "Jade", "Maple", "Nickel", "Invoice" ), names( some ) );
    assertEquals( FOLDER + "/Invoice.prpt", some.get( "templates" ).get( 4 ).get( "id" ).asText() );
    assertNotNull( ReportTemplates.create( ReportTemplates.bytes( repo, FOLDER + "/Invoice.prpt" ), "From the folder" ) );
  }

  private static List<String> entries( byte[] prpt ) throws Exception {
    List<String> out = new ArrayList<>();
    try ( java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream( new ByteArrayInputStream( prpt ) ) ) {
      for ( java.util.zip.ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        out.add( e.getName() );
      }
    }
    return out;
  }

  private static List<String> names( JsonNode list ) {
    List<String> out = new ArrayList<>();
    list.get( "templates" ).forEach( t -> out.add( t.get( "name" ).asText() ) );
    return out;
  }

  @Test
  void onlyShippedTemplatesAndTheFoldersReportsAreTemplates() {
    files.put( FOLDER, null );
    files.put( "/home/suzy/Private.prpt", new byte[] { 1 } );
    for ( String bad : new String[] { "shipped:../../x", "shipped:emerald", "/home/suzy/Private.prpt", FOLDER + "/../home/suzy/Private.prpt",
      FOLDER + "/sub/x.prpt", FOLDER + "/missing.prpt", FOLDER + "/notes.txt" } ) {
      assertThrows( Json.BadRequest.class, () -> ReportTemplates.bytes( repo, bad ), bad );
    }
  }

  @Test
  void aSavedReportIsSavedAsATemplate() throws Exception {
    files.put( "/home/suzy", null );
    files.put( "/home/suzy/Sales.prpt", BlankReport.create( "Sales" ) );
    assertThrows( ReportTemplates.NoFolder.class, () -> ReportTemplates.save( repo, "/home/suzy/Sales.prpt", "Sales look", false ) );

    files.put( FOLDER, null );
    assertEquals( FOLDER + "/Sales look.prpt", ReportTemplates.save( repo, "/home/suzy/Sales.prpt", "Sales look.prpt", false ) );
    assertArrayEquals( files.get( "/home/suzy/Sales.prpt" ), files.get( FOLDER + "/Sales look.prpt" ) );
    assertThrows( ReportTemplates.Exists.class, () -> ReportTemplates.save( repo, "/home/suzy/Sales.prpt", "Sales look", false ) );
    files.put( "/home/suzy/Sales.prpt", BlankReport.create( "Sales 2" ) );
    ReportTemplates.save( repo, "/home/suzy/Sales.prpt", "Sales look", true );
    assertArrayEquals( files.get( "/home/suzy/Sales.prpt" ), files.get( FOLDER + "/Sales look.prpt" ), "replaced when asked to" );
    assertTrue( names( ReportTemplates.list( repo ) ).contains( "Sales look" ) );

    for ( String bad : new String[] { "", " ", "a/b", "..x", "a:b", "x".repeat( 101 ) } ) {
      assertThrows( Json.BadRequest.class, () -> ReportTemplates.save( repo, "/home/suzy/Sales.prpt", bad, false ), bad );
    }
    assertThrows( Json.BadRequest.class, () -> ReportTemplates.save( repo, "/home/suzy/Unsaved.prpt", "X", false ), "a report that isn't saved" );
    mayWrite = false;
    assertThrows( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException.class,
      () -> ReportTemplates.save( repo, "/home/suzy/Sales.prpt", "Mine", false ) );
  }

  @Test
  void theFolderCanBeSetByTheAdministrator() {
    try {
      System.setProperty( ReportTemplates.FOLDER_SETTING, "/public/Shared templates/" );
      assertEquals( "/public/Shared templates", ReportTemplates.folder() );
      System.setProperty( ReportTemplates.FOLDER_SETTING, "relative" );
      assertEquals( FOLDER, ReportTemplates.folder() );
    } finally {
      System.clearProperty( ReportTemplates.FOLDER_SETTING );
    }
    assertEquals( "cobalt", ReportTemplates.SHIPPED.get( 0 ).toLowerCase( Locale.ROOT ) );
  }
}
