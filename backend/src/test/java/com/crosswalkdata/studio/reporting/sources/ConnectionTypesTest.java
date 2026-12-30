/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.model.DatabaseType;
import org.pentaho.database.model.IDatabaseConnection;

/** CWBA-1280: the Report Designer lists each server connection with its database type, and nothing else of it. */
class ConnectionTypesTest {

  static IDatabaseConnection conn( String name, String type ) {
    DatabaseConnection c = new DatabaseConnection();
    c.setName( name );
    DatabaseType t = new DatabaseType();
    t.setName( type );
    c.setDatabaseType( t );
    c.setHostname( "db-host.internal" );
    c.setDatabasePort( "5432" );
    c.setDatabaseName( "salesdb" );
    c.setUsername( "report_user" );
    c.setPassword( "s3cret-pw" );
    c.getExtraOptions().put( "POSTGRESQL.ssl", "true" );
    return c;
  }

  static final List<IDatabaseConnection> ALL = List.of( conn( "Sales", "PostgreSQL" ), conn( "Hr", "MySQL" ) );

  @Test
  void administratorsGetTheTypeOfEveryConnection() {
    assertEquals( Map.of( "Hr", "MySQL", "Sales", "PostgreSQL" ), SourcesResource.types( ALL, null ) );
  }

  @Test
  void othersGetTypesOnlyForApprovedConnections() {
    assertEquals( Map.of( "Sales", "PostgreSQL" ), SourcesResource.types( ALL, Set.of( "Sales" ) ) );
    assertEquals( Map.of(), SourcesResource.types( ALL, Set.of() ) );
  }

  @Test
  void theAnswerHoldsNamesAndTypesOnly() throws Exception {
    String body = new ObjectMapper().writeValueAsString( Map.of( "types", SourcesResource.types( ALL, null ) ) );
    assertEquals( "{\"types\":{\"Hr\":\"MySQL\",\"Sales\":\"PostgreSQL\"}}", body );
    for ( String secret : new String[] { "db-host.internal", "5432", "salesdb", "report_user", "s3cret-pw", "ssl" } ) {
      assertFalse( body.contains( secret ), secret );
    }
  }
}
