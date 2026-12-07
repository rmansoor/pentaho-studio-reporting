package org.pentaho.studio.reporting.sources;

import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Review of #57: functions that read or write server files or run commands are refused inside a SELECT. */
class QueryGuardFunctionsTest {
  static void refused( String sql ) {
    Json.BadRequest e = assertThrows( Json.BadRequest.class, () -> QueryGuard.checkSql( sql, Set.of( "REGION" ) ), sql );
    assertTrue( e.getMessage().contains( "files" ) || e.getMessage().contains( "read" ), sql + ": " + e.getMessage() );
  }

  @Test
  void eachFunctionIsRefused() {
    for ( String f : new String[] { "FILE_READ", "FILE_WRITE", "CSVREAD", "CSVWRITE", "LINK_SCHEMA", "LOAD_FILE", "PG_READ_FILE",
      "PG_READ_BINARY_FILE", "PG_LS_DIR", "LO_IMPORT", "LO_EXPORT", "DBMS_JAVA", "UTL_FILE", "XP_CMDSHELL", "OPENROWSET" } ) {
      refused( "SELECT " + f + "('/etc/passwd')" );
      refused( "select " + f.toLowerCase() + " ('/etc/passwd') from dual" );
    }
  }

  @Test
  void howeverTheyAreWritten() {
    refused( "SELECT \"FILE_READ\"('/etc/passwd')" );
    refused( "SELECT `load_file`('/etc/passwd')" );
    refused( "SELECT [xp_cmdshell]('dir')" );
    refused( "SELECT pg_catalog.pg_read_file('/etc/passwd')" );
    refused( "SELECT X FROM CSVREAD\n('/etc/passwd')" );
    refused( "SELECT UTL_FILE.FOPEN('/tmp','x','r') FROM dual" );
    refused( "SELECT DBMS_JAVA.RUNJAVA('x') FROM dual" );
    refused( "SELECT * FROM OPENROWSET('SQLNCLI', 'x', 'SELECT 1')" );
    refused( "WITH t AS (SELECT FILE_READ('/etc/passwd') AS F) SELECT * FROM t" );
  }

  @Test
  void namesInStringsOrAsPartOfOtherNamesAreFine() {
    QueryGuard.checkSql( "SELECT 'FILE_READ(x)' AS NOTE FROM CUSTOMERS", Set.of() );
    QueryGuard.checkSql( "SELECT MY_FILE_READ_COUNT FROM STATS", Set.of() );
    QueryGuard.checkSql( "SELECT CUSTOMERNAME FROM CUSTOMER_W_TER WHERE TERRITORY = ${REGION}", Set.of( "REGION" ) );
  }
}
