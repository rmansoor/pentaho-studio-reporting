/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-706: a .prpt keeps no stored queries, so the server works out its exec as the editor does when it saves. The
 * expected execs come from the editor's reportExec (quickExecParity.test.ts checks the same file on that side).
 */
class QuickExecTest {
  @Test
  void theServerWorksOutTheExecTheEditorSaves() throws Exception {
    JsonNode cases;
    try ( InputStream in = getClass().getResourceAsStream( "quick-exec.json" ) ) {
      cases = Json.parse( new String( in.readAllBytes(), StandardCharsets.UTF_8 ) );
    }
    assertTrue( cases.size() >= 8 );
    for ( JsonNode c : cases ) {
      assertTrue( c.path( "exec" ).isObject(), c.path( "name" ).asText() );
      assertEquals( c.get( "exec" ), QuickExec.of( c.get( "spec" ) ), c.path( "name" ).asText() );
    }
  }

  @Test
  void withAddsTheExecAndLeavesTheSettingsAsTheyWere() throws Exception {
    JsonNode spec;
    try ( InputStream in = getClass().getResourceAsStream( "quick-exec.json" ) ) {
      spec = Json.parse( new String( in.readAllBytes(), StandardCharsets.UTF_8 ) ).get( 0 ).get( "spec" );
    }
    JsonNode out = QuickExec.with( spec );
    assertTrue( out.path( "exec" ).path( "query" ).isObject() );
    assertFalse( spec.has( "exec" ) );
    assertEquals( spec.path( "title" ), out.path( "title" ) );
  }
}
