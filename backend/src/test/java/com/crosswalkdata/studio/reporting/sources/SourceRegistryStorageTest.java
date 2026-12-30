/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.ApprovedSources;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.util.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.6 review: the repository's create and publish permissions give write access to all of /etc, so the report
 * data source allow-list (CWBA-104 approvals and the JDBC policy) can't be trusted there. It is kept on the server's
 * file system, written only by the administrators' API; a repository copy from before is imported once, and only if
 * an administrator changed it last.
 */
class SourceRegistryStorageTest {
  @TempDir
  Path dir;
  Supplier<Path> file0;
  Supplier<String[]> legacy0;
  Predicate<String> admin0;
  Supplier<java.util.Map<String, String>> connections0;
  static final String APPROVED = "{\"sql\":[{\"name\":\"SampleData\",\"label\":\"Sample data\"}],\"olap\":[],\"jdbc\":{\"mode\":\"JNDI_ONLY\"}}";

  @BeforeEach
  void hooks() {
    file0 = SourceRegistry.file;
    legacy0 = SourceRegistry.legacy;
    admin0 = SourceRegistry.administrator;
    connections0 = org.pentaho.studio.common.ApprovedSources.connections;
    // the server's connections (CWBA-1295): approvals count only for connections that exist
    org.pentaho.studio.common.ApprovedSources.connections = () -> java.util.Map.of( "SampleData", "id-sd", "Finance", "id-fin", "A", "id-a" );
    SourceRegistry.file = () -> dir.resolve( "studio-reporting-settings/sources.json" );
    SourceRegistry.legacy = () -> null;
    SourceRegistry.administrator = "admin"::equals;
    SourceRegistry.ignoredLegacy = null;
  }

  @AfterEach
  void reset() {
    SourceRegistry.file = file0;
    SourceRegistry.legacy = legacy0;
    SourceRegistry.administrator = admin0;
    org.pentaho.studio.common.ApprovedSources.connections = connections0;
  }

  @Test
  void theAllowListIsKeptOnTheFileSystem() throws Exception {
    SourceRegistry r = new SourceRegistry();
    assertEquals( "[]", r.read().get( "sql" ).toString(), "nothing saved: empty" );
    r.write( Json.parse( APPROVED ) );
    assertTrue( Files.exists( dir.resolve( "studio-reporting-settings/sources.json" ) ) );
    assertTrue( r.approved( "sql", "SampleData" ) );
    assertEquals( JdbcPolicy.Mode.JNDI_ONLY, r.jdbcPolicy().mode() );
    // the other Studio plugins read the same file through studio-common
    assertEquals( java.util.Set.of( "SampleData" ), ApprovedSources.names( SourceRegistry.file.get(), ApprovedSources.SQL ) );
    assertTrue( Path.of( "/solutions", ApprovedSources.PATH ).endsWith( dir.relativize( SourceRegistry.file.get() ) ) );
  }

  @Test
  void aRepositoryCopyAnAdministratorWroteIsImportedOnce() throws Exception {
    SourceRegistry.legacy = () -> new String[] { APPROVED, "admin" };
    SourceRegistry r = new SourceRegistry();
    assertTrue( r.approved( "sql", "SampleData" ) );
    assertTrue( Files.exists( dir.resolve( "studio-reporting-settings/sources.json" ) ) );
    // later changes to the repository copy are never read again
    SourceRegistry.legacy = () -> new String[] { "{\"sql\":[{\"name\":\"Finance\"}]}", "admin" };
    assertFalse( r.approved( "sql", "Finance" ) );
  }

  @Test
  void aRepositoryCopyAnyoneElseChangedIsIgnored() {
    // an author with the create permission wrote /etc/studio-reporting/sources.json to approve a connection
    SourceRegistry.legacy = () -> new String[] { "{\"sql\":[{\"name\":\"Finance\"}],\"olap\":[{\"name\":\"HR\"}]}", "suzy" };
    SourceRegistry r = new SourceRegistry();
    assertFalse( r.approved( "sql", "Finance" ) );
    assertFalse( r.approved( "olap", "HR" ) );
    assertEquals( JdbcPolicy.Mode.ALLOW_LIST, r.jdbcPolicy().mode(), "the default policy" );
    assertFalse( Files.exists( dir.resolve( "studio-reporting-settings/sources.json" ) ), "not imported" );
    SourceRegistry.legacy = () -> new String[] { APPROVED, null };
    assertFalse( r.approved( "sql", "SampleData" ), "no author known: ignored" );
    // administrators are told, until they save the list again
    assertNotNull( SourceRegistry.ignoredLegacy() );
    r.write( Json.parse( APPROVED ) );
    assertNull( SourceRegistry.ignoredLegacy() );
  }

  @Test
  void writesNormalizeAndReplaceAtomically() throws Exception {
    SourceRegistry r = new SourceRegistry();
    r.write( Json.parse( "{\"sql\":[{\"name\":\"A\"},{\"name\":\"A\"},{\"name\":\"\"}],\"evil\":\"x\"}" ) );
    JsonNode saved = Json.parse( Files.readString( dir.resolve( "studio-reporting-settings/sources.json" ) ) );
    assertEquals( 1, saved.get( "sql" ).size() );
    assertFalse( saved.has( "evil" ) );
    try ( var files = Files.list( dir.resolve( "studio-reporting-settings" ) ) ) {
      assertEquals( 1, files.count(), "no temporary files left" );
    }
  }
}
