/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import com.crosswalkdata.studio.reporting.prd.ReportCompiler;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-522: the grand total of an average or a distinct count is the database's own figure over the report's rows,
 * asked for with the report's filters and values; the engine shows none of its own for them.
 */
class ExactTotalsTest {
  private final Function<JsonNode, Map<String, Object>> run = ReportExecutor.runTotals;
  private final List<JsonNode> asked = new ArrayList<>();

  @AfterEach
  void restore() {
    ReportExecutor.runTotals = run;
  }

  private static List<JsonNode> columns( String json ) {
    List<JsonNode> out = new ArrayList<>();
    Json.parse( json ).forEach( out::add );
    return out;
  }

  private static final String COLUMNS = "["
    + "{\"column\":\"SEGMENT\",\"aggregation\":\"NONE\",\"summary\":\"NONE\"},"
    + "{\"column\":\"HEALTH\",\"aggregation\":\"AVERAGE\",\"summary\":\"AVERAGE\"},"
    + "{\"column\":\"OWNER\",\"aggregation\":\"COUNT_DISTINCT\",\"summary\":\"COUNT_DISTINCT\"},"
    + "{\"column\":\"MRR\",\"aggregation\":\"SUM\",\"summary\":\"SUM\"},"
    + "{\"column\":\"HEALTH\",\"aggregation\":\"AVERAGE\",\"summary\":\"MINIMUM\"}]";

  private static final String QUERY = "{\"domain\":\"saas.xmi\",\"model\":\"BV_ACCOUNTS\",\"distinct\":true,\"limit\":5000,"
    + "\"columns\":[{\"column\":\"SEGMENT\",\"aggregation\":\"NONE\"},{\"column\":\"HEALTH\",\"aggregation\":\"AVERAGE\"}],"
    + "\"filters\":[{\"column\":\"STATUS\",\"op\":\"EQUAL\",\"values\":[\"Active\"],\"combine\":\"AND\",\"param\":\"f\"}],"
    + "\"sorts\":[{\"column\":\"SEGMENT\",\"aggregation\":\"NONE\",\"dir\":\"ASC\"}]}";

  @Test
  void theDatabaseWorksOutAveragesAndDistinctCountsOverTheSameRows() {
    ReportExecutor.runTotals = q -> {
      asked.add( q );
      return Map.of( "rows", List.of( List.<Object>of( 53.4, 9 ) ) );
    };
    Map<String, Object> exact = ReportExecutor.exactTotals( columns( COLUMNS ), Json.parse( QUERY ) );
    assertEquals( Map.of( "HEALTH|AVERAGE", 53.4, "OWNER|COUNT_DISTINCT", 9 ), exact );
    assertEquals( 1, asked.size() );
    JsonNode q = asked.get( 0 );
    assertEquals( Json.parse( "[{\"column\":\"HEALTH\",\"aggregation\":\"AVERAGE\"},{\"column\":\"OWNER\",\"aggregation\":\"COUNT_DISTINCT\"}]" ),
      q.get( "columns" ) );
    assertEquals( Json.parse( QUERY ).get( "filters" ), q.get( "filters" ) ); // the same rows
    assertEquals( 0, q.get( "sorts" ).size() );
    assertFalse( q.get( "distinct" ).asBoolean() );
  }

  @Test
  void noneOverOtherRowsNorWithoutAnyToWorkOut() {
    ReportExecutor.runTotals = q -> {
      asked.add( q );
      return Map.of( "rows", List.of() );
    };
    String having = QUERY.replace( "\"param\":\"f\"}", "\"param\":\"f\"},{\"column\":\"HEALTH\",\"op\":\"GT\",\"values\":[\"50\"],\"aggregation\":\"AVERAGE\"}" );
    assertTrue( ReportExecutor.exactTotals( columns( COLUMNS ), Json.parse( having ) ).isEmpty() );
    assertTrue( ReportExecutor.exactTotals( columns( COLUMNS ), null ).isEmpty() ); // a source query
    assertTrue( ReportExecutor.exactTotals( columns( "[{\"column\":\"MRR\",\"aggregation\":\"SUM\",\"summary\":\"SUM\"}]" ), Json.parse( QUERY ) ).isEmpty() );
    assertTrue( asked.isEmpty() );
    assertTrue( ReportExecutor.exactTotals( columns( COLUMNS ), Json.parse( QUERY ) ).isEmpty() ); // no row back
  }

  @Test
  void theEngineAddsNoFigureOfItsOwnForThem() {
    List<JsonNode> c = columns( COLUMNS );
    assertTrue( ReportCompiler.exactTotal( c.get( 1 ) ) );
    assertTrue( ReportCompiler.exactTotal( c.get( 2 ) ) );
    assertFalse( ReportCompiler.exactTotal( c.get( 3 ) ) );
    assertFalse( ReportCompiler.exactTotal( c.get( 4 ) ) );
    assertEquals( "NONE", ReportCompiler.shownSummary( c.get( 1 ) ) );
    assertEquals( "NONE", ReportCompiler.shownSummary( c.get( 2 ) ) );
    assertEquals( "SUM", ReportCompiler.shownSummary( c.get( 3 ) ) );
    assertEquals( "MINIMUM", ReportCompiler.shownSummary( c.get( 4 ) ) );
  }
}
