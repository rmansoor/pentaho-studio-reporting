/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import org.pentaho.studio.util.Json;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-176: prompt and field values in the title, subtitle and band text. */
class TitleTokensTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private static JsonNode spec( String title, String footerText ) {
    return Json.parse( ReportBandsTest.spec( "{\"title\":true,\"footer\":{\"left\":{\"token\":\"text\",\"text\":" + Json.MAPPER.valueToTree( footerText )
      + "},\"pages\":\"all\"}}" ).toString()
      .replace( "\"title\":\"P&L\"", "\"title\":" + Json.MAPPER.valueToTree( title ) )
      .replace( "\"exec\":{", "\"exec\":{\"params\":[{\"name\":\"f1\",\"label\":\"Status\"}]," )
      .replace( "\"caption\":\"Status\",\"op\":\"IN\",\"values\":[\"Shipped\"]}", "\"caption\":\"Status\",\"op\":\"IN\",\"values\":[\"Shipped\"],\"prompt\":{\"label\":\"Status\"}}" )
      .replace( "\"query\":{\"filters\"", "\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"P\"},{\"column\":\"S\"}],\"filters\"" ) );
  }

  private static MasterReport report( JsonNode spec, Object f1 ) {
    // f1 is a report parameter: the engine reads it live
    ReportBands.Context ctx = ReportBandsTest.ctx( null, null );
    ctx.params = java.util.Set.of( "f1" );
    MasterReport r = ReportBandsTest.report( spec, ctx, 6 );
    DefaultParameterDefinition d = new DefaultParameterDefinition();
    d.addParameterDefinition( new PlainParameter( "f1", String[].class ) );
    r.setParameterDefinition( d );
    if ( f1 != null ) {
      r.getParameterValues().put( "f1", f1 );
    }
    return r;
  }

  @Test
  void titleShowsPromptValuesAndTheFirstRow() throws Exception {
    // the page HTML writes the en dash as an entity
    String p = ReportBandsTest.page( report( spec( "Sales – {prompt:f1} from {field:T}", "Line {field:P}" ), new String[] { "Shipped", "On Hold" } ), 0 ).replace( "&ndash;", "–" );
    assertTrue( p.contains( "Sales – Shipped, On Hold from APAC" ), p );
    // a page footer is printed after the page's rows, so it sees the page's last row
    assertTrue( p.contains( "Line Line 5" ), "footer text with the row's field" );
    String none = ReportBandsTest.page( report( spec( "Sales – {prompt:f1}", "" ), null ), 0 ).replace( "&ndash;", "–" );
    assertTrue( none.contains( "Sales – All" ), "no value: All" );
  }

  @Test
  void unknownTokensAreRejected() {
    Json.BadRequest e = assertThrows( Json.BadRequest.class, () -> report( spec( "Sales – {prompt:nope}", "" ), null ) );
    assertTrue( e.getMessage().contains( "{prompt:nope} is not a prompt" ), e.getMessage() );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{field:NOPE}", "" ), null ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "ok", "{field:NOPE}" ), null ) );
  }

  @Test
  void formulaQuotesLiteralsAndExcelGetsTheRunsValues() {
    assertEquals( "=\"Say \"\"hi\"\" \" & IF(ISBLANK([T]);\"\";TEXT([T]))", TitleTokens.formula( "Say \"hi\" {field:T}", java.util.Set.of(), Map.of() ) );
    // a prompt that is no engine parameter (a date, a text match) gets this run's value written in
    assertEquals( "=\"From \" & \"2004-01-01\"", TitleTokens.formula( "From {prompt:d}", java.util.Set.of(), Map.of( "d", List.of( "2004-01-01" ) ) ) );
    assertEquals( "Sales – Shipped, On Hold (APAC, 1200)", TitleTokens.resolve( "Sales – {prompt:f1} ({field:T}, {field:S})",
      Map.of( "f1", List.of( "Shipped", "On Hold" ) ), f -> "T".equals( f ) ? "APAC" : 1200.0 ) );
    assertEquals( "x All", TitleTokens.resolve( "x {prompt:f1}", Map.of(), f -> null ) );
    assertEquals( List.of( "Shipped" ), TitleTokens.runValues( spec( "t", "" ), Map.of() ).get( "f1" ) );
    assertEquals( List.of( "X" ), TitleTokens.runValues( spec( "t", "" ), Map.of( "f1", List.of( "X" ) ) ).get( "f1" ) );
  }
}
