/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.studio.util.Json;

import javax.swing.table.TableModel;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-104: query checks and parameter binding for approved SQL sources. */
class SourceQueryTest {
  @BeforeAll
  static void db() throws Exception {
    ClassicEngineBoot.getInstance().start();
    // CWBA-298: the engine refuses embedded in-memory databases unless trusted; these tests run on one
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
    Class.forName( "org.hsqldb.jdbcDriver" );
    try ( java.sql.Connection c = java.sql.DriverManager.getConnection( "jdbc:hsqldb:mem:src", "sa", "" );
          java.sql.Statement st = c.createStatement() ) {
      st.execute( "DROP TABLE CUSTOMERS IF EXISTS" );
      st.execute( "CREATE TABLE CUSTOMERS (NAME VARCHAR(50), TERRITORY VARCHAR(10), CREDIT DOUBLE, SINCE DATE)" );
      st.execute( "INSERT INTO CUSTOMERS VALUES ('Atelier', 'EMEA', 21000, '2003-05-01'), ('Signal', 'NA', 71800, '2004-02-01'), "
        + "('Australian', 'APAC', 117300, '2003-11-20'), ('La Rochelle', 'EMEA', 118200, '2005-01-10')" );
    }
  }

  static final String SQL = "SELECT NAME, TERRITORY, CREDIT FROM CUSTOMERS WHERE TERRITORY = ${region} AND CREDIT >= ${min} ORDER BY NAME";
  static final JsonNode SOURCE = Json.parse( "{\"type\":\"sql\",\"name\":\"x\",\"query\":\"" + SQL.replace( "\"", "\\\"" ) + "\",\"params\":["
    + "{\"name\":\"region\",\"label\":\"Region\",\"type\":\"STRING\",\"default\":[\"EMEA\"]},"
    + "{\"name\":\"min\",\"label\":\"Min credit\",\"type\":\"NUMERIC\",\"default\":[\"0\"]}]}" );

  static List<String> names( Map<String, List<String>> values ) throws Exception {
    DriverConnectionProvider cp = new DriverConnectionProvider();
    cp.setDriver( "org.hsqldb.jdbcDriver" );
    cp.setUrl( "jdbc:hsqldb:mem:src" );
    cp.setProperty( "user", "sa" );
    cp.setProperty( "password", "" );
    SQLReportDataFactory f = new SQLReportDataFactory( cp );
    f.setQuery( SourceQuery.QUERY, SQL, null, null );
    f.initialize( new DesignTimeDataFactoryContext() );
    try {
      DataRow params = SourceQuery.parameters( SOURCE, values, 100 );
      TableModel tm = f.queryData( SourceQuery.QUERY, params );
      List<String> out = new java.util.ArrayList<>();
      for ( int r = 0; r < tm.getRowCount(); r++ ) {
        out.add( String.valueOf( tm.getValueAt( r, 0 ) ) );
      }
      return out;
    } finally {
      f.close();
    }
  }

  @Test
  void parametersAreBoundNotPasted() throws Exception {
    assertEquals( List.of( "Atelier", "La Rochelle" ), names( Map.of() ), "defaults: EMEA, credit >= 0" );
    assertEquals( List.of( "La Rochelle" ), names( Map.of( "region", List.of( "EMEA" ), "min", List.of( "100000" ) ) ) );
    // a value that would widen the query if it were pasted in is just a (non-matching) value
    assertEquals( List.of(), names( Map.of( "region", List.of( "EMEA' OR '1'='1" ) ) ) );
    assertThrows( Json.BadRequest.class, () -> names( Map.of( "min", List.of( "1 OR 1=1" ) ) ), "numbers are checked" );
  }

  @Test
  void onlySingleReadingStatements() {
    Set<String> p = Set.of( "region" );
    QueryGuard.checkSql( "SELECT * FROM T WHERE A = ${region}", p );
    QueryGuard.checkSql( "WITH x AS (SELECT 1 AS a FROM T) SELECT * FROM x", p );
    QueryGuard.checkSql( "SELECT REPLACE(NAME, 'a', 'b'), 'it''s; fine -- in a string' FROM T", p );
    for ( String bad : new String[] {
      "DELETE FROM T", "SELECT 1; DROP TABLE T", "SELECT * FROM T -- hide", "SELECT * FROM T /* x */", "UPDATE T SET A = 1",
      "WITH d AS (DELETE FROM T RETURNING *) SELECT * FROM d", "SELECT * INTO T2 FROM T", "CALL proc()", "SELECT * FROM T WHERE A = ${other}",
      "SELECT 'unclosed FROM T" } ) {
      assertThrows( Json.BadRequest.class, () -> QueryGuard.checkSql( bad, p ), bad );
    }
  }

  @Test
  void mdxUsesMondrianParameters() {
    QueryGuard.checkMdx( "SELECT [Measures].[Sales] ON 0 FROM [SteelWheelsSales] WHERE Parameter(\"region\", [Markets], [Markets].[EMEA])", Set.of( "region" ) );
    assertThrows( Json.BadRequest.class, () -> QueryGuard.checkMdx( "SELECT {${region}} ON 0 FROM [C]", Set.of( "region" ) ) );
    assertThrows( Json.BadRequest.class, () -> QueryGuard.checkMdx( "SELECT [M] ON 0 FROM [C] WHERE Parameter(\"x\", [M], [M].[a])", Set.of( "region" ) ) );
    assertThrows( Json.BadRequest.class, () -> QueryGuard.checkMdx( "DRILLTHROUGH SELECT [M] ON 0 FROM [C]", Set.of() ) );
  }

  @Test
  void parameterDeclarationsAndDatesAreChecked() {
    assertThrows( Json.BadRequest.class, () -> QueryGuard.params( Json.parse( "{\"params\":[{\"name\":\"bad name\"}]}" ) ) );
    assertThrows( Json.BadRequest.class, () -> QueryGuard.params( Json.parse( "{\"params\":[{\"name\":\"a\"},{\"name\":\"a\"}]}" ) ) );
    JsonNode d = Json.parse( "{\"params\":[{\"name\":\"since\",\"label\":\"Since\",\"type\":\"DATE\"}]}" );
    assertEquals( java.sql.Date.valueOf( "2004-02-29" ), SourceQuery.parameters( d, Map.of( "since", List.of( "2004-02-29" ) ), 10 ).get( "since" ) );
    assertTrue( assertThrows( Json.BadRequest.class, () -> SourceQuery.parameters( d, Map.of( "since", List.of( "2004-02-30" ) ), 10 ) )
      .getMessage().contains( "not a valid date" ) );
  }

  @Test
  void onlyApprovedSources() {
    SourceRegistry reg = new SourceRegistry() {
      @Override
      public JsonNode read() {
        return Json.parse( "{\"sql\":[{\"name\":\"SampleData\"}],\"olap\":[]}" );
      }
    };
    reg.requireApproved( "sql", "SampleData" );
    assertThrows( SecurityException.class, () -> reg.requireApproved( "sql", "Hibernate" ) );
    assertThrows( SecurityException.class, () -> SourceQuery.factory( Json.parse( "{\"type\":\"sql\",\"name\":\"Hibernate\",\"query\":\"SELECT 1 FROM T\"}" ), reg ) );
    assertThrows( Json.BadRequest.class, () -> reg.requireApproved( "script", "x" ) );
  }

  /** CWBA-892: a catalog's DataSource is read with the platform's ConnectString, as Mondrian reads it. */
  @Test
  void aCatalogsDataSourceIsReadAsTheEngineReadsIt() {
    assertEquals( "SampleData", SourceQuery.dataSourceOf( "Provider=mondrian;DataSource=SampleData;EnableXmla=false" ) );
    assertEquals( "My;Source", SourceQuery.dataSourceOf( "Provider=mondrian;DataSource='My;Source'" ) );
    assertEquals( "it's", SourceQuery.dataSourceOf( "DataSource='it''s';Provider=mondrian" ) );
    assertEquals( "Second", SourceQuery.dataSourceOf( "DataSource=First;datasource=Second" ), "the engine reads the last one" );
    assertNull( SourceQuery.dataSourceOf( "Provider=mondrian" ) );
    assertNull( SourceQuery.dataSourceOf( "DataSource='unclosed" ) );
    assertNull( SourceQuery.dataSourceOf( "  " ) );
  }
}
