/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-14.5 (CWBA-385): Quick reports converted for good, with their permissions, once, and never over someone's file. */
class QuickMigrationTest {
  static final String SALES = "/home/suzy/Sales.xtable";
  static final String QUICK = "{\"kind\":\"report\",\"columns\":[],\"exec\":{\"query\":{}}}";

  /** path → content (null for a folder) */
  final Map<String, String> files = new LinkedHashMap<>();
  final Map<String, Map<String, Serializable>> meta = new HashMap<>();
  final Map<String, RepositoryFileAcl> acls = new HashMap<>();
  final List<String> written = new ArrayList<>();
  final List<String> trashed = new ArrayList<>();
  /** what hasAccess answers, per path; missing = everything */
  final Map<String, EnumSet<RepositoryFilePermission>> access = new HashMap<>();
  boolean admin = true;
  boolean quickInPrpt = true;
  int conversions;
  IUnifiedRepository repo;
  QuickReportResource resource;

  static RepositoryFileAcl acl( String owner ) {
    return new RepositoryFileAcl.Builder( "acl-of-" + owner, new RepositoryFileSid( owner ) ).entriesInheriting( false )
      .ace( new RepositoryFileSid( "Report Viewers", RepositoryFileSid.Type.ROLE ), RepositoryFilePermission.READ ).build();
  }

  RepositoryFile file( String path ) {
    return new RepositoryFile.Builder( path, path.replaceAll( ".*/", "" ) ).path( path ).folder( files.get( path ) == null ).title( "Sales" ).build();
  }

  @BeforeEach
  void repository() {
    files.put( "/home", null );
    files.put( "/home/suzy", null );
    files.put( SALES, QUICK );
    acls.put( SALES, acl( "suzy" ) );
    repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
        case "getFileById":
          return files.containsKey( a[ 0 ].toString() ) ? file( a[ 0 ].toString() ) : null;
        case "getChildren":
          String folder = a[ 0 ].toString();
          List<RepositoryFile> out = new ArrayList<>();
          files.keySet().stream().filter( k -> k.startsWith( folder + "/" ) && k.indexOf( '/', folder.length() + 1 ) < 0 ).forEach( k -> out.add( file( k ) ) );
          return out;
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( files.get( a[ 0 ].toString() ).getBytes( StandardCharsets.UTF_8 ) ), "UTF-8", "application/json" );
        case "getFileMetadata":
          return meta.getOrDefault( a[ 0 ].toString(), Map.of() );
        case "setFileMetadata":
          @SuppressWarnings( "unchecked" ) Map<String, Serializable> m2 = (Map<String, Serializable>) a[ 1 ];
          meta.put( a[ 0 ].toString(), new HashMap<>( m2 ) );
          return null;
        case "getAcl":
          return acls.get( a[ 0 ].toString() );
        case "hasAccess":
          @SuppressWarnings( "unchecked" ) EnumSet<RepositoryFilePermission> wanted = (EnumSet<RepositoryFilePermission>) a[ 1 ];
          return access.getOrDefault( a[ 0 ].toString(), EnumSet.allOf( RepositoryFilePermission.class ) ).containsAll( wanted );
        case "createFile":
          RepositoryFile f = (RepositoryFile) a[ 1 ];
          String path = a[ 0 ] + "/" + f.getName();
          assertFalse( files.containsKey( path ), "never over an existing file" );
          files.put( path, new String( ( (SimpleRepositoryFileData) a[ 2 ] ).getInputStream().readAllBytes(), StandardCharsets.UTF_8 ) );
          acls.put( path, (RepositoryFileAcl) a[ 3 ] );
          written.add( path );
          return file( path );
        case "deleteFile":
          assertEquals( false, a[ 1 ], "to the trash, never for good" );
          files.remove( a[ 0 ].toString() );
          trashed.add( a[ 0 ].toString() );
          return null;
        default:
          throw new AssertionError( "the migration called " + m.getName() );
      }
    } );
    resource = new QuickReportResource( file -> {
      conversions++;
      if ( !file.has( "exec" ) ) {
        throw new Json.BadRequest( "This report has no saved query yet. Open it in Analytics Studio and save it once." );
      }
      return ( "prpt of " + file.toString() ).getBytes( StandardCharsets.UTF_8 );
    }, () -> repo, () -> admin, () -> quickInPrpt );
  }

  JsonNode convert( String path ) {
    Answer a = resource.migrateOne( Json.MAPPER.createObjectNode().put( "path", path ).toString() );
    assertEquals( 200, a.status(), a.body().toString() );
    return a.body();
  }

  Answer bulk( String folder, boolean dryRun ) {
    return resource.migrate( Json.MAPPER.createObjectNode().put( "folder", folder ).put( "dryRun", dryRun ).toString() );
  }

  @Test
  void aQuickReportGetsAPrptWithItsPermissionsAndIsLeftAsItIs() {
    JsonNode r = convert( SALES );
    assertEquals( "converted", r.get( "outcome" ).asText(), r.toString() );
    assertEquals( "/home/suzy/Sales.prpt", r.get( "target" ).asText() );
    assertEquals( List.of( "/home/suzy/Sales.prpt" ), written );
    assertEquals( "prpt of " + QUICK, files.get( "/home/suzy/Sales.prpt" ) );
    assertEquals( QUICK, files.get( SALES ), "the Quick report is the backup" );
    // the same owner and entries, as a new ACL
    RepositoryFileAcl copied = acls.get( "/home/suzy/Sales.prpt" );
    assertNull( copied.getId() );
    assertEquals( acl( "suzy" ).getOwner(), copied.getOwner() );
    assertEquals( acl( "suzy" ).getAces(), copied.getAces() );
    assertFalse( copied.isEntriesInheriting() );
    // linked both ways
    assertEquals( "/home/suzy/Sales.prpt", meta.get( SALES ).get( QuickMigration.CONVERTED_TO ) );
    assertEquals( SALES, meta.get( "/home/suzy/Sales.prpt" ).get( QuickMigration.CONVERTED_FROM ) );
    assertEquals( QuickMigration.checksum( QUICK.getBytes( StandardCharsets.UTF_8 ) ), meta.get( "/home/suzy/Sales.prpt" ).get( QuickMigration.SOURCE_CHECKSUM ) );
    assertEquals( "/home/suzy/Sales.prpt", new QuickMigration( repo, f -> null, () -> true ).target( SALES ) );
  }

  @Test
  void aSecondRunChangesNothing() {
    convert( SALES );
    assertEquals( "already", convert( SALES ).get( "outcome" ).asText() );
    assertEquals( 1, written.size() );
    assertEquals( 1, conversions );
    // a changed Quick report doesn't overwrite a .prpt that may hold Designer work
    files.put( SALES, "{\"kind\":\"report\",\"columns\":[],\"title\":\"new\"}" );
    assertEquals( "changed_since", convert( SALES ).get( "outcome" ).asText() );
    assertEquals( 1, written.size() );
    // a lost link back is mended, nothing else
    meta.get( SALES ).remove( QuickMigration.CONVERTED_TO );
    files.put( SALES, QUICK );
    assertEquals( "already", convert( SALES ).get( "outcome" ).asText() );
    assertEquals( "/home/suzy/Sales.prpt", meta.get( SALES ).get( QuickMigration.CONVERTED_TO ) );
    assertEquals( 1, written.size() );
  }

  @Test
  void someoneElsesPrptIsNeverTouched() {
    files.put( "/home/suzy/Sales.prpt", "Designer work" );
    JsonNode r = convert( SALES );
    assertEquals( "target_taken", r.get( "outcome" ).asText() );
    assertEquals( "Designer work", files.get( "/home/suzy/Sales.prpt" ) );
    assertEquals( List.of(), written );
    // a link one way only doesn't count: a .xtable can't be made to point at any file
    meta.put( SALES, new HashMap<>( Map.of( QuickMigration.CONVERTED_TO, "/home/suzy/Sales.prpt" ) ) );
    assertNull( new QuickMigration( repo, f -> null, () -> true ).target( SALES ) );
  }

  /** Security: the .prpt gets the original's permissions only from someone who may manage them, and nothing is written otherwise. */
  @Test
  void withoutTheRightToManagePermissionsNothingIsWritten() {
    access.put( SALES, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) );
    JsonNode r = convert( SALES );
    assertEquals( "not_allowed", r.get( "outcome" ).asText() );
    assertTrue( r.get( "message" ).asText().contains( "permissions" ) );
    assertEquals( List.of(), written );
    assertEquals( 0, conversions );
    assertFalse( meta.containsKey( SALES ) );
    // nor without writing to the folder
    access.put( SALES, EnumSet.allOf( RepositoryFilePermission.class ) );
    access.put( "/home/suzy", EnumSet.of( RepositoryFilePermission.READ ) );
    assertEquals( "not_allowed", convert( SALES ).get( "outcome" ).asText() );
    assertEquals( List.of(), written );
    // nor when its permissions can't be read
    access.remove( "/home/suzy" );
    acls.remove( SALES );
    assertEquals( "not_allowed", convert( SALES ).get( "outcome" ).asText() );
    assertEquals( List.of(), written );
  }

  @Test
  void notWithoutTheQuickSettings() {
    quickInPrpt = false;
    JsonNode r = convert( SALES );
    assertEquals( "not_allowed", r.get( "outcome" ).asText() );
    assertTrue( r.get( "message" ).asText().contains( QuickSettings.ENABLED ) );
    assertEquals( List.of(), written );
  }

  Answer originals( String confirm ) {
    com.fasterxml.jackson.databind.node.ObjectNode req = Json.MAPPER.createObjectNode().put( "folder", "/home" );
    if ( confirm != null ) {
      req.put( "confirm", confirm );
    }
    return resource.originals( req.toString() );
  }

  /** "Remove originals": what goes and what still names it first; then, with that list's confirmation, to the trash. */
  @Test
  void removingOriginalsListsThemFirstAndMovesThemToTheTrash() {
    files.put( "/home/suzy/Costs.xtable", QUICK );
    acls.put( "/home/suzy/Costs.xtable", acl( "suzy" ) );
    files.put( "/home/suzy/Draft.xtable", QUICK ); // never converted
    convert( SALES );
    convert( "/home/suzy/Costs.xtable" );
    files.put( "/home/suzy/Costs.xtable", "{\"kind\":\"report\",\"title\":\"changed\"}" );
    resource.schedules = () -> Map.of( SALES, List.of( "Weekly sales (suzy)" ) );

    admin = false;
    assertEquals( 403, originals( null ).status() );
    admin = true;

    Answer list = originals( null );
    assertEquals( 200, list.status(), list.body().toString() );
    assertEquals( 1, list.body().get( "remove" ).size(), list.body().toString() );
    assertEquals( SALES, list.body().at( "/remove/0/path" ).asText() );
    assertEquals( "/home/suzy/Sales.prpt", list.body().at( "/remove/0/target" ).asText() );
    assertEquals( "Weekly sales (suzy)", list.body().at( "/remove/0/schedules/0" ).asText() );
    assertEquals( 2, list.body().get( "kept" ).size() );
    assertEquals( List.of(), trashed );

    // a confirmation for another list does nothing
    Answer stale = originals( "not the list" );
    assertEquals( 0, stale.body().get( "removed" ).asInt() );
    assertTrue( stale.body().get( "message" ).asText().contains( "changed" ) );
    assertEquals( List.of(), trashed );

    Answer done = originals( list.body().get( "confirm" ).asText() );
    assertEquals( 1, done.body().get( "removed" ).asInt(), done.body().toString() );
    assertEquals( List.of( SALES ), trashed );
    assertTrue( files.containsKey( "/home/suzy/Sales.prpt" ) );
    // links to the Quick report still lead to its report
    assertEquals( "/home/suzy/Sales.prpt", new QuickMigration( repo, f -> null, () -> true ).target( SALES ) );
    assertNull( new QuickMigration( repo, f -> null, () -> true ).target( "/home/suzy/Gone.xtable" ) );
  }

  /** Without the schedules nobody could be told what stops: nothing is removed. */
  @Test
  void nothingIsRemovedWhenTheSchedulesCantBeRead() {
    convert( SALES );
    resource.schedules = () -> {
      throw new IllegalStateException( "no scheduler" );
    };
    assertEquals( 500, originals( "anything" ).status() );
    assertEquals( List.of(), trashed );
  }

  /** CWBA-385 decision: a Quick report edited after it was converted opens and runs as itself, so the edit is never ignored. */
  @Test
  void anEditAfterConversionStopsTheRedirect() {
    convert( SALES );
    QuickMigration m = new QuickMigration( repo, f -> null, () -> false );
    assertEquals( new QuickMigration.Link( "/home/suzy/Sales.prpt", null ), m.link( SALES ) );
    assertEquals( "/home/suzy/Sales.prpt", m.target( SALES ) );
    files.put( SALES, QUICK.replace( "\"columns\":[]", "\"columns\":[\"Region\"]" ) );
    assertEquals( new QuickMigration.Link( null, "/home/suzy/Sales.prpt" ), m.link( SALES ) );
    assertNull( m.target( SALES ) );
    // no recorded checksum: fails closed
    files.put( SALES, QUICK );
    meta.get( "/home/suzy/Sales.prpt" ).remove( QuickMigration.SOURCE_CHECKSUM );
    assertNull( m.target( SALES ) );
  }

  @Test
  void aDryRunSaysWhatTheRealRunWouldForAReportWithNoSavedQuery() {
    files.put( SALES, "{\"kind\":\"report\",\"columns\":[]}" );
    Answer dry = bulk( "/home", true );
    assertEquals( 1, dry.body().at( "/counts/not_a_report" ).asInt(), dry.body().toString() );
    assertEquals( 0, dry.body().at( "/counts/converted" ).asInt(), dry.body().toString() );
    Answer run = bulk( "/home", false );
    assertEquals( dry.body().get( "counts" ), run.body().get( "counts" ) );
    assertEquals( List.of(), written );
  }

  @Test
  void theBulkRunIsForAdministratorsAndADryRunWritesNothing() {
    files.put( "/home/suzy/old", null );
    files.put( "/home/suzy/old/Costs.xtable", QUICK );
    acls.put( "/home/suzy/old/Costs.xtable", acl( "suzy" ) );
    files.put( "/home/suzy/notes.xtable", "not json" );
    files.put( "/home/suzy/Other.prpt", "x" );
    admin = false;
    assertEquals( 403, bulk( "/home", false ).status() );
    admin = true;
    assertEquals( 400, bulk( "/home/suzy/Sales.xtable", false ).status() );

    Answer dry = bulk( "/home", true );
    assertEquals( 200, dry.status(), dry.body().toString() );
    assertEquals( 2, dry.body().at( "/counts/converted" ).asInt(), dry.body().toString() );
    assertEquals( 1, dry.body().at( "/counts/not_a_report" ).asInt() );
    assertEquals( List.of(), written );
    assertEquals( 2, conversions, "converted in memory only" );

    Answer run = bulk( "/home", false );
    assertEquals( 2, run.body().at( "/counts/converted" ).asInt(), run.body().toString() );
    assertEquals( List.of( "/home/suzy/Sales.prpt", "/home/suzy/old/Costs.prpt" ), written.stream().sorted().toList() );
    assertFalse( run.body().get( "more" ).asBoolean() );
    assertEquals( 2, bulk( "/home", false ).body().at( "/counts/already" ).asInt() );
    assertEquals( 2, written.size() );
  }
}
