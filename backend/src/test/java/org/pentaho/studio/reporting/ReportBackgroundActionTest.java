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

  /** RD-14.5 (CWBA-385): a converted Quick report's schedule prints its .prpt, as its owner; the platform's schedule is unchanged. */
  @Test
  void aConvertedQuickReportsSchedulePrintsTheConvertedReport() throws Exception {
    org.pentaho.reporting.engine.classic.core.ClassicEngineBoot.getInstance().start();
    Map<String, byte[]> files = new java.util.HashMap<>();
    Map<String, Map<String, java.io.Serializable>> meta = new java.util.HashMap<>();
    files.put( org.pentaho.studio.reporting.designer.QuickRedirectTest.XTABLE, "{}".getBytes() );
    files.put( org.pentaho.studio.reporting.designer.QuickRedirectTest.PRPT, org.pentaho.studio.reporting.designer.QuickRedirectTest.converted( "Printed from the prpt" ) );
    org.pentaho.studio.reporting.designer.QuickRedirectTest.link( files, meta );
    ReportBackgroundAction a = new ReportBackgroundAction();
    a.repository = () -> org.pentaho.studio.reporting.designer.QuickRedirectTest.repository( files, meta );
    a.setVarArgs( new java.util.HashMap<>( Map.of( "ActionAdapterQuartzJob-StreamProvider-InputFile", org.pentaho.studio.reporting.designer.QuickRedirectTest.XTABLE ) ) );
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "html", out );
    assertTrue( out.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "Printed from the prpt" ) );
    assertEquals( org.pentaho.studio.reporting.designer.QuickRedirectTest.XTABLE, ReportBackgroundAction.inputPath( a.varArgs() ) );
    assertEquals( null, ReportBackgroundAction.inputPath( Map.of() ) );
  }

  @Test
  void offersEveryEngineFormat() {
    ReportBackgroundAction a = new ReportBackgroundAction();
    assertEquals( List.of( "pdf", "xlsx", "rtf", "csv", "html" ), List.of( a.formats() ) );
    assertEquals( "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", a.mimeType( "xlsx" ) );
    assertEquals( "application/pdf", a.mimeType( "pdf" ) );
  }
}
