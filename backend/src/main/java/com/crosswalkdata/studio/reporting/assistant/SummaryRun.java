/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.studio.render.TableData;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.common.ai.Providers;
import com.crosswalkdata.studio.reporting.sources.Access;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One scheduled run's summary (CWBA-1011), decided at the run: the schedule must still be on the administrators' list
 * for the same owner and report (otherwise it is taken off it), the assistant on with a provider, the owner still an
 * author, and today's server-wide cap not reached. The run's own table gives the figures; nothing else is queried.
 * Whatever happens, the report is delivered: at worst with a one-line "skipped" note instead of the paragraph.
 */
public final class SummaryRun {
  private static final Log LOG = LogFactory.getLog( SummaryRun.class );
  static final int TIMEOUT_SECONDS = 20;
  static final SummaryStore STORE = new SummaryStore();

  /** What the run puts at the top of the report and in the email: a label and text, or a skipped note; null for nothing. */
  public record Paragraph( String label, String text ) {
  }

  final SummaryStore store;
  final AssistantSettings settings;
  final ReportAssistantResource.Shared shared;
  final Function<AiSettings, ReportAssistant.Model> models;
  final BooleanSupplier author;
  final AssistantAudit audit;
  final Supplier<LocalDate> today;
  final Locale locale;

  SummaryRun( SummaryStore store, AssistantSettings settings, ReportAssistantResource.Shared shared, Function<AiSettings, ReportAssistant.Model> models,
              BooleanSupplier author, AssistantAudit audit, Supplier<LocalDate> today, Locale locale ) {
    this.store = store;
    this.settings = settings;
    this.shared = shared;
    this.models = models;
    this.author = author;
    this.audit = audit;
    this.today = today;
    this.locale = locale;
  }

  /** The server's: the shared provider, the owner's session, the assistant's audit, the server's language. */
  public static SummaryRun server( LocalDate today ) {
    return new SummaryRun( STORE, new AssistantSettings(), ReportAssistantResource.SHARED_STORE::read,
      s -> new SharedModel( Providers.open( s ) ), Access::isAuthor, ReportAssistantResource.AUDIT, () -> today, Locale.getDefault() );
  }

  /** The schedule's lineage id, as the scheduler puts it among a run's values. */
  public static String lineage( Map<String, Object> jobParams ) {
    Object v = jobParams == null ? null : jobParams.get( "lineage-id" );
    return v == null ? null : String.valueOf( v );
  }

  /**
   * The paragraph for this run of the schedule {@code lineage} by {@code owner} on {@code path}, or null when the
   * schedule isn't opted in (or no longer is, for this owner and report).
   */
  public Paragraph run( String lineage, String owner, String path, TableData t ) {
    return run( lineage, owner, path, groupNames -> ScheduledSummary.figures( t, groupNames ) );
  }

  /**
   * The same for a run whose figures come from elsewhere (CWBA-1017: a .prpt's footers): {@code figures} gets whether
   * group names may be sent, and answers null when the report prints no totals.
   */
  public Paragraph run( String lineage, String owner, String path, java.util.function.Function<Boolean, JsonNode> figuresOf ) {
    SummaryStore.Entry e = store.find( lineage );
    if ( e == null ) {
      return null;
    }
    String request = "scheduled summary " + lineage;
    if ( !e.owner().equals( owner ) || !e.path().equals( path ) ) {
      // consent was given for another owner or report: it doesn't carry over
      try {
        store.drop( lineage );
      } catch ( Exception ex ) {
        LOG.warn( "Scheduled summary: couldn't take " + lineage + " off the list: " + ex.getMessage() );
      }
      audit.record( owner, path, request, "refused", "schedule changed owner or report; taken off the list", 0, 0, 0, null );
      return null;
    }
    if ( !settings.read().enabled() ) {
      audit.record( owner, path, request, "off", null, 0, 0, 0, null );
      return skipped( ScheduledSummary.Skip.OFF );
    }
    AiSettings ai;
    try {
      ai = shared.read();
    } catch ( Exception ex ) {
      ai = null;
    }
    if ( ai == null || !ai.ready() ) {
      audit.record( owner, path, request, "off", "no AI provider", 0, 0, 0, null );
      return skipped( ScheduledSummary.Skip.OFF );
    }
    String provider = ai.provider() + ( ai.model() == null ? "" : "/" + ai.model() );
    if ( !author.getAsBoolean() ) {
      audit.record( owner, path, request, "refused", "not an author", 0, 0, 0, provider );
      return skipped( ScheduledSummary.Skip.OWNER );
    }
    JsonNode figures = figuresOf.apply( e.groupNames() );
    if ( figures == null || figures.path( "totals" ).isEmpty() ) {
      audit.record( owner, path, request, "refused", "no totals in the report", 0, 0, 0, provider );
      return skipped( ScheduledSummary.Skip.NO_TOTALS );
    }
    JsonNode previous = store.previous( lineage );
    try {
      store.remember( lineage, figures );
    } catch ( Exception ex ) {
      LOG.warn( "Scheduled summary: couldn't keep the figures of " + lineage + ": " + ex.getMessage() );
    }
    try {
      if ( !store.take( today.get().toString() ) ) {
        audit.record( owner, path, request, "over-quota", "daily cap of " + store.dailyCap(), 0, 0, 0, provider );
        return skipped( ScheduledSummary.Skip.CAP );
      }
    } catch ( Exception ex ) {
      audit.record( owner, path, request, "error", ex.getMessage(), 0, 0, 0, provider );
      return skipped( ScheduledSummary.Skip.FAILED );
    }
    ReportAssistant.Model model = models.apply( ai );
    FutureTask<ScheduledSummary.Result> f = new FutureTask<>( () -> ScheduledSummary.write( model, figures, previous, locale ) );
    Thread worker = new Thread( f, "studio-reporting-summary" );
    worker.setDaemon( true );
    worker.start();
    ScheduledSummary.Result r;
    try {
      r = f.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );
    } catch ( TimeoutException ex ) {
      f.cancel( true );
      audit.record( owner, path, request, "error", "timed out", 1, 0, 0, provider );
      return skipped( ScheduledSummary.Skip.FAILED );
    } catch ( ExecutionException | InterruptedException ex ) {
      Throwable cause = ex instanceof ExecutionException ? ex.getCause() : ex;
      audit.record( owner, path, request, "error", String.valueOf( cause.getMessage() ), 1, 0, 0, provider );
      LOG.warn( "Scheduled summary for " + path + " failed: " + ReportAssistant.cap( String.valueOf( cause.getMessage() ), 300 ) );
      return skipped( ScheduledSummary.Skip.FAILED );
    }
    audit.record( owner, path, request, r.outcome(), r.detail(), r.calls(), r.in(), r.out(), provider );
    if ( !r.written() ) {
      return skipped( r.detail() != null && r.detail().startsWith( "number" ) ? ScheduledSummary.Skip.NUMBER : ScheduledSummary.Skip.FAILED );
    }
    return new Paragraph( ScheduledSummary.label( locale, today.get() ), r.text() );
  }

  private Paragraph skipped( ScheduledSummary.Skip why ) {
    return new Paragraph( null, ScheduledSummary.skipped( locale, why ) );
  }
}
