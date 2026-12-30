/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** CWBA-1040: a number column without its own format prints as its model field's mask says, as in every tool. */
class ModelFormatsTest {

  static JsonNode report( String columns ) {
    return Json.parse( "{\"domain\":\"d.xmi\",\"model\":\"M\",\"columns\":[" + columns + "]}" );
  }

  @Test
  void aColumnWithoutAFormatTakesItsModelMask() {
    JsonNode file = report( "{\"column\":\"AMOUNT\",\"dataType\":\"NUMERIC\"},{\"column\":\"UNITS\",\"dataType\":\"NUMERIC\"},"
      + "{\"column\":\"REGION\",\"dataType\":\"STRING\"}" );
    JsonNode shown = ReportCompiler.withModelFormats( file, Map.of( "AMOUNT", "#,##0.00", "REGION", "#" ) );
    assertEquals( "#,##0.00", shown.path( "columns" ).get( 0 ).path( "modelFormat" ).asText() );
    assertFalse( shown.path( "columns" ).get( 1 ).has( "modelFormat" ), "no mask: the engine's default stays (25722, 2024)" );
    assertEquals( "#,##0.##", ReportCompiler.summaryFormat( shown.path( "columns" ).get( 1 ), null ) );
    assertFalse( shown.path( "columns" ).get( 2 ).has( "modelFormat" ) );
    assertFalse( file.path( "columns" ).get( 0 ).has( "modelFormat" ), "the saved report is not changed" );
  }

  @Test
  void anAuthorsOwnFormatWins() {
    JsonNode file = report( "{\"column\":\"AMOUNT\",\"dataType\":\"NUMERIC\",\"format\":{\"category\":\"number\",\"decimals\":0}}" );
    JsonNode shown = ReportCompiler.withModelFormats( file, Map.of( "AMOUNT", "#,##0.00" ) );
    assertFalse( shown.path( "columns" ).get( 0 ).has( "modelFormat" ) );
    assertEquals( "#,##0", ReportCompiler.summaryFormat( shown.path( "columns" ).get( 0 ), null ) );
  }

  @Test
  void totalsUseTheSameFormat() {
    JsonNode shown = ReportCompiler.withModelFormats( report( "{\"column\":\"AMOUNT\",\"dataType\":\"NUMERIC\"}" ), Map.of( "AMOUNT", "$#,##0.00" ) );
    assertEquals( "$#,##0.00", ReportCompiler.summaryFormat( shown.path( "columns" ).get( 0 ), null ) );
  }

  @Test
  void aDateMaskIsNotANumberFormat() {
    assertNull( ReportCompiler.numberMask( "yyyy-MM-dd" ) );
    assertNull( ReportCompiler.numberMask( "" ) );
    assertEquals( "#,##0", ReportCompiler.numberMask( "#,##0" ) );
  }

  @Test
  void withoutColumnsNothingChanges() {
    JsonNode file = Json.parse( "{\"domain\":\"d.xmi\",\"model\":\"M\"}" );
    assertSame( file, ReportCompiler.withModelFormats( file, Map.of() ) );
  }
}
