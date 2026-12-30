/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Review of #19: writing report queries is its own permission. */
class WriteQueriesTest {
  @Test
  void ownQueriesNeedTheWriteQueriesPermission() {
    JsonNode own = Json.parse( "{\"type\":\"sql\",\"name\":\"SampleData\",\"query\":\"select 1\"}" );
    assertSame( own, SourcesResource.sourceFor( own, null, true ) );
    SecurityException e = assertThrows( SecurityException.class, () -> SourcesResource.sourceFor( own, null, false ) );
    assertTrue( e.getMessage().contains( "Write Report Queries" ), e.getMessage() );
  }

  /** CWBA-448: someone who can't change the report gets it without the query, so the request has none. */
  @Test
  void aQueryThatWasLeftOutIsNeverRunFromTheRequest() {
    JsonNode left = Json.parse( "{\"type\":\"sql\",\"name\":\"SampleData\",\"params\":[]}" );
    Json.BadRequest e = assertThrows( Json.BadRequest.class, () -> SourcesResource.sourceFor( left, null, true ) );
    assertTrue( e.getMessage().contains( "query" ), e.getMessage() );
    assertThrows( SecurityException.class, () -> SourcesResource.sourceFor( left, null, false ) );
    JsonNode saved = Json.parse( "{\"source\":{\"type\":\"sql\",\"name\":\"SampleData\",\"query\":\"select 1\"}}" );
    for ( boolean mayWrite : new boolean[] { true, false } ) {
      assertEquals( "select 1", SourcesResource.sourceFor( left, "/public/r.xtable", mayWrite, path -> saved ).path( "query" ).asText() );
    }
  }

  @Test
  void thePermissionIsRegisteredUnderItsOwnName() {
    WriteQueriesAction a = new WriteQueriesAction();
    assertEquals( "org.pentaho.studio.reporting.writeQueries", a.getName() );
    assertEquals( "Write Report Queries", a.getLocalizedDisplayName( "en" ) );
    assertTrue( !Access.AUTHOR.equals( a.getName() ), "not content creation" );
  }
}
