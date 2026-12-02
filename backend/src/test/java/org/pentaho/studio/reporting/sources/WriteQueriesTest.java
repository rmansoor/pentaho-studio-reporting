package org.pentaho.studio.reporting.sources;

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

  @Test
  void thePermissionIsRegisteredUnderItsOwnName() {
    WriteQueriesAction a = new WriteQueriesAction();
    assertEquals( "org.pentaho.studio.reporting.writeQueries", a.getName() );
    assertEquals( "Write Report Queries", a.getLocalizedDisplayName( "en" ) );
    assertTrue( !Access.AUTHOR.equals( a.getName() ), "not content creation" );
  }
}
