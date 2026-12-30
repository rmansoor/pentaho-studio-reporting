/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * CWBA-1116: studio-reporting follows the reporting runtime's permissions. It requires the runtime, lists the
 * permissions it takes from it, and declares none of its own (they stay the runtime's: it seeds them).
 */
class ManifestPermissionsTest {

  static final Set<String> TAKEN = Set.of( "reporting.use", "reporting.design" );

  static JsonNode manifest() throws Exception {
    return new ObjectMapper().readTree( Files.readString( Path.of( "../helix-plugin.json" ) ) );
  }

  static JsonNode item( JsonNode m, String kind, String key, String id ) {
    for ( JsonNode i : m.path( "provides" ).path( kind ) ) {
      if ( id.equals( i.path( key ).asText() ) ) {
        return i;
      }
    }
    throw new AssertionError( kind + " " + id + " missing" );
  }

  @Test
  void requiresTheRuntimeAndTakesItsPermissions() throws Exception {
    JsonNode m = manifest();
    JsonNode need = m.path( "requires" ).path( "plugins" ).get( 0 );
    assertEquals( "reporting", need.path( "id" ).asText() );
    Set<String> listed = new HashSet<>();
    need.path( "permissions" ).forEach( p -> listed.add( p.asText() ) );
    assertEquals( TAKEN, listed );
    assertFalse( m.has( "permissions" ), "the permissions are the runtime's, never declared here" );
  }

  @Test
  void everyGuardUsesATakenPermission() throws Exception {
    JsonNode m = manifest();
    m.path( "provides" ).forEach( kind -> kind.forEach( i ->
      i.path( "guards" ).forEach( g -> assertTrue( TAKEN.contains( g.asText() ), g.asText() ) ) ) );
  }

  @Test
  void viewingAndRunningNeedUseAndDesigningNeedsDesign() throws Exception {
    JsonNode m = manifest();
    JsonNode xtable = item( m, "contentTypes", "id", "xtable" ).path( "guards" );
    assertEquals( "reporting.use", xtable.path( "view" ).asText() );
    assertEquals( "reporting.use", xtable.path( "run" ).asText() );
    assertEquals( "reporting.design", xtable.path( "edit" ).asText() );
    for ( String id : new String[] { "studio-new-report", "studio-new-designer-report" } ) {
      assertEquals( "reporting.design", item( m, "newItems", "id", id ).path( "guards" ).path( "edit" ).asText() );
    }
    JsonNode api = item( m, "restPaths", "path", "/plugin/studio-reporting/api" ).path( "guards" );
    assertEquals( "reporting.use", api.path( "view" ).asText() );
    assertEquals( "reporting.design", api.path( "edit" ).asText() );
    // a viewer renders a report with POST: that is running it, not designing
    for ( String p : new String[] { "/plugin/studio-reporting/api/report/render", "/plugin/studio-reporting/api/report/table" } ) {
      JsonNode r = item( m, "restPaths", "path", p );
      assertEquals( "run", r.path( "methods" ).path( "POST" ).asText(), p );
      assertEquals( "reporting.use", r.path( "guards" ).path( "run" ).asText(), p );
    }
  }

  @Test
  void theNewItemsCarryTheirIdInPluginXml() throws Exception {
    String xml = Files.readString( Path.of( "../plugin/plugin.xml" ) );
    assertTrue( xml.contains( "helix-item=\"studio-new-report\"" ) );
    assertTrue( xml.contains( "helix-item=\"studio-new-designer-report\"" ) );
  }
}
