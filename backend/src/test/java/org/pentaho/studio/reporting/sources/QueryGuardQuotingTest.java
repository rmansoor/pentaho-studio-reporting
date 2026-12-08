package org.pentaho.studio.reporting.sources;

import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review of #57 (found by the Studio Models review): quoting the guard and a database read differently. MySQL and
 * PostgreSQL E'' strings take \' as a quote, so a string could end where the guard doesn't see it end and hide a
 * function after it.
 */
class QueryGuardQuotingTest {
  static String refused( String q, boolean sql ) {
    return assertThrows( Json.BadRequest.class, () -> {
      if ( sql ) {
        QueryGuard.checkSql( q, Set.of( "REGION" ) );
      } else {
        QueryGuard.checkMdx( q, Set.of( "REGION" ) );
      }
    }, q ).getMessage();
  }

  @Test
  void theTwoBypassesAreRefused() {
    // MySQL (default sql_mode): the guard saw SELECT ''/etc/passwd' and MySQL ran LOAD_FILE
    assertTrue( refused( "SELECT 'a\\'' , LOAD_FILE('/etc/passwd') , '' AS x", true ).contains( "Backslash" ) );
    // PostgreSQL E'' string
    assertTrue( refused( "SELECT E'a\\'' , pg_read_file('/etc/passwd') , '' AS x", true ).contains( "Backslash" ) );
  }

  @Test
  void escapeStringsAndDollarQuotingAreRefused() {
    for ( String q : new String[] { "SELECT E'abc' AS x", "SELECT e'abc' AS x", "SELECT U&'d\\0061t' AS x", "SELECT u&'x' AS x",
      "SELECT $$a$$ AS x", "SELECT $tag$a$tag$ AS x", "SELECT X FROM T WHERE A = E'x'" } ) {
      assertNotNull( refused( q, true ), q );
    }
    for ( String q : new String[] { "SELECT 'a\\\\' AS x", "SELECT \"a\\\"b\" FROM t", "SELECT CONCAT('a', '\\'') FROM t" } ) {
      assertTrue( refused( q, true ).contains( "Backslash" ), q );
    }
  }

  @Test
  void mdxRefusesBackslashesToo() {
    assertTrue( refused( "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE [Markets].[a\\]", false ).contains( "Backslash" ) );
  }

  @Test
  void ordinaryQueriesStillPass() {
    QueryGuard.checkSql( "SELECT CUSTOMERNAME, 'it''s' AS NOTE FROM CUSTOMER_W_TER WHERE TERRITORY = ${REGION}", Set.of( "REGION" ) );
    QueryGuard.checkSql( "SELECT ORDERDATE FROM ORDERS WHERE STATUS = 'Shipped' AND PRICE > 1e3", Set.of() );
    QueryGuard.checkSql( "SELECT NAME AS \"e\" FROM T WHERE CODE = 'E' AND TYPE='e'", Set.of() );
    QueryGuard.checkSql( "SELECT TYPE FROM T WHERE NAME = 'ue' AND NOTE = 'a $$ b' AND CODE='E'", Set.of() );
    QueryGuard.checkSql( "SELECT TYPE FROM T WHERE NAME = 'it''s E''s'", Set.of() );
    QueryGuard.checkMdx( "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE Parameter(\"REGION\", STRING, \"EMEA\")", Set.of( "REGION" ) );
  }
}
