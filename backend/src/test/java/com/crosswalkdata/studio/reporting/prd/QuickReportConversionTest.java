/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-262: what people read before they convert a Quick report. */
class QuickReportConversionTest {

  /** A report with one filter: its other properties, its prompt (or null) and its saved values. */
  private static JsonNode filtered( String filter, String prompt, String values ) {
    return Json.parse( "{\"kind\":\"report\",\"columns\":[],\"filters\":[{\"id\":\"f1\",\"column\":\"T\",\"caption\":\"Territory\"," + filter
      + ( prompt == null ? "" : ",\"prompt\":" + prompt ) + ",\"values\":" + values + "}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"}],\"filters\":[{\"column\":\"T\",\"param\":\"f1\",\"values\":" + values + "}]}}}" );
  }

  private static final String IN = "\"dataType\":\"STRING\",\"op\":\"IN\"";

  /**
   * The notes, less the column-headings one a report without band settings always gets now that it has a title band
   * (CWBA-827); {@link #aReportWithoutBandSettingsSaysItsHeadingsAreTwice} checks that one.
   */
  private static List<String> notes( JsonNode file ) {
    List<String> notes = new java.util.ArrayList<>( QuickReportConversion.notes( file ) );
    if ( !file.path( "options" ).path( "bands" ).isObject() && notes.size() > 1 ) {
      notes.remove( TWICE );
    }
    return notes;
  }

  private static String only( JsonNode file ) {
    List<String> notes = notes( file );
    assertEquals( 1, notes.size(), notes.toString() );
    return notes.get( 0 );
  }

  private static void none( JsonNode file ) {
    List<String> notes = notes( file );
    assertEquals( file.path( "options" ).path( "bands" ).isObject() ? List.of() : List.of( TWICE ), notes );
  }

  @Test
  void aReportWithoutBandSettingsSaysItsHeadingsAreTwice() {
    assertEquals( List.of( TWICE ), QuickReportConversion.notes( QuickReports.ALL.get( "plain" ) ) );
    assertEquals( List.of(), QuickReportConversion.notes( Json.parse( "{\"columns\":[],\"options\":{\"bands\":{\"title\":false}}}" ) ) );
  }

  @Test
  void aPlainReportKeepsEverything() {
    none( QuickReports.ALL.get( "plain" ) );
    none( QuickReports.ALL.get( "links" ) );
    // a colour scale on a field of the query stays live, one on a calculated column doesn't
    none( QuickReports.ALL.get( "calculated" ) );
  }

  @Test
  void promptsSayWhatTheyLose() {
    none( filtered( IN, null, "[]" ) );
    none( filtered( IN, "{\"label\":\"Region\",\"control\":\"text\"}", "[\"EMEA\"]" ) );
    assertTrue( only( filtered( IN, "{\"label\":\"Region\",\"control\":\"text\"}", "[]" ) ).startsWith( "Prompts without a saved value are left out, with their filters: Region." ) );
    assertEquals( "These prompts ask with a plain box, without a list of choices or checks: Region.", only( filtered( IN, "{\"label\":\"Region\",\"control\":\"dropdown\"}", "[\"EMEA\"]" ) ) );
    // no label: the filter's caption; no control: a list
    assertTrue( only( filtered( IN, "{}", "[\"EMEA\"]" ) ).endsWith( "checks: Territory." ) );
    assertTrue( only( filtered( IN, "{\"control\":\"text\",\"validation\":{\"required\":true}}", "[\"EMEA\"]" ) ).contains( "plain box" ) );
    assertTrue( only( filtered( IN, "{\"control\":\"text\",\"dependsOn\":[\"f0\"]}", "[\"EMEA\"]" ) ).contains( "plain box" ) );
    assertEquals( "These prompts become fixed filters with their saved value: From.",
      only( filtered( "\"dataType\":\"DATE\",\"op\":\"GTE\"", "{\"label\":\"From\",\"control\":\"date\"}", "[\"2004-01-01\"]" ) ) );
    assertTrue( only( filtered( "\"dataType\":\"STRING\",\"op\":\"CONTAINS\"", "{\"control\":\"text\"}", "[\"E\"]" ) ).contains( "fixed filters" ) );
    none( filtered( "\"dataType\":\"DATE\",\"op\":\"IS_NULL\"", "{}", "[]" ) );
    assertEquals( "The default worked out by a formula becomes today's value: Year.",
      only( filtered( "\"dataType\":\"NUMERIC\",\"op\":\"GTE\"", "{\"label\":\"Year\",\"control\":\"text\",\"defaultFormula\":\"YEAR(TODAY())\"}", "[]" ) ) );
  }

  @Test
  void onlyFiltersThatAskBecomeParameters() {
    JsonNode fixed = QuickReportConversion.withoutFilterPrompts( filtered( IN, null, "[\"EMEA\"]" ) ).at( "/exec/query/filters/0" );
    assertEquals( Json.parse( "{\"column\":\"T\",\"values\":[\"EMEA\"]}" ), fixed );
    JsonNode asks = filtered( IN, "{}", "[\"EMEA\"]" );
    assertEquals( asks, QuickReportConversion.withoutFilterPrompts( asks ) );
  }

  @Test
  void whatComesFromTodaysDataOrIsCopiedIsNamed() {
    assertEquals( "Top/bottom formatting on Sales keeps today's cut-offs. It won't follow newer data.", only( QuickReports.ALL.get( "ranked" ) ) );
    assertEquals( "Sub-reports are copied in: Lines. Later changes to the originals don't reach the copies.", only( QuickReports.ALL.get( "master-detail" ) ) );
    assertEquals( List.of( "In the page header and footer, the date and the filters become fixed text from the moment you convert.", TWICE ),
      QuickReportConversion.notes( QuickReports.ALL.get( "grouped" ) ) );
    assertEquals( "In the page header and footer, the user's name becomes fixed text from the moment you convert.",
      only( Json.parse( "{\"columns\":[],\"options\":{\"bands\":{\"title\":false,\"logo\":\"/public/x.png\",\"footer\":{\"left\":{\"token\":\"user\"}}}}}" ) ) );
    assertTrue( QuickReportConversion.notes( Json.parse( "{\"columns\":[],\"options\":{\"bands\":{\"title\":true,\"logo\":\"/public/x.png\"}}}" ) ).get( 0 ).startsWith( "The logo is copied in." ) );
    String calc = "{\"columns\":[{\"id\":\"c\",\"column\":\"calc_c\",\"caption\":\"Margin\",\"dataType\":\"NUMERIC\",\"calc\":{\"kind\":\"formula\",\"formula\":\"%s\"},"
      + "\"rules\":[{\"kind\":\"%s\"}]}],\"exec\":{\"query\":{\"columns\":[{\"column\":\"S\"}]}}}";
    assertTrue( only( Json.parse( String.format( calc, "[S] * 2", "scale" ) ) ).startsWith( "The colour scale or icons on Margin keep the lowest" ) );
    assertEquals( "Calculated columns with an error are left out: Margin.", only( Json.parse( String.format( calc, "[GONE] * 2", "value" ) ) ) );
  }

  private static final String TWICE = "The column headings are there twice: in the report header for page 1, and in the page header for later pages. Change both.";

  @Test
  void whatIsDifferentToEditIsSaid() {
    assertEquals( TWICE, only( QuickReports.ALL.get( "charts" ) ) );
    assertTrue( only( QuickReports.ALL.get( "crosstab" ) ).startsWith( "The crosstab prints as before but can't be changed" ) );
  }

  @Test
  void aSqlReportSaysWhatItsConnectionLoses() {
    assertTrue( only( Json.parse( "{\"columns\":[],\"source\":{\"type\":\"sql\",\"name\":\"SampleData\"}}" ) ).contains( "database account must be read-only" ) );
    none( Json.parse( "{\"columns\":[],\"source\":{\"type\":\"olap\",\"name\":\"SteelWheels\"}}" ) );
  }
}
