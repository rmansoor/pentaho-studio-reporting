/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-832: a new report is its author's unsaved draft until the first Save, in a hidden folder of their home folder.
 * Cleanup deletes only the caller's exact draft paths; nobody else may open, save or link a draft; drafts aren't saved
 * into; and a Save that fails leaves the draft as it was.
 */
class DraftsTest {
  private static final String SUZY = "suzy";
  private static final String FOLDER = "/home/suzy/.drafts";
  private static final String DRAFT = FOLDER + "/0f8fad5b-d9cb-469f-a165-70867728950e.prpt";
  private static final long NOW = 1_800_000_000_000L;
  private static final long DAY = 24L * 60 * 60 * 1000;

  private static byte[] blank;

  /** A pretend repository: files by path, with what was created, updated and deleted. */
  private final Map<String, RepositoryFile> files = new LinkedHashMap<>();
  private final Map<String, byte[]> data = new LinkedHashMap<>();
  private final List<String> deleted = new ArrayList<>();
  private final List<String> updated = new ArrayList<>();
  private final List<RepositoryFile> created = new ArrayList<>();
  private boolean refuseWrites;
  private IUnifiedRepository repo;
  private final java.util.function.BooleanSupplier mayCreate = DesignerResource.mayCreate;
  private final java.util.function.LongSupplier clock = DesignerResource.clock;

  @BeforeAll
  static void boot() throws Exception {
    PaletteInsertTest.boot();
    blank = BlankReport.create( "New report" );
  }

  @BeforeEach
  void setUp() {
    DesignerResource.clock = () -> NOW;
    folder( "/home/suzy" );
    folder( "/home/suzy/Reports" );
    folder( "/home/bob" );
    repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return files.get( (String) a[ 0 ] );
        case "getReservedChars":
          return List.of( '/', '\\' );
        case "getChildren": {
          String parent = byId( (java.io.Serializable) a[ 0 ] ).getPath();
          List<RepositoryFile> out = new ArrayList<>();
          files.values().forEach( f -> {
            if ( f.getPath().startsWith( parent + "/" ) && f.getPath().indexOf( '/', parent.length() + 1 ) < 0 ) {
              out.add( f );
            }
          } );
          return out;
        }
        case "createFolder": {
          RepositoryFile f = (RepositoryFile) a[ 1 ];
          String path = byId( (java.io.Serializable) a[ 0 ] ).getPath() + "/" + f.getName();
          RepositoryFile made = new RepositoryFile.Builder( f ).id( path ).path( path ).build();
          files.put( path, made );
          created.add( made );
          return made;
        }
        case "createFile": {
          if ( refuseWrites ) {
            throw new UnifiedRepositoryAccessDeniedException( "no" );
          }
          RepositoryFile f = (RepositoryFile) a[ 1 ];
          String path = byId( (java.io.Serializable) a[ 0 ] ).getPath() + "/" + f.getName();
          RepositoryFile made = new RepositoryFile.Builder( f ).id( path ).path( path ).versionId( "1" ).lastModificationDate( new Date( NOW ) ).build();
          files.put( path, made );
          data.put( path, ( (SimpleRepositoryFileData) a[ 2 ] ).getInputStream().readAllBytes() );
          created.add( made );
          return made;
        }
        case "updateFile": {
          if ( refuseWrites ) {
            throw new UnifiedRepositoryAccessDeniedException( "no" );
          }
          RepositoryFile f = (RepositoryFile) a[ 0 ];
          updated.add( f.getPath() );
          data.put( f.getPath(), ( (SimpleRepositoryFileData) a[ 1 ] ).getInputStream().readAllBytes() );
          RepositoryFile made = new RepositoryFile.Builder( f ).versionId( "2" ).build();
          files.put( f.getPath(), made );
          return made;
        }
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( data.get( byId( (java.io.Serializable) a[ 0 ] ).getPath() ) ), "UTF-8", "application/zip" );
        case "deleteFile": {
          assertEquals( true, a[ 1 ], "a draft is deleted for good, not to the trash" );
          String path = byId( (java.io.Serializable) a[ 0 ] ).getPath();
          deleted.add( path );
          files.remove( path );
          return null;
        }
        default:
          throw new AssertionError( "unexpected repository call " + m.getName() );
      }
    } );
  }

  @AfterEach
  void restore() {
    DesignerResource.mayCreate = mayCreate;
    DesignerResource.clock = clock;
  }

  private RepositoryFile byId( java.io.Serializable id ) {
    return files.values().stream().filter( f -> f.getId().equals( id ) ).findFirst().orElseThrow();
  }

  private void folder( String path ) {
    files.put( path, new RepositoryFile.Builder( path.substring( path.lastIndexOf( '/' ) + 1 ) ).id( path ).path( path ).folder( true ).build() );
  }

  private void file( String path, long changed, byte[] bytes ) {
    files.put( path, new RepositoryFile.Builder( path.substring( path.lastIndexOf( '/' ) + 1 ) ).id( path ).path( path ).hidden( true )
      .versionId( "1" ).lastModificationDate( new Date( changed ) ).build() );
    data.put( path, bytes );
  }

  private static String uuid( int i ) {
    return String.format( Locale.ROOT, "%08x-0000-4000-8000-%012x", i, i );
  }

  @Test
  void aDraftPathIsExactlyTheCallersHiddenFolderAndAUuid() {
    assertTrue( DraftStore.isOwnDraft( DRAFT, SUZY ) );
    assertTrue( DraftStore.isDraft( DRAFT ) );
    assertFalse( DraftStore.isOwnDraft( DRAFT, "bob" ) );
    for ( String nearMiss : List.of( FOLDER + "/Sales.prpt", FOLDER + "/0F8FAD5B-D9CB-469F-A165-70867728950E.prpt",
      FOLDER + "/0f8fad5b-d9cb-469f-a165-70867728950e.prpt.bak", FOLDER + "/0f8fad5b-d9cb-469f-a165-70867728950e",
      FOLDER + "/sub/0f8fad5b-d9cb-469f-a165-70867728950e.prpt", "/home/suzy/drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt",
      "/public/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt", "/home/suzy/.drafts/../Reports/0f8fad5b-d9cb-469f-a165-70867728950e.prpt" ) ) {
      assertFalse( DraftStore.isOwnDraft( nearMiss, SUZY ), nearMiss );
    }
    // no report may be put anywhere in a drafts folder
    assertTrue( DraftStore.inDraftsFolder( "/public/.drafts/Sales.prpt" ) );
    assertTrue( DraftStore.inDraftsFolder( "/home/suzy/.DRAFTS/Sales.prpt" ) );
    assertFalse( DraftStore.inDraftsFolder( "/home/suzy/drafts/Sales.prpt" ) );
    // a user name that isn't one path segment has no drafts folder
    assertNull( DraftStore.folder( "a/b" ) );
    assertNull( DraftStore.folder( "" ) );
  }

  @Test
  void aNewReportStartsAsAHiddenDraftInTheAuthorsOwnHomeFolder() {
    Answer a = DesignerResource.createDraft( () -> repo, SUZY, "Claims by region", "Started", BlankReport::create );
    assertEquals( 200, a.status(), String.valueOf( a.body() ) );
    String path = a.body().get( "path" ).asText();
    assertTrue( DraftStore.isOwnDraft( path, SUZY ), path );
    assertTrue( a.body().get( "draft" ).asBoolean() );
    RepositoryFile folder = files.get( FOLDER );
    assertTrue( folder.isFolder() && folder.isHidden(), "the drafts folder is hidden" );
    RepositoryFile draft = files.get( path );
    assertTrue( draft.isHidden(), "the draft is hidden" );
    assertEquals( "Claims by region", draft.getTitle() );
  }

  @Test
  void withoutCreateContentNoDraftIsStarted() {
    DesignerResource.mayCreate = () -> false;
    Answer a = DesignerResource.createDraft( () -> repo, SUZY, "x", "Started", BlankReport::create );
    assertEquals( 403, a.status() );
    assertEquals( DesignerResource.NEEDS_CREATE, a.body().get( "error" ).asText() );
    assertNull( files.get( FOLDER ) );
  }

  @Test
  void cleanupDeletesOnlyTheCallersOldDraftsAndLeavesNearMissesAlone() {
    folder( FOLDER );
    String old = FOLDER + "/" + uuid( 1 ) + ".prpt";
    String fresh = FOLDER + "/" + uuid( 2 ) + ".prpt";
    file( old, NOW - 8 * DAY, blank );
    file( fresh, NOW - DAY, blank );
    List<String> nearMisses = List.of( FOLDER + "/Sales.prpt", FOLDER + "/" + uuid( 0xabc ).toUpperCase( Locale.ROOT ) + ".prpt",
      FOLDER + "/" + uuid( 4 ) + ".prpt.bak", FOLDER + "/" + uuid( 5 ), FOLDER + "/notes.txt" );
    for ( String n : nearMisses ) {
      file( n, NOW - 30 * DAY, blank );
    }
    folder( FOLDER + "/" + uuid( 6 ) + ".prpt" ); // a folder with a draft's name
    // another user's draft, even if listed, isn't the caller's
    file( "/home/bob/.drafts/" + uuid( 7 ) + ".prpt", NOW - 30 * DAY, blank );

    DesignerResource.createDraft( () -> repo, SUZY, "x", "Started", BlankReport::create );
    assertEquals( List.of( old ), deleted );
    assertNotNull( files.get( fresh ) );
    nearMisses.forEach( n -> assertNotNull( files.get( n ), n ) );
  }

  @Test
  void atMostTwentyDraftsStayTheOldestGoFirst() {
    folder( FOLDER );
    for ( int i = 0; i < 25; i++ ) {
      file( FOLDER + "/" + uuid( i ) + ".prpt", NOW - DAY + i * 1000L, blank );
    }
    DesignerResource.createDraft( () -> repo, SUZY, "x", "Started", BlankReport::create );
    // 25 + the new one: the six oldest go, so 20 are left
    List<String> expected = new ArrayList<>();
    for ( int i = 0; i < 6; i++ ) {
      expected.add( FOLDER + "/" + uuid( i ) + ".prpt" );
    }
    assertEquals( expected, deleted );
    assertEquals( 20, files.keySet().stream().filter( p -> DraftStore.isOwnDraft( p, SUZY ) ).count() );
  }

  private ObjectNode saveAs( String target ) throws Exception {
    ObjectNode req = Json.MAPPER.createObjectNode();
    req.put( "path", DRAFT );
    req.put( "target", target );
    req.put( "fileVersion", "1" );
    req.set( "document", DocumentReader.read( DocumentIO.parse( blank ), Locale.US ) );
    return req;
  }

  @Test
  void theFirstSaveWritesTheReportWhereTheAuthorChoseAndDeletesTheDraft() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    Answer a = DesignerResource.saveAs( () -> repo, SUZY, saveAs( "/home/suzy/Reports/Claims.prpt" ) );
    assertEquals( 200, a.status(), String.valueOf( a.body() ) );
    assertEquals( "/home/suzy/Reports/Claims.prpt", a.body().get( "path" ).asText() );
    RepositoryFile saved = files.get( "/home/suzy/Reports/Claims.prpt" );
    assertFalse( saved.isHidden(), "a saved report is an ordinary file" );
    assertEquals( "Claims", saved.getTitle() );
    assertArrayEquals( blank, data.get( "/home/suzy/Reports/Claims.prpt" ), "no edits: the draft's report as it is" );
    assertEquals( List.of( DRAFT ), deleted );
  }

  @Test
  void whenTheSaveFailsTheDraftIsAsItWas() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    refuseWrites = true;
    Answer a = DesignerResource.saveAs( () -> repo, SUZY, saveAs( "/home/suzy/Reports/Claims.prpt" ) );
    assertEquals( 403, a.status() );
    assertTrue( deleted.isEmpty() );
    assertTrue( updated.isEmpty() );
    assertArrayEquals( blank, data.get( DRAFT ) );
    assertNotNull( files.get( DRAFT ) );
  }

  @Test
  void aFileAlreadyThereIsReplacedOnlyWhenAsked() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    file( "/home/suzy/Reports/Claims.prpt", NOW, new byte[] { 1 } );
    assertEquals( 409, DesignerResource.saveAs( () -> repo, SUZY, saveAs( "/home/suzy/Reports/Claims.prpt" ) ).status() );
    assertTrue( deleted.isEmpty() );
    ObjectNode replace = saveAs( "/home/suzy/Reports/Claims.prpt" );
    replace.put( "replace", true );
    assertEquals( 200, DesignerResource.saveAs( () -> repo, SUZY, replace ).status() );
    assertEquals( List.of( "/home/suzy/Reports/Claims.prpt" ), updated );
    assertEquals( List.of( DRAFT ), deleted );
  }

  @Test
  void anotherUserCantSaveOrOpenSomeoneElsesDraft() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    Answer a = DesignerResource.saveAs( () -> repo, "bob", saveAs( "/home/bob/Claims.prpt" ) );
    assertEquals( 404, a.status() );
    assertTrue( created.isEmpty() );
    assertTrue( deleted.isEmpty() );
    assertTrue( DesignerResource.othersDraft( DRAFT, "bob" ) );
    assertFalse( DesignerResource.othersDraft( DRAFT, SUZY ) );
    assertFalse( DesignerResource.othersDraft( "/home/suzy/Reports/Claims.prpt", "bob" ) );
  }

  @Test
  void nothingIsSavedIntoADraftsFolder() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    for ( String target : List.of( FOLDER + "/Mine.prpt", "/home/suzy/.drafts/" + uuid( 9 ) + ".prpt", "/public/.drafts/Sales.prpt" ) ) {
      Answer a = DesignerResource.saveAs( () -> repo, SUZY, saveAs( target ) );
      assertEquals( 400, a.status(), target );
      assertEquals( DraftStore.REFUSED_TARGET, a.body().get( "error" ).asText() );
    }
    Answer made = DesignerResource.createReport( () -> repo, FOLDER + "/Mine.prpt", "Created", BlankReport::create );
    assertEquals( 400, made.status() );
    assertTrue( created.isEmpty() );
  }

  @Test
  void explorersCantSaveADraft() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    DesignerResource.mayCreate = () -> false;
    assertEquals( 403, DesignerResource.saveAs( () -> repo, SUZY, saveAs( "/home/suzy/Reports/Claims.prpt" ) ).status() );
    assertTrue( created.isEmpty() );
  }

  @Test
  void aLinkCantOpenADraft() {
    LinkTargets.readable = p -> true;
    try {
      String why = LinkTargets.formulaReason( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"" + DRAFT + "\" | \"line\"; [PRODUCTLINE]})" );
      assertNotNull( why );
      assertTrue( why.contains( DraftStore.REFUSED_LINK ), why );
      assertNull( LinkTargets.formulaReason( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/suzy/Reports/Claims.prpt\" | \"line\"; [PRODUCTLINE]})" ) );
    } finally {
      LinkTargets.readable = p -> false;
    }
  }

  /** CWBA-785, F3: Files lists a saved report by its title, so the first Save stores one: the name given, without .prpt. */
  @Test
  void theFirstSaveStoresTheNameGivenAsTheTitle() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    assertEquals( 200, DesignerResource.saveAs( () -> repo, SUZY, saveAs( "/home/suzy/Reports/Claims by region.prpt" ) ).status() );
    RepositoryFile made = files.get( "/home/suzy/Reports/Claims by region.prpt" );
    assertEquals( "Claims by region", made.getLocalePropertiesMap().get( RepositoryFile.DEFAULT_LOCALE ).getProperty( RepositoryFile.FILE_TITLE ) );
  }

  @Test
  void aNewReportStoresItsTitle() throws Exception {
    Answer made = DesignerResource.createReport( () -> repo, "/home/suzy/Reports/Sales.prpt", "Created", BlankReport::create );
    assertEquals( 200, made.status() );
    assertEquals( "Sales", files.get( "/home/suzy/Reports/Sales.prpt" ).getLocalePropertiesMap().get( RepositoryFile.DEFAULT_LOCALE ).getProperty( RepositoryFile.FILE_TITLE ) );
  }

  @Test
  void anEditedDraftIsSavedWithItsEdits() throws Exception {
    folder( FOLDER );
    file( DRAFT, NOW, blank );
    ObjectNode req = saveAs( "/home/suzy/Reports/Claims.prpt" );
    ( (ObjectNode) req.get( "document" ).get( "report" ) ).put( "name", "Claims by region" );
    Answer a = DesignerResource.saveAs( () -> repo, SUZY, req );
    assertEquals( 200, a.status(), String.valueOf( a.body() ) );
    byte[] saved = data.get( "/home/suzy/Reports/Claims.prpt" );
    JsonNode reopened = DocumentReader.read( DocumentIO.parse( saved ), Locale.US );
    assertEquals( "Claims by region", reopened.get( "report" ).get( "name" ).asText() );
  }
}
