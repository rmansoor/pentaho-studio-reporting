/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-804: the formulas of Studio Dashboards' metrics on report models are pure functions of their inputs. */
class MetricFormulasTest {
  private static final List<String> IN = List.of( "revenue", "cost" );

  @Test
  void aMarginOverAggregatedInputs() throws Exception {
    assertNull( MetricFormulas.problem( "([revenue] - [cost]) / [revenue]", IN ) );
    List<Double> v = MetricFormulas.evaluate( "=([revenue] - [cost]) / [revenue]", IN,
      List.of( List.of( 200d, 150d ), List.of( 0d, 10d ), Arrays.asList( 100d, null ) ) );
    assertEquals( 0.25, v.get( 0 ), 1e-9 );
    assertNull( v.get( 1 ), "a division by zero gives no value" );
    assertNull( v.get( 2 ), "an input without a value gives no value" );
  }

  @Test
  void logicalAndNumberFunctionsAreAllowed() throws Exception {
    assertNull( MetricFormulas.problem( "IF([revenue] > 0; MAX([cost]; 0) / [revenue]; NA())", IN ) );
    assertNull( MetricFormulas.problem( "ABS(INT([revenue])) + SQRT(POWER([cost]; 2))", IN ) );
    assertEquals( 0.5, MetricFormulas.evaluate( "IF([revenue] > 0; [cost] / [revenue]; 0)", IN, List.of( List.of( 4d, 2d ) ) ).get( 0 ), 1e-9 );
  }

  @Test
  void deniedFunctionsAreRefused() {
    for ( String f : List.of( "ENV(\"username\")", "SINGLEVALUEQUERY(\"q\"; \"c\")", "MULTIVALUEQUERY(\"q\"; \"c\")",
      "RESOURCELOOKUP(\"b\"; \"k\")", "LEN(\"abc\")", "NOW()", "HASCHANGED(\"revenue\")", "REPT(\"x\"; 9)" ) ) {
      java.util.Map<String, Object> why = MetricFormulas.problem( f, IN );
      assertNotNull( why, f );
      assertTrue( String.valueOf( why.get( "message" ) ).contains( "can't be used" ) || String.valueOf( why.get( "message" ) ).startsWith( "Unknown" ),
        f + ": " + why );
    }
    assertThrows( Exception.class, () -> MetricFormulas.evaluate( "ENV(\"roles\")", IN, List.of( List.of( 1d, 2d ) ) ) );
  }

  @Test
  void onlyTheInputsCanBeReferenced() {
    assertNotNull( MetricFormulas.problem( "[revenue] - [salary]", IN ) );
  }

  @Test
  void sizesAreCapped() {
    assertNotNull( MetricFormulas.problem( "[revenue]+" + "1+".repeat( 600 ) + "1", IN ), "too long" );
    List<String> many = new ArrayList<>();
    for ( int i = 0; i < 11; i++ ) {
      many.add( "c" + i );
    }
    assertNotNull( MetricFormulas.problem( "[c0]", many ), "too many inputs" );
    List<List<Object>> rows = new ArrayList<>();
    for ( int i = 0; i <= MetricFormulas.MAX_ROWS; i++ ) {
      rows.add( List.of( 1d, 1d ) );
    }
    assertThrows( Exception.class, () -> MetricFormulas.evaluate( "[revenue]", IN, rows ) );
  }

  @Test
  void theBeanAnswersChecksAndValues() throws Exception {
    MetricFormulaProvider p = new MetricFormulaProvider();
    JsonNode ok = Json.parse( p.apply( "{\"check\":{\"formula\":\"[revenue]-[cost]\",\"inputs\":[\"revenue\",\"cost\"]}}" ) );
    assertTrue( ok.path( "ok" ).asBoolean() );
    JsonNode no = Json.parse( p.apply( "{\"check\":{\"formula\":\"ENV(\\\"roles\\\")\",\"inputs\":[]}}" ) );
    assertFalse( no.path( "ok" ).asBoolean() );
    JsonNode v = Json.parse( p.apply( "{\"evaluate\":{\"formula\":\"[revenue]-[cost]\",\"inputs\":[\"revenue\",\"cost\"],\"rows\":[[5,3],[1,\"x\"]]}}" ) );
    assertEquals( 2.0, v.path( "values" ).get( 0 ).asDouble(), 1e-9 );
    assertTrue( v.path( "values" ).get( 1 ).isNull(), "a value that isn't a number gives no value" );
    assertThrows( IllegalArgumentException.class,
      () -> p.apply( "{\"evaluate\":{\"formula\":\"SINGLEVALUEQUERY(\\\"q\\\";\\\"c\\\")\",\"inputs\":[],\"rows\":[]}}" ) );
  }
}
