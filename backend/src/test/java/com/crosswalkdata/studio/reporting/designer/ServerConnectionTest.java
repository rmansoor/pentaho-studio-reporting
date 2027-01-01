// SPDX-FileCopyrightText: 2026 CrossWalk Data
// SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
package com.crosswalkdata.studio.reporting.designer;

import com.crosswalkdata.studio.reporting.sources.SourceQuery;
import com.crosswalkdata.studio.reporting.sources.SourceRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;
import org.pentaho.studio.util.Json;

import javax.sql.DataSource;
import javax.swing.table.TableModel;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-1414: a server connection picked by name (Run query on a new SQL source, Quick's Report on a query, a connection
 * applied to the open report) is found as the platform finds a saved report's connection: through its data source
 * service, which knows the repository's connections, not by a plain JNDI lookup. The connection must still be approved
 * for reports, and queries on it stay read-only.
 */
class ServerConnectionTest {
  static final String URL = "jdbc:hsqldb:mem:cwba1414";
  static final String NAME = "Healthcare";
  static IPentahoObjectRegistration registration;
  static byte[] salesSummary;

  /** The platform's data source service, knowing one repository connection (no JNDI: none is set up in tests). */
  @BeforeAll
  static void platform() throws Exception {
    ClassicEngineBoot.getInstance().start();
    salesSummary = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    Class.forName( "org.hsqldb.jdbcDriver" );
    try ( Connection c = DriverManager.getConnection( URL, "sa", "" ); Statement st = c.createStatement() ) {
      st.execute( "DROP TABLE DIM_DATE IF EXISTS" );
      st.execute( "CREATE TABLE DIM_DATE (YEAR_ID INT, MONTH_ID INT)" );
      st.execute( "INSERT INTO DIM_DATE VALUES (2003, 1), (2003, 2), (2004, 1)" );
    }
    org.hsqldb.jdbc.JDBCDataSource ds = new org.hsqldb.jdbc.JDBCDataSource();
    ds.setUrl( URL );
    ds.setUser( "sa" );
    ds.setPassword( "" );
    IDBDatasourceService svc = (IDBDatasourceService) Proxy.newProxyInstance( ServerConnectionTest.class.getClassLoader(),
      new Class<?>[] { IDBDatasourceService.class }, ( proxy, m, args ) -> {
        if ( "getDataSource".equals( m.getName() ) ) {
          return NAME.equals( args[ 0 ] ) ? ds : null;
        }
        if ( "toString".equals( m.getName() ) ) {
          return "test data source service";
        }
        return m.getReturnType() == boolean.class ? Boolean.FALSE : null;
      } );
    registration = PentahoSystem.registerObject( svc, IDBDatasourceService.class );
  }

  @AfterAll
  static void done() {
    if ( registration != null ) {
      registration.remove();
    }
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = com.crosswalkdata.studio.reporting.sources.JdbcPolicy::defaults;
    ConnectionRules.approvedJndi = Set.of( NAME )::contains;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
  }

  @AfterEach
  void reset() {
    author();
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
  }

  static int years() throws SQLException {
    try ( Connection c = DriverManager.getConnection( URL, "sa", "" ); Statement st = c.createStatement();
          ResultSet rs = st.executeQuery( "SELECT COUNT(*) FROM DIM_DATE" ) ) {
      rs.next();
      return rs.getInt( 1 );
    }
  }

  static SourceRegistry approving( String... names ) {
    StringBuilder sql = new StringBuilder();
    for ( String n : names ) {
      sql.append( sql.length() == 0 ? "" : "," ).append( "{\"name\":\"" ).append( n ).append( "\"}" );
    }
    JsonNode list = Json.parse( "{\"sql\":[" + sql + "],\"olap\":[]}" );
    return new SourceRegistry() {
      @Override
      public JsonNode read() {
        return list;
      }
    };
  }

  static JsonNode source( String query ) {
    ObjectNode s = Json.MAPPER.createObjectNode().put( "type", "sql" ).put( "name", NAME ).put( "query", query );
    s.putArray( "params" );
    return s;
  }

  // Path 1: Quick's Report on a query (POST /sources/query)

  @Test
  void reportOnAQueryRunsOnARepositoryConnection() throws Exception {
    DataFactory f = SourceQuery.factory( source( "SELECT YEAR_ID, COUNT(*) AS N FROM DIM_DATE GROUP BY YEAR_ID ORDER BY YEAR_ID" ),
      approving( NAME ) );
    f.initialize( new DesignTimeDataFactoryContext() );
    try {
      TableModel t = f.queryData( SourceQuery.QUERY, new StaticDataRow() );
      assertEquals( 2, t.getRowCount() );
      assertEquals( 2003, ( (Number) t.getValueAt( 0, 0 ) ).intValue() );
    } finally {
      f.close();
    }
  }

  @Test
  void reportOnAQueryStillNeedsAnApprovedConnection() {
    assertThrows( SecurityException.class, () -> SourceQuery.factory( source( "SELECT YEAR_ID FROM DIM_DATE" ), approving( "SampleData" ) ) );
  }

  @Test
  void reportOnAQueryIsReadOnly() throws Exception {
    // the query check refuses writing statements first
    assertThrows( Json.BadRequest.class, () -> SourceQuery.factory( source( "DELETE FROM DIM_DATE" ), approving( NAME ) ) );
    // and the connection itself refuses them
    int before = years();
    try ( Connection c = new SourceQuery.ReadOnlyJndi( NAME ).createConnection( null, null ); Statement st = c.createStatement() ) {
      assertTrue( c.isReadOnly() );
      assertThrows( SQLException.class, () -> st.executeUpdate( "DELETE FROM DIM_DATE" ) );
    }
    assertEquals( before, years() );
  }

  // Path 2: Run query on a SQL source not saved yet

  @Test
  void runQueryOnANewSourceUsesARepositoryConnection() throws Exception {
    MasterReport r = DocumentIO.parse( salesSummary );
    ObjectNode out = DesignerFields.test( r, "n1", "Query 9", "SELECT YEAR_ID, COUNT(*) AS N FROM DIM_DATE GROUP BY YEAR_ID", null, NAME );
    assertFalse( out.has( "error" ), out.toString() );
    assertEquals( 2, out.get( "rows" ).size(), out.toString() );
  }

  @Test
  void runQueryStillNeedsAnApprovedConnectionAndThePermission() throws Exception {
    MasterReport r = DocumentIO.parse( salesSummary );
    ConnectionRules.approvedJndi = Set.of( "SampleData" )::contains;
    assertTrue( DesignerFields.test( r, "n1", "Query 9", "SELECT YEAR_ID FROM DIM_DATE", null, NAME ).get( "error" ).asText()
      .contains( "isn't approved" ) );
    ConnectionRules.approvedJndi = Set.of( NAME )::contains;
    ConnectionRules.mayWriteQueries = () -> false;
    assertThrows( SecurityException.class, () -> DesignerFields.test( r, "n1", "Query 9", "SELECT YEAR_ID FROM DIM_DATE", null, NAME ) );
  }

  @Test
  void runQueryIsReadOnlyEvenForAnAdministrator() throws Exception {
    MasterReport r = DocumentIO.parse( salesSummary );
    int before = years();
    // an author's writing statement is refused by the query check
    assertTrue( DesignerFields.test( r, "n1", "Query 9", "DELETE FROM DIM_DATE", null, NAME ).get( "error" ).asText().contains( "SELECT" ) );
    // an administrator skips the query check, and the read-only connection still keeps the rows
    ConnectionRules.admin = () -> true;
    DesignerFields.test( r, "n1", "Query 9", "DELETE FROM DIM_DATE", null, NAME );
    assertEquals( before, years() );
  }

  // Path 3: a server connection applied to the open report (before it is saved)

  static ObjectNode newSource( String connection ) {
    ObjectNode n = Json.MAPPER.createObjectNode();
    n.putArray( "queries" ).add( "Years" );
    ObjectNode s = n.putObject( "sql" );
    s.putObject( "connection" ).put( "kind", "jndi" ).put( "name", connection );
    s.putObject( "texts" ).put( "Years", "SELECT YEAR_ID FROM DIM_DATE" );
    s.putObject( "scripts" );
    return n;
  }

  @Test
  void anAppliedConnectionIsFoundAsThePlatformFindsIt() throws Exception {
    MasterReport r = DocumentIO.parse( salesSummary );
    SQLReportDataFactory df = SqlSources.create( r, "new:1", newSource( NAME ) );
    PentahoJndiDatasourceConnectionProvider p = assertInstanceOf( PentahoJndiDatasourceConnectionProvider.class, df.getConnectionProvider() );
    assertEquals( NAME, p.getJndiName() );
    assertEquals( NAME, SqlSources.connection( p ).get( "name" ).asText() );
    try ( Connection c = ReadOnlyConnections.wrap( p ).createConnection( null, null ); Statement st = c.createStatement() ) {
      assertThrows( SQLException.class, () -> st.executeUpdate( "DELETE FROM DIM_DATE" ) );
      try ( ResultSet rs = st.executeQuery( "SELECT COUNT(*) FROM DIM_DATE" ) ) {
        rs.next();
        assertEquals( 3, rs.getInt( 1 ) );
      }
    }
  }

  @Test
  void anAppliedConnectionStillNeedsApprovalAndThePermission() throws Exception {
    MasterReport r = DocumentIO.parse( salesSummary );
    ConnectionRules.approvedJndi = Set.of( "SampleData" )::contains;
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> SqlSources.create( r, "new:1", newSource( NAME ) ) )
      .getMessage().contains( "isn't approved" ) );
    ConnectionRules.approvedJndi = Set.of( NAME )::contains;
    ConnectionRules.mayWriteQueries = () -> false;
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> SqlSources.create( r, "new:1", newSource( NAME ) ) )
      .getMessage().contains( "Write Report Queries" ) );
  }
}
