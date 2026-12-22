package org.pentaho.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.studio.common.TableBackgroundAction;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.render.TableData;
import org.pentaho.studio.reporting.prd.ReportCompiler;
import org.pentaho.studio.reporting.prd.ReportOutput;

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
    org.pentaho.reporting.engine.classic.core.MasterReport converted = org.pentaho.studio.reporting.designer.QuickRedirect.scheduled(
      repository.get(), inputPath( varArgs() ), values( file, params ) );
    if ( converted != null ) {
      ReportOutput.write( converted, format, out );
      return;
    }
    ReportOutput.write( new ReportCompiler().compile( withValues( file, params ), values( file, params ), alert( t ) ), format, out );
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
