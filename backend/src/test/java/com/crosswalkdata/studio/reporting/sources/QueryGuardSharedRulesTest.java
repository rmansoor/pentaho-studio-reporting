/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-334: report SQL is checked by the rules every Studio plugin shares (studio-common's SqlRules, whose tests are
 * the contract); this checks that QueryGuard applies them, and keeps its own parameter and MDX rules.
 */
class QueryGuardSharedRulesTest {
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
  void reportSqlFollowsTheSharedRules() {
    assertTrue( refused( "SELECT LOAD_FILE('/etc/passwd')", true ).contains( "files" ) );
    assertTrue( refused( "SELECT 'a\\'' , LOAD_FILE('/etc/passwd') , '' AS x", true ).startsWith( "Backslash" ) );
    assertTrue( refused( "SELECT $$a$$ AS x", true ).startsWith( "Dollar" ) );
    assertTrue( refused( "SELECT 1; SELECT 2", true ).contains( "';'" ) );
    assertTrue( refused( "SELECT * INTO T2 FROM T", true ).contains( "report queries" ) );
    // the two quoted-name bypasses: a quote in a `...` name (MySQL) and 'a]' in an array subscript (PostgreSQL)
    assertTrue( refused( "SELECT `x'` , LOAD_FILE('/etc/passwd') , '' AS x", true ).startsWith( "A quote" ) );
    assertTrue( refused( "SELECT ARRAY['a]', pg_read_file('/etc/passwd'), ']'] AS x", true ).startsWith( "A quote" ) );
  }

  @Test
  void placeholdersAreTheReportsOwnRule() {
    QueryGuard.checkSql( "SELECT CUSTOMERNAME, 'it''s' AS NOTE FROM CUSTOMER_W_TER WHERE TERRITORY = ${REGION}", Set.of( "REGION" ) );
    assertTrue( refused( "SELECT * FROM T WHERE A = ${OTHER}", true ).contains( "not a declared parameter" ) );
    assertTrue( refused( "  ", true ).contains( "Enter a query" ) );
  }

  @Test
  void mdxKeepsItsOwnRules() {
    QueryGuard.checkMdx( "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE Parameter(\"REGION\", STRING, \"EMEA\")", Set.of( "REGION" ) );
    assertTrue( refused( "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE [Markets].[a\\]", false ).contains( "Backslash" ) );
  }
}
