package org.pentaho.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.util.Json;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-90: how a schedule's values reach the engine. */
class ReportBackgroundActionTest {
  private static final JsonNode FILE = Json.parse( "{\"kind\":\"report\",\"title\":\"T\",\"exec\":{\"query\":{\"domain\":\"d\",\"model\":\"m\","
    + "\"filters\":[{\"column\":\"STATUS\",\"op\":\"IN\",\"values\":[\"Shipped\"],\"param\":\"f_status\"},"
    + "{\"column\":\"YEAR\",\"op\":\"EQUAL\",\"values\":[],\"param\":\"f_year\"},"
    + "{\"column\":\"LINE\",\"op\":\"EQUAL\",\"values\":[\"Cars\"]}]}}}" );

  @Test
  void scheduleValuesReplaceSavedFilterValues() {
    StudioParams p = StudioParams.parse( "{\"f_status\":[{\"u\":\"On Hold\",\"c\":\"On Hold\"},{\"u\":\"Disputed\",\"c\":\"Disputed\"}]}" );
    JsonNode q = ReportBackgroundAction.withValues( FILE, p ).path( "exec" ).path( "query" );
    // overridden, kept, and the empty unparameterized-by-schedule filter dropped (as on a scheduled run before)
    assertEquals( 2, q.path( "filters" ).size() );
    assertEquals( "[\"On Hold\",\"Disputed\"]", q.path( "filters" ).get( 0 ).path( "values" ).toString() );
    assertEquals( "Cars", q.path( "filters" ).get( 1 ).path( "values" ).get( 0 ).asText() );
    // the original file is untouched
    assertEquals( "Shipped", FILE.path( "exec" ).path( "query" ).path( "filters" ).get( 0 ).path( "values" ).get( 0 ).asText() );
  }

  @Test
  void scheduleValuesBecomeReportParameterValues() {
    StudioParams p = StudioParams.parse( "{\"f_status\":[{\"u\":\"On Hold\",\"c\":\"On Hold\"}],\"unknown\":[\"x\"]}" );
    Map<String, List<String>> v = ReportBackgroundAction.values( FILE, p );
    assertEquals( Map.of( "f_status", List.of( "On Hold" ) ), v );
    assertTrue( ReportBackgroundAction.values( FILE, StudioParams.none() ).isEmpty() );
  }

  @Test
  void offersEveryEngineFormat() {
    ReportBackgroundAction a = new ReportBackgroundAction();
    assertEquals( List.of( "pdf", "xlsx", "rtf", "csv", "html" ), List.of( a.formats() ) );
    assertEquals( "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", a.mimeType( "xlsx" ) );
    assertEquals( "application/pdf", a.mimeType( "pdf" ) );
  }
}
