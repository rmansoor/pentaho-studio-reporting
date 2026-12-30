/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.util.Json;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-103: prompt formula defaults and validation. */
class PromptRulesTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static JsonNode file( String prompt, String dataType ) {
    return Json.parse( "{\"filters\":[{\"id\":\"f1\",\"column\":\"D\",\"caption\":\"Order date\",\"dataType\":\"" + dataType + "\",\"op\":\"GTE\",\"values\":[\"2004-01-01\"],"
      + "\"prompt\":" + prompt + "}]}" );
  }

  @Test
  void formulaDefaultEvaluatesAtRunTime() {
    JsonNode f = file( "{\"label\":\"From\",\"control\":\"date\",\"defaultFormula\":\"DATE(YEAR(TODAY());MONTH(TODAY());1)\"}", "DATE" );
    Map<String, List<String>> v = PromptRules.resolve( f, Map.of() );
    assertEquals( List.of( LocalDate.now().withDayOfMonth( 1 ).toString() ), v.get( "f1" ), "first day of the current month" );
    // a value for this run wins over the default
    assertEquals( List.of( "2004-03-01" ), PromptRules.resolve( f, Map.of( "f1", List.of( "2004-03-01" ) ) ).get( "f1" ) );
    assertEquals( List.of( "APAC", "EMEA" ), PromptRules.evaluate( "{\"APAC\"; \"EMEA\"}", "", "STRING" ) );
    assertEquals( List.of( "42" ), PromptRules.evaluate( "=40+2", "", "NUMERIC" ) );
    assertThrows( Json.BadRequest.class, () -> PromptRules.evaluate( "DATE(2024;", "date", "DATE" ) );
  }

  @Test
  void invalidDatesAreRejectedWithAMessage() {
    JsonNode f = file( "{\"label\":\"From\",\"control\":\"date\"}", "DATE" );
    Json.BadRequest e = assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( f, Map.of( "f1", List.of( "2004-02-30" ) ) ) );
    assertEquals( "From: '2004-02-30' is not a valid date (yyyy-mm-dd)", e.getMessage() );
    assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( f, Map.of( "f1", List.of( "tomorrow" ) ) ) );
    assertFalse( MqlFormula.validDate( "2004-13-01" ) );
    assertTrue( MqlFormula.validDate( "2004-02-29" ) );
  }

  @Test
  void rulesAndMessages() {
    JsonNode f = file( "{\"label\":\"From\",\"control\":\"date\",\"validation\":{\"required\":true,\"min\":\"2003-01-01\",\"max\":\"2005-12-31\",\"message\":\"Pick a date in 2003-2005\"}}", "DATE" );
    assertEquals( "From: Pick a date in 2003-2005", assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( f, Map.of( "f1", List.of( "2006-01-01" ) ) ) ).getMessage() );
    assertEquals( "From: Pick a date in 2003-2005", assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( f, Map.of( "f1", List.of( "" ) ) ) ).getMessage() );
    PromptRules.resolve( f, Map.of( "f1", List.of( "2004-06-30" ) ) );
    JsonNode n = file( "{\"label\":\"Min qty\",\"validation\":{\"min\":\"1\",\"max\":\"100\"}}", "NUMERIC" );
    assertEquals( "Min qty: '500' must be between 1 and 100", assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( n, Map.of( "f1", List.of( "500" ) ) ) ).getMessage() );
    JsonNode t = file( "{\"label\":\"Code\",\"validation\":{\"pattern\":\"S\\\\d{2}_\\\\d{4}\"}}", "STRING" );
    PromptRules.resolve( t, Map.of( "f1", List.of( "S10_1678" ) ) );
    assertThrows( Json.BadRequest.class, () -> PromptRules.resolve( t, Map.of( "f1", List.of( "nope" ) ) ) );
  }

  @Test
  void runValuesGoIntoTheQueryFilters() {
    JsonNode q = Json.parse( "{\"filters\":[{\"column\":\"T\",\"op\":\"IN\",\"values\":[],\"param\":\"f_region\"},"
      + "{\"column\":\"D\",\"op\":\"GTE\",\"values\":[\"2003-01-01\"],\"param\":\"f_from\"},{\"column\":\"X\",\"op\":\"IS_NULL\",\"values\":[]}]}" );
    JsonNode r = ReportCompiler.withRunValues( q, Map.of( "f_region", List.of( "APAC" ), "f_from", List.of( "2004-01-01" ) ) );
    assertEquals( "APAC", r.path( "filters" ).get( 0 ).path( "values" ).get( 0 ).asText(), "a prompt saved without a value filters when given one" );
    assertEquals( "2004-01-01", r.path( "filters" ).get( 1 ).path( "values" ).get( 0 ).asText() );
    assertEquals( 0, r.path( "filters" ).get( 2 ).path( "values" ).size() );
    assertEquals( 0, q.path( "filters" ).get( 0 ).path( "values" ).size(), "the saved query is not changed" );
  }
}
