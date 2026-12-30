/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.event.ReportEvent;
import org.pentaho.reporting.engine.classic.core.function.AbstractFunction;
import org.pentaho.studio.common.ScheduleClock;
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * CWBA-1017: scheduled summaries for .prpt schedules, called by the reporting plugin's scheduled action around its one
 * render (bean {@code studio-reporting.scheduledSummary}). Before the render it adds a function that reads the values of
 * the fields printed in the report footer (and, only for schedules allowed group names, in the first grouping's footer,
 * with the group's name) as the report finishes; detail rows are never read. After the render, the figures go through
 * the same opt-in, owner checks, daily cap, audit and number check as a Quick schedule's ({@link SummaryRun}), and the
 * answer is a line for the email. The output file isn't changed.
 */
public class PrptSummary implements Function<Map<String, Object>, Map<String, Object>> {
  private static final Log LOG = LogFactory.getLog( PrptSummary.class );
  static final String INPUT_FILE = "ActionAdapterQuartzJob-StreamProvider-InputFile";

  /** What the render collected: shared by every copy the engine makes of the function. */
  static final class Figures {
    final Map<String, Object> totals = new LinkedHashMap<>();
    final Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
  }

  /** A printed field: its name, and the format string it is shown with (or null). */
  record Printed( String field, String format ) {
  }

  /** Reads the footers' printed values as the engine finishes the report and each outermost group. */
  public static final class FooterFigures extends AbstractFunction {
    private final transient Figures out;
    private final List<Printed> reportFooter;
    private final List<Printed> groupFooter;
    private final List<String> groupFields;

    FooterFigures( Figures out, List<Printed> reportFooter, List<Printed> groupFooter, List<String> groupFields ) {
      this.out = out;
      this.reportFooter = reportFooter;
      this.groupFooter = groupFooter;
      this.groupFields = groupFields;
      setName( "studio-scheduled-summary-" + Integer.toHexString( System.identityHashCode( out ) ) );
    }

    @Override
    public void reportDone( ReportEvent event ) {
      for ( Printed p : reportFooter ) {
        out.totals.put( p.field(), event.getDataRow().get( p.field() ) );
      }
    }

    @Override
    public void groupFinished( ReportEvent event ) {
      // the outermost group only; a prepare run and the real run both pass here, so the name is the key
      if ( groupFields.isEmpty() || groupFooter.isEmpty() || event.getState().getCurrentGroupIndex() != 0 ) {
        return;
      }
      StringBuilder name = new StringBuilder();
      for ( String f : groupFields ) {
        Object v = event.getDataRow().get( f );
        name.append( name.length() > 0 ? "  ·  " : "" ).append( f ).append( ": " ).append( v == null ? "(empty)" : v );
      }
      Map<String, Object> values = new LinkedHashMap<>();
      for ( Printed p : groupFooter ) {
        values.put( p.field(), event.getDataRow().get( p.field() ) );
      }
      out.groups.put( name.toString(), values );
    }

    @Override
    public Object getValue() {
      return null;
    }
  }

  /** The fields printed in a band and the bands inside it. */
  static List<Printed> printed( Band band ) {
    List<Printed> out = new ArrayList<>();
    if ( band == null ) {
      return out;
    }
    for ( Element e : band.getElementArray() ) {
      if ( e instanceof Band b ) {
        out.addAll( printed( b ) );
        continue;
      }
      Object field = e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD );
      if ( field instanceof String f && !f.isBlank() && out.stream().noneMatch( p -> p.field().equals( f ) ) ) {
        Object format = e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING );
        out.add( new Printed( f, format instanceof String s && !s.isBlank() ? s : null ) );
      }
    }
    return out;
  }

  /** The value as the element shows it (its number format), or as written when it has none. */
  static String shown( BigDecimal v, String format, Locale locale ) {
    if ( format != null ) {
      try {
        DecimalFormat f = new DecimalFormat( format, DecimalFormatSymbols.getInstance( locale ) );
        return f.format( v );
      } catch ( IllegalArgumentException e ) {
        // not a number format
      }
    }
    return v.stripTrailingZeros().toPlainString();
  }

  /** One run: the report and what was added to it. */
  static final class Run {
    final MasterReport report;
    final FooterFigures function;
    final Figures figures;
    final List<Printed> reportFooter;
    final List<Printed> groupFooter;

    Run( MasterReport report, FooterFigures function, Figures figures, List<Printed> reportFooter, List<Printed> groupFooter ) {
      this.report = report;
      this.function = function;
      this.figures = figures;
      this.reportFooter = reportFooter;
      this.groupFooter = groupFooter;
    }
  }

  final SummaryStore store;
  final Function<java.time.LocalDate, SummaryRun> runs;
  final Locale locale;

  public PrptSummary() {
    this( SummaryRun.STORE, SummaryRun::server, Locale.getDefault() );
  }

  /** The Schedules page note (CWBA-1028). */
  com.crosswalkdata.studio.reporting.ReportBackgroundAction.SummaryNotes notes = org.pentaho.studio.common.ScheduleNotes::summary;

  PrptSummary( SummaryStore store, Function<java.time.LocalDate, SummaryRun> runs, Locale locale ) {
    this.store = store;
    this.runs = runs;
    this.locale = locale;
  }

  @Override
  @SuppressWarnings( "unchecked" )
  public Map<String, Object> apply( Map<String, Object> in ) {
    Map<String, Object> params = in.get( "params" ) instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    return "before".equals( in.get( "phase" ) ) ? before( in.get( "report" ), params )
      : "after".equals( in.get( "phase" ) ) ? after( in.get( "run" ), params, Boolean.TRUE.equals( in.get( "ok" ) ) ) : null;
  }

  /** Adds the function when this schedule is opted in; null otherwise (nothing to do, nothing recorded). */
  Map<String, Object> before( Object reportObject, Map<String, Object> params ) {
    String lineage = SummaryRun.lineage( params );
    if ( lineage != null && store.find( lineage ) == null ) {
      notes.keep( params, null, null ); // no summary any more: take the last one off the Schedules page
    }
    if ( !( reportObject instanceof MasterReport report ) || lineage == null || store.find( lineage ) == null ) {
      return null;
    }
    List<Printed> footer = printed( report.getReportFooter() );
    List<Printed> groupFooter = new ArrayList<>();
    List<String> groupFields = new ArrayList<>();
    Group root = report.getRootGroup();
    if ( root instanceof RelationalGroup g && !g.getFields().isEmpty() ) {
      groupFields.addAll( g.getFields() );
      groupFooter.addAll( printed( g.getFooter() ) );
    }
    Figures figures = new Figures();
    FooterFigures f = new FooterFigures( figures, footer, groupFooter, groupFields );
    report.addExpression( f );
    Map<String, Object> out = new HashMap<>();
    out.put( "run", new Run( report, f, figures, footer, groupFooter ) );
    out.put( "skipped", ScheduledSummary.skipped( locale, ScheduledSummary.Skip.FAILED ) );
    return out;
  }

  /** Takes the function away again, and asks for the summary when the render went through. */
  Map<String, Object> after( Object runObject, Map<String, Object> params, boolean ok ) {
    if ( !( runObject instanceof Run run ) ) {
      return null;
    }
    try {
      run.report.removeExpression( run.function );
    } catch ( RuntimeException e ) {
      LOG.warn( "Scheduled summary: couldn't take the collecting function off the report: " + e );
    }
    if ( !ok ) {
      notes.keep( params, null, null ); // the run failed: its own message says so, and the last summary is old
      return null;
    }
    IPentahoSession session = PentahoSessionHolder.getSession();
    String owner = session == null ? null : session.getName();
    Object path = params.get( INPUT_FILE );
    if ( owner == null || path == null ) {
      return null;
    }
    String title = run.report.getTitle() != null && !run.report.getTitle().isBlank() ? run.report.getTitle() : run.report.getName();
    SummaryRun.Paragraph p = runs.apply( ScheduleClock.today( params ) ).run( SummaryRun.lineage( params ), owner, String.valueOf( path ),
      groupNames -> figures( title, run, groupNames, locale ) );
    notes.keep( params, p == null ? null : p.label(), p == null ? null : p.text() );
    if ( p == null ) {
      return null;
    }
    Map<String, Object> out = new HashMap<>();
    out.put( "email", p.label() == null ? p.text() : p.label() + ": " + p.text() );
    return out;
  }

  /**
   * {@code {title, totals: [{name, value, shown}], groups: [{name, totals}]}} as {@link ScheduledSummary#figures} makes
   * for a Quick report, from the footers' numbers; null when the report footer prints no number.
   */
  static JsonNode figures( String title, Run run, boolean groupNames, Locale locale ) {
    ObjectNode out = Json.MAPPER.createObjectNode();
    out.put( "title", title == null ? "" : title );
    ArrayNode totals = out.putArray( "totals" );
    Map<String, String> formats = new HashMap<>();
    run.reportFooter.forEach( p -> formats.put( p.field(), p.format() ) );
    run.groupFooter.forEach( p -> formats.putIfAbsent( p.field(), p.format() ) );
    run.figures.totals.forEach( ( field, v ) -> {
      BigDecimal d = decimal( v );
      if ( d != null ) {
        totals.addObject().put( "name", field ).put( "value", d ).put( "shown", shown( d, formats.get( field ), locale ) );
      }
    } );
    if ( totals.isEmpty() ) {
      return null;
    }
    if ( groupNames && !run.figures.groups.isEmpty() ) {
      String first = run.groupFooter.isEmpty() ? null : run.groupFooter.get( 0 ).field();
      ArrayNode gs = out.putArray( "groups" );
      run.figures.groups.entrySet().stream()
        .filter( e -> e.getValue().values().stream().anyMatch( v -> decimal( v ) != null ) )
        .sorted( ( a, b ) -> Double.compare( size( b.getValue().get( first ) ), size( a.getValue().get( first ) ) ) )
        .limit( ScheduledSummary.MAX_GROUPS )
        .forEach( e -> {
          ObjectNode g = gs.addObject().put( "name", e.getKey() );
          ArrayNode gt = g.putArray( "totals" );
          e.getValue().forEach( ( field, v ) -> {
            BigDecimal d = decimal( v );
            if ( d != null ) {
              gt.addObject().put( "name", field ).put( "value", d ).put( "shown", shown( d, formats.get( field ), locale ) );
            }
          } );
        } );
    }
    return out;
  }

  /** A finite number as a decimal, or null. */
  static BigDecimal decimal( Object v ) {
    if ( !( v instanceof Number n ) ) {
      return null;
    }
    try {
      return n instanceof BigDecimal b ? b : new BigDecimal( n.toString() );
    } catch ( NumberFormatException e ) {
      return null; // NaN or infinite
    }
  }

  private static double size( Object v ) {
    return v instanceof Number n ? Math.abs( n.doubleValue() ) : -1;
  }
}
