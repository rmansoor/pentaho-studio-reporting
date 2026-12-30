/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-1010: what the SQL helper reads of a connection, and which tables a proposed query may name. */
class DesignerSqlSchemaTest {
  private static final JsonNode SCHEMA = Json.parse( "{\"tables\":[{\"name\":\"ORDERS\",\"schema\":\"PUBLIC\",\"view\":false,\"columns\":[]},"
    + "{\"name\":\"CUSTOMERS\",\"schema\":\"PUBLIC\",\"view\":false,\"columns\":[]},{\"name\":\"Order Lines\",\"schema\":\"SALES\",\"view\":true,\"columns\":[]}]}" );

  @Test
  void readsTablesViewsAndColumnsButNotTheSystemSchemas() throws Exception {
    try ( Connection c = DriverManager.getConnection( "jdbc:hsqldb:mem:sqlschema1", "SA", "" ); Statement s = c.createStatement() ) {
      s.execute( "CREATE TABLE ORDERS (ID INT, REGION VARCHAR(20), TOTAL DECIMAL(10,2))" );
      s.execute( "CREATE VIEW BIG_ORDERS AS SELECT * FROM ORDERS WHERE TOTAL > 100" );
      JsonNode out = DesignerSqlSchema.read( c.getMetaData() );
      assertFalse( out.path( "truncated" ).asBoolean() );
      assertEquals( 2, out.path( "tables" ).size(), out.toString() );
      JsonNode orders = out.path( "tables" ).get( 1 ).path( "name" ).asText().equals( "ORDERS" ) ? out.path( "tables" ).get( 1 ) : out.path( "tables" ).get( 0 );
      assertEquals( "PUBLIC", orders.path( "schema" ).asText() );
      assertEquals( "[\"ID\",\"REGION\",\"TOTAL\"]", Json.MAPPER.valueToTree( orders.path( "columns" ).findValuesAsText( "name" ) ).toString() );
      assertTrue( out.toString().contains( "\"view\":true" ) );
    }
  }

  @Test
  void aQueryMayNameOnlyListedTables() {
    assertEquals( List.of(), DesignerSqlSchema.unknownTables(
      "SELECT o.ID, c.NAME FROM orders o JOIN PUBLIC.Customers c ON c.ID = o.CUSTOMER_ID", SCHEMA ) );
    assertEquals( List.of(), DesignerSqlSchema.unknownTables( "select * from ORDERS o, CUSTOMERS c where o.ID = c.ID", SCHEMA ) );
    assertEquals( List.of(), DesignerSqlSchema.unknownTables( "SELECT * FROM SALES.\"Order Lines\"", SCHEMA ) );
    assertEquals( List.of(), DesignerSqlSchema.unknownTables(
      "WITH big AS (SELECT * FROM ORDERS WHERE TOTAL > 100) SELECT * FROM big b JOIN CUSTOMERS c ON c.ID = b.ID", SCHEMA ) );
    assertEquals( List.of(), DesignerSqlSchema.unknownTables( "SELECT * FROM (SELECT * FROM ORDERS) q", SCHEMA ) );
    // names in strings and comments don't count
    assertEquals( List.of(), DesignerSqlSchema.unknownTables( "SELECT 'from users' AS x FROM ORDERS -- join secrets", SCHEMA ) );
  }

  @Test
  void tablesItDoesntListAreNamed() {
    assertEquals( List.of( "USERS" ), DesignerSqlSchema.unknownTables( "SELECT * FROM ORDERS o JOIN USERS u ON u.ID = o.ID", SCHEMA ) );
    assertEquals( List.of( "PAYROLL" ), DesignerSqlSchema.unknownTables( "SELECT * FROM ORDERS o, PAYROLL p", SCHEMA ) );
    // the right name in another schema
    assertEquals( List.of( "SALES.ORDERS" ), DesignerSqlSchema.unknownTables( "SELECT * FROM SALES.ORDERS", SCHEMA ) );
  }
}
