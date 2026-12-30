/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.util.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-1295: an approved connection is tied to the connection it was approved for (its repository id), so a connection
 * deleted and made again with the same name, or a renamed one, isn't allowed in reports until an administrator says so.
 */
class SourceRegistryConnectionIdTest {
  @TempDir
  Path dir;
  Supplier<Path> file0;
  Supplier<String[]> legacy0;
  Predicate<String> admin0;
  Supplier<Map<String, String>> connections0;
  /** The server's connections now: name -> repository id ("" for one without an id). */
  final Map<String, String> now = new LinkedHashMap<>();

  @BeforeEach
  void hooks() {
    file0 = SourceRegistry.file;
    legacy0 = SourceRegistry.legacy;
    admin0 = SourceRegistry.administrator;
    connections0 = org.pentaho.studio.common.ApprovedSources.connections;
    SourceRegistry.file = () -> dir.resolve( "studio-reporting-settings/sources.json" );
    SourceRegistry.legacy = () -> null;
    SourceRegistry.administrator = "admin"::equals;
    org.pentaho.studio.common.ApprovedSources.connections = () -> now;
    SourceRegistry.ignoredLegacy = null;
  }

  @AfterEach
  void reset() {
    SourceRegistry.file = file0;
    SourceRegistry.legacy = legacy0;
    SourceRegistry.administrator = admin0;
    org.pentaho.studio.common.ApprovedSources.connections = connections0;
  }

  private static JsonNode list( String sql ) {
    return Json.parse( "{\"sql\":" + sql + ",\"olap\":[{\"name\":\"Cube\",\"label\":\"Cube\"}],\"jdbc\":{\"mode\":\"JNDI_ONLY\"}}" );
  }

  private String stored() throws Exception {
    return Files.readString( SourceRegistry.file.get() );
  }

  @Test
  void aSavedConnectionIsTiedToItsId() throws Exception {
    now.put( "Sales", "id-1" );
    now.put( "HR", "id-2" );
    SourceRegistry r = new SourceRegistry();
    // clients send names only (the console, the Report Designer's dialog)
    r.write( list( "[{\"name\":\"Sales\",\"label\":\"Sales data\"}]" ) );
    assertTrue( r.approved( "sql", "Sales" ) );
    assertFalse( r.approved( "sql", "HR" ) );
    assertTrue( stored().contains( "\"id\":\"id-1\"" ), stored() );
    // an id a client sends is not believed: the server's own is kept
    r.write( list( "[{\"name\":\"Sales\",\"id\":\"id-2\"}]" ) );
    assertTrue( stored().contains( "\"id\":\"id-1\"" ), stored() );
  }

  @Test
  void aConnectionDeletedAndMadeAgainIsNotAllowed() throws Exception {
    now.put( "Sales", "id-1" );
    SourceRegistry r = new SourceRegistry();
    r.write( list( "[{\"name\":\"Sales\"}]" ) );
    now.remove( "Sales" );
    assertFalse( r.approved( "sql", "Sales" ), "deleted" );
    now.put( "Sales", "id-9" );
    assertFalse( r.approved( "sql", "Sales" ), "made again with the same name" );
    assertEquals( "[]", r.read().get( "sql" ).toString(), "not listed either" );
    // the cubes and the JDBC policy are untouched
    assertEquals( "Cube", r.read().get( "olap" ).get( 0 ).get( "name" ).asText() );
    assertEquals( JdbcPolicy.Mode.JNDI_ONLY, r.jdbcPolicy().mode() );
    // an administrator allows it again
    r.write( list( "[{\"name\":\"Sales\"}]" ) );
    assertTrue( r.approved( "sql", "Sales" ) );
  }

  @Test
  void aRenamedConnectionIsNotAllowedUnderEitherName() throws Exception {
    now.put( "Sales", "id-1" );
    SourceRegistry r = new SourceRegistry();
    r.write( list( "[{\"name\":\"Sales\"}]" ) );
    now.remove( "Sales" );
    now.put( "Revenue", "id-1" ); // a rename keeps the id
    assertFalse( r.approved( "sql", "Revenue" ) );
    assertFalse( r.approved( "sql", "Sales" ) );
    now.put( "Sales", "id-5" );
    assertFalse( r.approved( "sql", "Sales" ), "a new connection with the old name" );
  }

  @Test
  void entriesThatNoLongerCountAreDroppedFromTheFile() throws Exception {
    now.put( "Sales", "id-1" );
    now.put( "HR", "id-2" );
    SourceRegistry r = new SourceRegistry();
    r.write( list( "[{\"name\":\"Sales\"},{\"name\":\"HR\"}]" ) );
    now.remove( "Sales" );
    assertFalse( r.approved( "sql", "Sales" ) );
    // the other plugins read names from the file (studio-common): the stale one is gone there too
    assertFalse( stored().contains( "Sales" ), stored() );
    assertTrue( r.approved( "sql", "HR" ) );
  }

  @Test
  void aConnectionWithoutARepositoryIdIsKeptByName() throws Exception {
    now.put( "TomcatOnly", "" );
    SourceRegistry r = new SourceRegistry();
    r.write( list( "[{\"name\":\"TomcatOnly\"}]" ) );
    assertTrue( r.approved( "sql", "TomcatOnly" ) );
    // if a connection with an id takes the name, it isn't the one that was approved
    now.put( "TomcatOnly", "id-3" );
    assertFalse( r.approved( "sql", "TomcatOnly" ) );
  }

  @Test
  void aListFromBeforeIsTiedOnceAndNeverWidened() throws Exception {
    // saved before CWBA-1295: names only; "Old" was deleted before the upgrade
    Files.createDirectories( SourceRegistry.file.get().getParent() );
    Files.writeString( SourceRegistry.file.get(), list( "[{\"name\":\"Sales\"},{\"name\":\"Old\"},{\"name\":\"TomcatOnly\"}]" ).toString() );
    now.put( "Sales", "id-1" );
    now.put( "TomcatOnly", "" );
    SourceRegistry r = new SourceRegistry();
    assertTrue( r.approved( "sql", "Sales" ) );
    assertTrue( r.approved( "sql", "TomcatOnly" ) );
    assertFalse( r.approved( "sql", "Old" ) );
    assertTrue( stored().contains( "\"id\":\"id-1\"" ), stored() );
    assertFalse( stored().contains( "Old" ), "a name with no connection is dropped, not kept for later: " + stored() );
    // made later, a connection named "Old" is not allowed
    now.put( "Old", "id-7" );
    assertFalse( r.approved( "sql", "Old" ) );
  }

  @Test
  void withoutTheConnectionListNothingCounts() throws Exception {
    now.put( "Sales", "id-1" );
    SourceRegistry r = new SourceRegistry();
    r.write( list( "[{\"name\":\"Sales\"}]" ) );
    org.pentaho.studio.common.ApprovedSources.connections = () -> null; // the server's connection service isn't there
    assertFalse( r.approved( "sql", "Sales" ) );
    // and nothing is dropped from the file because of it
    assertTrue( stored().contains( "Sales" ) );
  }
}
