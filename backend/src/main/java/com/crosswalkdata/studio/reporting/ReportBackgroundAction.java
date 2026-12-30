/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.studio.common.TableBackgroundAction;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.render.TableData;
import com.crosswalkdata.studio.reporting.prd.ReportCompiler;
import com.crosswalkdata.studio.reporting.prd.ReportOutput;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Scheduler / "Run in background" action for .xtable (bean {@code xtable.backgroundExecution}), rendered by the
 * Pentaho Reporting engine (CWBA-90) so scheduled output matches the interactive exports.
 *
 * <ul>
 *   <li>Formats: pdf (default), xlsx, rtf, csv, html, from job parameter "outputFormat" or the file's
 *   options.scheduleFormat.</li>
 *   <li>Per-schedule values ({@code studioParams}) replace the saved values of the matching filters and are also
 *   passed as report-parameter values, exactly like interactive prompt values.</li>
 *   <li>Alerts ({@code studioAlert}) are evaluated by the base class on the report's data (via
 *   {@link ReportExecutor}, with the same values) before anything is rendered; when quiet, nothing is delivered.</li>
 * </ul>
 */
public class ReportBackgroundAction extends TableBackgroundAction {
  @Override
  protected TableData table( JsonNode file, StudioParams params ) {
    return new ReportExecutor().toTable( file, params );
  }

  @Override
  protected String label() {
    return "Studio Reporting";
  }

  @Override
  protected String[] formats() {
    return new String[] { "pdf", "xlsx", "rtf", "csv", "html" };
  }

  @Override
  protected String mimeType( String format ) {
    return ReportOutput.MIME.getOrDefault( format, "application/pdf" );
  }

  @Override
  protected void render( JsonNode file, TableData t, StudioParams params, String format, OutputStream out ) throws Exception {
    // RD-14.5 (CWBA-385): a converted Quick report's schedule prints its .prpt, as its owner, with the same values
    org.pentaho.reporting.engine.classic.core.MasterReport converted = com.crosswalkdata.studio.reporting.designer.QuickRedirect.scheduled(
      repository.get(), inputPath( varArgs() ), values( file, params ) );
    org.pentaho.reporting.engine.classic.core.MasterReport report = converted != null ? converted
      : new ReportCompiler().compile( withValues( file, params ), values( file, params ), alert( t ) );
    summarize( report, t );
    ReportOutput.write( report, format, out );
  }

  /** CWBA-1011: one run's summary, decided as the schedule's owner; swapped in tests. */
  interface Summaries {
    com.crosswalkdata.studio.reporting.assistant.SummaryRun.Paragraph run( java.time.LocalDate day, String lineage, String owner, String path, TableData t );
  }

  Summaries summaries = ( day, lineage, who, path, t ) -> com.crosswalkdata.studio.reporting.assistant.SummaryRun.server( day ).run( lineage, who, path, t );
  java.util.function.Supplier<String> owner = () -> {
    org.pentaho.platform.api.engine.IPentahoSession s = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    return s == null ? null : s.getName();
  };

  /**
   * CWBA-1011: when an administrator opted this schedule in, a short summary of the run's totals at the top of the
   * report and in the email, or a one-line note why there is none. Never stops the report from being delivered.
   */
  /** Where the owner sees the last summary on the Schedules page (CWBA-1028); never fails. */
  public interface SummaryNotes {
    void keep( java.util.Map<String, Object> params, String label, String text );
  }

  SummaryNotes notes = org.pentaho.studio.common.ScheduleNotes::summary;

  void summarize( org.pentaho.reporting.engine.classic.core.MasterReport report, TableData t ) {
    String lineage = com.crosswalkdata.studio.reporting.assistant.SummaryRun.lineage( varArgs() );
    String who = owner.get();
    if ( lineage == null || who == null ) {
      return;
    }
    try {
      com.crosswalkdata.studio.reporting.assistant.SummaryRun.Paragraph p = summaries.run( today(), lineage, who, inputPath( varArgs() ), t );
      if ( p == null ) {
        notes.keep( varArgs(), null, null ); // no summary any more: take the last one off the Schedules page
        return;
      }
      ReportCompiler.addSummary( report, p.label(), p.text() );
      addToEmail( varArgs(), p.label() == null ? p.text() : p.label() + ": " + p.text() );
      notes.keep( varArgs(), p.label(), p.text() );
    } catch ( RuntimeException | LinkageError e ) {
      org.apache.commons.logging.LogFactory.getLog( ReportBackgroundAction.class ).warn(
        "Studio Reporting: the scheduled summary for " + inputPath( varArgs() ) + " was skipped: " + e.getMessage() );
    }
  }

  /** The repository, as the schedule's owner. */
  java.util.function.Supplier<org.pentaho.platform.api.repository2.unified.IUnifiedRepository> repository =
    () -> org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );

  /** The Quick report the schedule runs: the scheduler gives its path among the job's values. */
  static String inputPath( Map<String, Object> jobParams ) {
    Object p = jobParams == null ? null : jobParams.get( "ActionAdapterQuartzJob-StreamProvider-InputFile" );
    return p == null ? null : String.valueOf( p );
  }

  /** The fired alert's line ("Alert: Sales > 1000 ..."), which the base class put in front of the subtitle. */
  public static String alert( TableData t ) {
    String sub = t == null ? null : t.subtitle;
    if ( sub == null || !sub.startsWith( "Alert: " ) ) {
      return null;
    }
    int cut = sub.indexOf( "  ·  " );
    return cut < 0 ? sub : sub.substring( 0, cut );
  }

  /** The file with the schedule's values applied to its saved filters (as the interactive editor sends them). */
  static JsonNode withValues( JsonNode file, StudioParams params ) {
    ObjectNode copy = file.deepCopy();
    ObjectNode exec = (ObjectNode) copy.path( "exec" );
    if ( exec.has( "query" ) ) {
      exec.set( "query", params.applyReport( exec.path( "query" ) ) );
    }
    return copy;
  }

  /** The schedule's values for this report's parameters, as report-parameter values (by filter id). */
  static Map<String, List<String>> values( JsonNode file, StudioParams params ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for ( JsonNode f : file.path( "exec" ).path( "query" ).path( "filters" ) ) {
      String name = f.path( "param" ).asText( null );
      if ( name != null && params.has( name ) ) {
        List<String> vs = new ArrayList<>();
        params.get( name ).forEach( v -> vs.add( v.c ) );
        out.put( name, vs );
      }
    }
    return out;
  }
}
