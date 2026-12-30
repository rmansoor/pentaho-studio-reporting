/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.util.Json;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    files.put( com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE, "{}".getBytes() );
    files.put( com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.PRPT, com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.converted( "Printed from the prpt" ) );
    com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.link( files, meta );
    ReportBackgroundAction a = new ReportBackgroundAction();
    a.repository = () -> com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.repository( files, meta );
    a.setVarArgs( new java.util.HashMap<>( Map.of( "ActionAdapterQuartzJob-StreamProvider-InputFile", com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE ) ) );
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "html", out );
    assertTrue( out.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "Printed from the prpt" ) );
    assertEquals( com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE, ReportBackgroundAction.inputPath( a.varArgs() ) );
    assertEquals( null, ReportBackgroundAction.inputPath( Map.of() ) );
  }

  /**
   * CWBA-1011: an opted-in schedule's paragraph goes into the email; a failure only skips it. This converted report's
   * header is free-form (the engine's default), where the paragraph would overlap the title, so it isn't put in the file.
   */
  @Test
  void anOptedInSchedulesSummaryGoesInTheEmail() throws Exception {
    org.pentaho.reporting.engine.classic.core.ClassicEngineBoot.getInstance().start();
    Map<String, byte[]> files = new java.util.HashMap<>();
    Map<String, Map<String, java.io.Serializable>> meta = new java.util.HashMap<>();
    files.put( com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE, "{}".getBytes() );
    files.put( com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.PRPT, com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.converted( "Printed from the prpt" ) );
    com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.link( files, meta );
    List<String> seen = new java.util.ArrayList<>();
    ReportBackgroundAction a = new ReportBackgroundAction();
    a.repository = () -> com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.repository( files, meta );
    a.owner = () -> "suzy";
    List<String> kept = new java.util.ArrayList<>();
    a.notes = ( params, label, text ) -> kept.add( params.get( "lineage-id" ) + "|" + label + "|" + text );
    a.summaries = ( day, lineage, who, path, t ) -> {
      seen.add( lineage + " " + who + " " + path );
      return new com.crosswalkdata.studio.reporting.assistant.SummaryRun.Paragraph( "Summary written by the AI assistant (Dec 25, 2026)", "Sales <b>rose</b> by $5." );
    };
    a.setVarArgs( new java.util.HashMap<>( Map.of( "ActionAdapterQuartzJob-StreamProvider-InputFile", com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE,
      "lineage-id", "L1", "_SCH_EMAIL_MESSAGE", "Here is the report." ) ) );
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "html", out );
    String html = out.toString( java.nio.charset.StandardCharsets.UTF_8 );
    assertEquals( List.of( "L1 suzy " + com.crosswalkdata.studio.reporting.designer.QuickRedirectTest.XTABLE ), seen );
    assertTrue( html.contains( "Printed from the prpt" ) );
    assertFalse( html.contains( "Summary written" ), "not over a free-form header" );
    assertEquals( "Here is the report.\n\nSummary written by the AI assistant (Dec 25, 2026): Sales <b>rose</b> by $5.", a.varArgs().get( "_SCH_EMAIL_MESSAGE" ) );
    assertEquals( List.of( "L1|Summary written by the AI assistant (Dec 25, 2026)|Sales <b>rose</b> by $5." ), kept, "CWBA-1028: for the Schedules page" );
    kept.clear();
    a.summaries = ( day, lineage, who, path, t ) -> null;
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "html", new java.io.ByteArrayOutputStream() );
    assertEquals( List.of( "L1|null|null" ), kept, "no summary any more: the old note goes" );
    kept.clear();

    a.summaries = ( day, lineage, who, path, t ) -> {
      throw new IllegalStateException( "boom" );
    };
    out.reset();
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "html", out );
    assertTrue( out.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "Printed from the prpt" ), "still delivered" );

    a.summaries = ( day, lineage, who, path, t ) -> {
      throw new AssertionError( "not asked without a lineage" );
    };
    a.varArgs().remove( "lineage-id" );
    out.reset();
    a.render( FILE, null, StudioParams.parse( "{\"f_year\":[\"2025\"]}" ), "csv", out );
  }

  /** CWBA-1011: in a header that stacks its content, the paragraph is first on page 1, as plain text, and not in CSV. */
  @Test
  void theSummaryIsAboveTheTitleInAStackedHeaderAndNotInCsv() throws Exception {
    org.pentaho.reporting.engine.classic.core.ClassicEngineBoot.getInstance().start();
    org.pentaho.reporting.engine.classic.core.MasterReport r = new org.pentaho.reporting.engine.classic.core.MasterReport();
    r.getReportHeader().getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.BandStyleKeys.LAYOUT,
      org.pentaho.reporting.engine.classic.core.style.BandStyleKeys.LAYOUT_BLOCK );
    org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory title = new org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory();
    title.setText( "Weekly sales" );
    r.getReportHeader().addElement( title.createElement() );
    assertTrue( com.crosswalkdata.studio.reporting.prd.ReportCompiler.addSummary( r, "Summary written by the AI assistant (Dec 25, 2026)", "Sales <b>rose</b> by $5." ) );
    java.io.ByteArrayOutputStream html = new java.io.ByteArrayOutputStream();
    com.crosswalkdata.studio.reporting.prd.ReportOutput.write( r, "html", html );
    String h = html.toString( java.nio.charset.StandardCharsets.UTF_8 );
    assertTrue( h.contains( "Summary written by the AI assistant" ), h );
    assertTrue( h.contains( "Sales &lt;b&gt;rose&lt;/b&gt; by $5." ), "plain text, never markup" );
    assertTrue( h.indexOf( "Summary written" ) < h.indexOf( "Weekly sales" ) );
    java.io.ByteArrayOutputStream csv = new java.io.ByteArrayOutputStream();
    com.crosswalkdata.studio.reporting.prd.ReportOutput.write( r, "csv", csv );
    assertFalse( csv.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "Summary written" ) );

    // a free-form header with content is left alone
    org.pentaho.reporting.engine.classic.core.MasterReport canvas = new org.pentaho.reporting.engine.classic.core.MasterReport();
    canvas.getReportHeader().addElement( title.createElement() );
    assertFalse( com.crosswalkdata.studio.reporting.prd.ReportCompiler.addSummary( canvas, "label", "text" ) );
    assertEquals( 1, canvas.getReportHeader().getElementCount() );
  }

  @Test
  void offersEveryEngineFormat() {
    ReportBackgroundAction a = new ReportBackgroundAction();
    assertEquals( List.of( "pdf", "xlsx", "rtf", "csv", "html" ), List.of( a.formats() ) );
    assertEquals( "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", a.mimeType( "xlsx" ) );
    assertEquals( "application/pdf", a.mimeType( "pdf" ) );
  }
}
