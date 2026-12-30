/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Review of #11: /formula/calc is open to report viewers, so its work is bounded. */
class FormulaResourceTest {
  static JsonNode rows( int n, int width ) {
    StringBuilder b = new StringBuilder( "[" );
    for ( int i = 0; i < n; i++ ) {
      b.append( i == 0 ? "" : "," ).append( "[" ).append( "1,".repeat( Math.max( 0, width - 1 ) ) ).append( width > 0 ? "1" : "" ).append( "]" );
    }
    return Json.parse( b.append( "]" ).toString() );
  }

  static JsonNode calcs( int n ) {
    StringBuilder b = new StringBuilder( "[{\"column\":\"A\"}" );
    for ( int i = 0; i < n; i++ ) {
      b.append( ",{\"column\":\"c" ).append( i ).append( "\",\"calc\":{\"kind\":\"formula\",\"formula\":\"[A]\"}}" );
    }
    return Json.parse( b.append( "]" ).toString() );
  }

  @Test
  void limits() {
    assertEquals( 50_000, FormulaResource.MAX_ROWS, "no more rows than a query returns" );
    assertNull( FormulaResource.tooMuch( 1, rows( 3, 1 ), calcs( 2 ) ) );
    assertNotNull( FormulaResource.tooMuch( 501, rows( 1, 1 ), calcs( 1 ) ), "fields" );
    assertNotNull( FormulaResource.tooMuch( 1, rows( 2, 2 ), calcs( 1 ) ), "a row wider than the fields" );
    assertNotNull( FormulaResource.tooMuch( 1, rows( 50_001, 0 ), calcs( 1 ) ), "rows" );
    assertNull( FormulaResource.tooMuch( 1, rows( 50_000, 1 ), calcs( 20 ) ), "a full report with 20 calculated columns" );
    assertNotNull( FormulaResource.tooMuch( 1, rows( 50_000, 1 ), calcs( 21 ) ), "values" );
  }
}
