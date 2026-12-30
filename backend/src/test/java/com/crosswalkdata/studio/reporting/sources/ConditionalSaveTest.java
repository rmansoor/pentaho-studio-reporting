/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.studio.common.ApprovedSources;

/**
 * CWBA-1283: two administrators can't overwrite each other's changes to the report data sources. A save names the
 * version it was made from (If-Match, the ETag of the list it read; CWBA-1391: required, else 428); a list changed meanwhile answers 409 with the
 * current list and its version, and nothing is written.
 */
class ConditionalSaveTest {
  @TempDir
  Path dir;
  private Supplier<Path> file0;
  private Supplier<String[]> legacy0;
  private Supplier<Map<String, String>> connections0;
  private BooleanSupplier admin0;
  private Supplier<List<String>> conns0;
  private Supplier<List<String>> cats0;
  private final ObjectMapper mapper = new ObjectMapper();
  private SourcesResource resource;

  @BeforeEach
  void hooks() {
    file0 = SourceRegistry.file;
    legacy0 = SourceRegistry.legacy;
    connections0 = ApprovedSources.connections;
    admin0 = SourcesResource.admin;
    conns0 = SourcesResource.connectionNames;
    cats0 = SourcesResource.catalogNames;
    SourceRegistry.file = () -> dir.resolve( "sources.json" );
    SourceRegistry.legacy = () -> null;
    ApprovedSources.connections = () -> Map.of( "Sales", "id-s", "Finance", "id-f" );
    SourcesResource.admin = () -> true;
    SourcesResource.connectionNames = () -> List.of( "Sales", "Finance" );
    SourcesResource.catalogNames = () -> List.of( "SteelWheels" );
    resource = new SourcesResource();
  }

  @AfterEach
  void reset() {
    SourceRegistry.file = file0;
    SourceRegistry.legacy = legacy0;
    ApprovedSources.connections = connections0;
    SourcesResource.admin = admin0;
    SourcesResource.connectionNames = conns0;
    SourcesResource.catalogNames = cats0;
  }

  private static String tag( SourcesResource.Saved r ) {
    return r.tag;
  }

  private JsonNode body( SourcesResource.Saved r ) {
    return mapper.valueToTree( r.body );
  }

  private static final String SALES = "{\"sql\":[{\"name\":\"Sales\",\"label\":\"Sales\"}],\"olap\":[]}";
  private static final String FINANCE = "{\"sql\":[{\"name\":\"Finance\",\"label\":\"Finance\"}],\"olap\":[]}";

  @Test
  void theListHasAStrongVersionThatChangesWithIt() {
    String empty = SourceRegistry.etag( new SourceRegistry().read() );
    assertTrue( empty.matches( "\"[0-9a-f]{64}\"" ), empty );
    SourcesResource.Saved saved = resource.attempt( SALES, empty );
    assertEquals( 200, saved.status );
    assertNotEquals( empty, tag( saved ) );
    assertEquals( SourceRegistry.etag( new SourceRegistry().read() ), tag( saved ), "the answer names the version now stored" );
  }

  @Test
  void aSaveFromTheCurrentVersionIsWritten() throws Exception {
    String v1 = tag( resource.attempt( SALES, "*" ) );
    SourcesResource.Saved r = resource.attempt( FINANCE, v1 );
    assertEquals( 200, r.status );
    assertEquals( "Finance", body( r ).path( "sql" ).get( 0 ).path( "name" ).asText() );
  }

  @Test
  void aSaveFromAnOlderVersionIsRefusedWithTheCurrentListAndNothingIsWritten() throws Exception {
    String v0 = SourceRegistry.etag( new SourceRegistry().read() );
    String v1 = tag( resource.attempt( SALES, v0 ) ); // the first administrator saves
    String before = Files.readString( dir.resolve( "sources.json" ) );

    SourcesResource.Saved stale = resource.attempt( FINANCE, v0 ); // the second still has the list from before
    assertEquals( 409, stale.status );
    JsonNode b = body( stale );
    assertEquals( "changed", b.path( "code" ).asText() );
    assertEquals( SourcesResource.CHANGED, b.path( "error" ).asText() );
    assertEquals( "Sales", b.path( "approved" ).path( "sql" ).get( 0 ).path( "name" ).asText() );
    assertEquals( v1, tag( stale ), "the 409 names the current version, for the next save" );
    assertEquals( before, Files.readString( dir.resolve( "sources.json" ) ) );

    assertEquals( 200, resource.attempt( FINANCE, tag( stale ) ).status, "saved again from the current version" );
  }

  @Test
  void theVersionIsComparedExactly() {
    String v1 = tag( resource.attempt( SALES, "*" ) );
    assertEquals( 409, resource.attempt( FINANCE, "W/" + v1 ).status, "a weak tag isn't the same version" );
    assertEquals( 409, resource.attempt( FINANCE, v1.replace( "\"", "" ) ).status, "nor an unquoted one" );
    assertEquals( 200, resource.attempt( FINANCE, " " + v1 + " " ).status );
  }

  @Test
  void aStarSavesWhateverTheListIs() {
    resource.attempt( SALES, "*" );
    assertEquals( 200, resource.attempt( FINANCE, "*" ).status );
  }

  @Test
  void aSaveWithoutIfMatchIsRefusedWithTheCurrentListAndNothingIsWritten() throws Exception {
    String v1 = tag( resource.attempt( SALES, "*" ) );
    String before = Files.readString( dir.resolve( "sources.json" ) );
    for ( String none : new String[] { null, "", "  " } ) {
      SourcesResource.Saved r = resource.attempt( FINANCE, none );
      assertEquals( 428, r.status, "CWBA-1391: If-Match is required" );
      JsonNode b = body( r );
      assertEquals( "required", b.path( "code" ).asText() );
      assertEquals( SourcesResource.REQUIRED, b.path( "error" ).asText() );
      assertEquals( "Sales", b.path( "approved" ).path( "sql" ).get( 0 ).path( "name" ).asText() );
      assertEquals( List.of( "error", "code", "approved" ), iterable( b.fieldNames() ) );
      assertEquals( v1, tag( r ), "the 428 names the current version, for the next save" );
    }
    assertEquals( before, Files.readString( dir.resolve( "sources.json" ) ) );
    assertEquals( 200, resource.attempt( FINANCE, v1 ).status, "saved from the version it names" );
  }

  @Test
  void aNonAdministratorIsRefusedBeforeTheVersionIsAskedFor() {
    SourcesResource.admin = () -> false;
    assertEquals( 403, resource.attempt( SALES, null ).status );
  }

  @Test
  void aChangeToTheJdbcPolicyAloneMakesAnOlderVersionStale() {
    String v1 = tag( resource.attempt( SALES, "*" ) );
    // another administrator changes only the JDBC policy
    String withPolicy = "{\"sql\":[{\"name\":\"Sales\",\"label\":\"Sales\"}],\"olap\":[],\"jdbc\":{\"mode\":\"OFF\"}}";
    assertEquals( 200, resource.attempt( withPolicy, v1 ).status );
    assertEquals( 409, resource.attempt( FINANCE, v1 ).status );
  }

  @Test
  void theListsVersionIsTheListShownAfterItIsTiedToItsConnections() throws Exception {
    // a list from before CWBA-1295: reading it ties it (and stores that); the version is of what was shown
    Files.writeString( dir.resolve( "sources.json" ), SALES );
    JsonNode shown = new SourceRegistry().read();
    String v = SourceRegistry.etag( shown );
    assertEquals( "id-s", shown.path( "sql" ).get( 0 ).path( "id" ).asText() );
    assertEquals( 200, resource.attempt( FINANCE, v ).status );
  }

  @Test
  void onlyAdministratorsSave() {
    SourcesResource.admin = () -> false;
    assertEquals( 403, resource.attempt( SALES, "*" ).status );
  }

  @Test
  void theRefusalHoldsNoMoreThanTheListAnAdministratorMaySee() throws Exception {
    String v0 = SourceRegistry.etag( new SourceRegistry().read() );
    resource.attempt( SALES, v0 );
    JsonNode b = body( resource.attempt( FINANCE, v0 ) );
    assertEquals( List.of( "error", "code", "approved" ), iterable( b.fieldNames() ) );
    assertFalse( b.toString().contains( "password" ) );
  }

  private static List<String> iterable( java.util.Iterator<String> it ) {
    List<String> out = new java.util.ArrayList<>();
    it.forEachRemaining( out::add );
    return out;
  }
}
