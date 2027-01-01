/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.common.ai.AiSettingsStore;
import org.pentaho.studio.common.ai.Providers;
import com.crosswalkdata.studio.reporting.designer.DesignerFieldsResource;
import com.crosswalkdata.studio.reporting.designer.DesignerFormulas;
import com.crosswalkdata.studio.reporting.prd.CalcColumns;
import com.crosswalkdata.studio.reporting.designer.DesignerSqlSchema;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import com.crosswalkdata.studio.reporting.sources.Access;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The report assistant (CWBA-1007): drafts a report from a description, and (CWBA-1008) writes, explains and fixes
 * formulas, for authors, when an administrator has turned it on and an AI provider is set for all assistants. It reads
 * only what the author may read, sends names and descriptions but never data values, and records every request for
 * administrators. Drafts and formulas share one hourly quota.
 */
@Path( "/studio-reporting/api/designer/assistant" )
public class ReportAssistantResource {
  /** Requests one author may make in an hour. */
  static final int HOURLY_LIMIT = 20;
  static final LongSupplier CLOCK = System::currentTimeMillis;
  static final Quota QUOTA = new Quota( HOURLY_LIMIT, CLOCK );
  static final AssistantAudit AUDIT = new AssistantAudit( CLOCK );
  static final AiSettingsStore SHARED_STORE = new AiSettingsStore();

  /** The data the author may use, read in their own session so the server's access rules apply. */
  public interface Data {
    List<Map<String, Object>> readable() throws Exception;

    /** The model's fields, as Quick's {@code GET model} answers them; SecurityException when the author can't read it. */
    JsonNode describe( String domain, String model ) throws Exception;
  }

  /** A report's fields, as the designer reads them for the author from the stored file (CWBA-1008). */
  public interface ReportFields {
    /** {@code {fields: [{name, type, source, label}]}}; a {@link Reply} error when the author can't open the report. */
    JsonNode of( String path ) throws Exception;
  }

  /** The report can't be opened for its fields: the status and message the fields resource gave. */
  static final class NoReport extends Exception {
    final int status;

    NoReport( int status, String message ) {
      super( message );
      this.status = status;
    }
  }

  /** Where the AI provider shared by all assistants comes from (tests give their own). */
  public interface Shared {
    AiSettings read() throws Exception;

    /** Why the shared setting can't be used, or null. */
    default String problem() {
      return null;
    }
  }

  /** A status and a JSON body, turned into a Response at the edge (the tests have no JAX-RS runtime). */
  record Reply( int status, Object body, long retryAfter ) {
    Reply( int status, Object body ) {
      this( status, body, 0 );
    }

    static Reply error( int status, String message ) {
      return new Reply( status, Map.of( "error", message ) );
    }

    /**
     * CWBA-1450: the hourly limit's refusal says in Retry-After (seconds) when the next request is allowed, so the page
     * doesn't retry it as it retries a server that is only busy for a moment (a 429 without Retry-After).
     */
    Map<String, String> headers() {
      return retryAfter > 0 ? Map.of( "Retry-After", String.valueOf( retryAfter ) ) : Map.of();
    }

    Response response() {
      Response r = status == 200 ? Json.ok( body ) : Json.error( status, String.valueOf( ( (Map<?, ?>) body ).get( "error" ) ) );
      Map<String, String> h = headers();
      if ( h.isEmpty() ) {
        return r;
      }
      Response.ResponseBuilder b = Response.fromResponse( r );
      h.forEach( b::header );
      return b.build();
    }
  }

  private final AssistantSettings settings;
  private final Shared shared;
  private final Function<AiSettings, ReportAssistant.Model> models;
  private final Data data;
  private final Supplier<String> user;
  private final BooleanSupplier admin;
  private final BooleanSupplier author;
  private final Quota quota;
  private final AssistantAudit audit;
  private final LongSupplier clock;
  private final ReportFields reportFields;
  private final Supplier<List<String>> functions;
  private final FormulaAssistant.Checker engine;
  /** CWBA-1010: a stored report's SQL source as the author may see it (tests give their own). */
  SqlSource sqlSource = ( path, source ) -> {
    try {
      DesignerSqlSchema.Opened o = DesignerSqlSchema.open( path, source );
      return new SqlOpened( o.tables(), o.parameters(), names -> sql -> DesignerSqlSchema.problem( sql, names, o.tables() ) );
    } catch ( DesignerSqlSchema.Unavailable e ) {
      throw new NoReport( e.status, e.getMessage() );
    }
  };

  /** CWBA-1015: Quick's formula check for a set of field names, and Quick's function names (tests give their own). */
  Function<Set<String>, FormulaAssistant.Checker> quickEngine = names -> f -> CalcColumns.assistantCheck( f, names );
  Supplier<List<String>> quickFunctions = CalcColumns::functionNames;

  /**
   * CWBA-1415: the author's language when the console doesn't send one: the session's locale (tests give their own).
   */
  Supplier<Locale> sessionLocale = ReportAssistantResource::sessionLocale;

  static Locale sessionLocale() {
    try {
      org.pentaho.platform.api.engine.IPentahoSession session = PentahoSessionHolder.getSession();
      return session != null && session.getLocale() != null ? session.getLocale() : LocaleHelper.getLocale();
    } catch ( RuntimeException | LinkageError e ) {
      return Locale.ENGLISH;
    }
  }

  /** The model for {@code ai}, told the author's language: the request's {@code language}, else the session's (CWBA-1415). */
  ReportAssistant.Model model( AiSettings ai, JsonNode in ) {
    String tag = in.path( "language" ).isTextual() ? in.get( "language" ).asText() : null;
    return ReportAssistant.inLanguage( models.apply( ai ), ReportAssistant.language( tag, sessionLocale.get() ) );
  }

  /** A report's SQL source: its tables and columns (no rows), the report's parameters, and the checks for a query. */
  interface SqlSource {
    SqlOpened open( String path, String source ) throws Exception;
  }

  /**
   * A stored report's SQL source: its connection's tables, the saved report's parameter names, and the checks for a
   * query given the parameter names it may use (CWBA-1448: the editor's, when it sends them).
   */
  record SqlOpened( JsonNode tables, List<String> parameters, Function<Set<String>, SqlAssistant.Checker> rules ) {
  }

  /** CWBA-1448: at most this many parameter names from the editor, each at most {@link #MAX_PARAMETER_NAME} characters. */
  static final int MAX_PARAMETERS = 200;
  static final int MAX_PARAMETER_NAME = 100;

  /**
   * The report's parameter names as the editor has them, saved or not ({@code parameters}: names only), or null when the
   * request has none. A name is what {@code ${name}} may hold: no closing brace and no control characters.
   */
  static List<String> editorParameters( JsonNode in ) {
    if ( !in.has( "parameters" ) ) {
      return null;
    }
    JsonNode ps = in.get( "parameters" );
    if ( !ps.isArray() || ps.size() > MAX_PARAMETERS ) {
      throw new IllegalArgumentException( "parameters must be a list of at most " + MAX_PARAMETERS + " parameter names" );
    }
    Set<String> out = new LinkedHashSet<>();
    for ( JsonNode p : ps ) {
      String n = p.isTextual() ? p.asText() : "";
      if ( n.isEmpty() || n.length() > MAX_PARAMETER_NAME || n.indexOf( '}' ) >= 0 || n.chars().anyMatch( Character::isISOControl ) ) {
        throw new IllegalArgumentException( "parameters must be parameter names" );
      }
      out.add( n );
    }
    return List.copyOf( out );
  }

  public ReportAssistantResource() {
    this( new AssistantSettings(), new Shared() {
      @Override
      public AiSettings read() throws Exception {
        return SHARED_STORE.read();
      }

      @Override
      public String problem() {
        return SHARED_STORE.problem();
      }
    }, s -> new SharedModel( Providers.open( s ) ), new Data() {
      @Override
      public List<Map<String, Object>> readable() {
        return new MetadataResource().readableModels();
      }

      @Override
      public JsonNode describe( String domain, String model ) throws Exception {
        return Json.MAPPER.valueToTree( new MetadataResource().describeModel( domain, model ) );
      }
    }, () -> PentahoSessionHolder.getSession().getName(), Access::isAdmin, Access::isAuthor, QUOTA, AUDIT, CLOCK,
      ReportAssistantResource::storedFields, () -> FormulaAssistant.functionNames( DesignerFormulas.functions( Locale.ENGLISH ) ),
      FormulaAssistant.ENGINE );
  }

  /** The stored report's fields, read as the signed-in user, as the formula editor lists them. */
  static JsonNode storedFields( String path ) throws Exception {
    Response r = new DesignerFieldsResource().fields( path, null, null );
    Object e = r.getEntity();
    JsonNode body = e instanceof String t ? Json.parse( t ) : Json.MAPPER.valueToTree( e );
    if ( r.getStatus() != 200 ) {
      throw new NoReport( r.getStatus(), Json.text( body, "error", "The report couldn't be opened" ) );
    }
    return body;
  }

  ReportAssistantResource( AssistantSettings settings, Shared shared, Function<AiSettings, ReportAssistant.Model> models, Data data,
                           Supplier<String> user, BooleanSupplier admin, BooleanSupplier author, Quota quota, AssistantAudit audit,
                           LongSupplier clock ) {
    this( settings, shared, models, data, user, admin, author, quota, audit, clock, path -> {
      throw new NoReport( 404, "No report" );
    }, List::of, FormulaAssistant.ENGINE );
  }

  ReportAssistantResource( AssistantSettings settings, Shared shared, Function<AiSettings, ReportAssistant.Model> models, Data data,
                           Supplier<String> user, BooleanSupplier admin, BooleanSupplier author, Quota quota, AssistantAudit audit,
                           LongSupplier clock, ReportFields reportFields, Supplier<List<String>> functions, FormulaAssistant.Checker engine ) {
    this.reportFields = reportFields;
    this.functions = functions;
    this.engine = engine;
    this.settings = settings;
    this.shared = shared;
    this.models = models;
    this.data = data;
    this.user = user;
    this.admin = admin;
    this.author = author;
    this.quota = quota;
    this.audit = audit;
    this.clock = clock;
  }

  // ------------------------------------------------------------------ status and settings

  /** Whether to offer the assistant: {@code {available, enabled, providerReady, canUse, admin}}. */
  @GET
  @Path( "/status" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response status() {
    return status( true ).response();
  }

  Reply status( boolean unused ) {
    boolean on = settings.read().enabled();
    boolean ready = providerReady();
    boolean can = author.getAsBoolean();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "available", on && ready && can );
    m.put( "enabled", on );
    m.put( "providerReady", ready );
    m.put( "canUse", can );
    // administrators get the assistant's settings and audit in the designer
    m.put( "admin", admin.getAsBoolean() );
    return new Reply( 200, m );
  }

  /** Administrators: the switch and the shared provider's summary (never a key). */
  @GET
  @Path( "/settings" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getSettings() {
    return getSettings( true ).response();
  }

  Reply getSettings( boolean unused ) {
    if ( !admin.getAsBoolean() ) {
      return Reply.error( 403, "Only administrators can see the assistant's settings." );
    }
    AssistantSettings.State s = settings.read();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "enabled", s.enabled() );
    m.put( "updatedBy", s.updatedBy() );
    m.put( "updatedAt", s.updatedAt() );
    Map<String, Object> provider = null;
    String problem = shared.problem();
    try {
      AiSettings a = shared.read();
      provider = a == null ? null : a.summary();
    } catch ( Exception e ) {
      problem = problem == null ? "The AI provider setting couldn't be read." : problem;
    }
    m.put( "provider", provider );
    m.put( "problem", problem );
    return new Reply( 200, m );
  }

  /** Administrators turn the assistant on or off: {@code {enabled}}. */
  @PUT
  @Path( "/settings" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response putSettings( String body ) {
    return putSettings( body, true ).response();
  }

  Reply putSettings( String body, boolean unused ) {
    if ( !admin.getAsBoolean() ) {
      return Reply.error( 403, "Only administrators can turn the assistant on or off." );
    }
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the settings." );
    }
    if ( !in.path( "enabled" ).isBoolean() ) {
      return Reply.error( 400, "Say whether the assistant is on (enabled: true or false)." );
    }
    try {
      boolean on = in.path( "enabled" ).asBoolean();
      settings.write( on, user.get(), clock.getAsLong() );
      AssistantAudit.LOG.info( "Report assistant: " + user.get() + " turned it " + ( on ? "on" : "off" ) );
      return getSettings( true );
    } catch ( Exception e ) {
      return Reply.error( 500, "The setting couldn't be saved." );
    }
  }

  // ------------------------------------------------------------------ scheduled summaries (CWBA-1011)

  /** A Quick report's schedule as the scheduler has it now. */
  public record QuickSchedule( String lineage, String name, String owner, String path ) {
  }

  /** The schedules that run Studio Reporting's Quick reports. */
  public interface QuickSchedules {
    List<QuickSchedule> list() throws Exception;
  }

  /** Quick reports (CWBA-1011) and .prpt reports, whose schedules the reporting plugin runs (CWBA-1017). */
  static boolean summarized( String path ) {
    String p = path.toLowerCase( Locale.ROOT );
    return p.endsWith( ".xtable" ) || p.endsWith( ".prpt" );
  }

  SummaryStore summaryStore = SummaryRun.STORE;
  QuickSchedules quickSchedules = () -> {
    org.pentaho.platform.api.scheduler2.IScheduler s = org.pentaho.platform.engine.core.system.PentahoSystem.get(
      org.pentaho.platform.api.scheduler2.IScheduler.class, "IScheduler2", null );
    if ( s == null ) {
      throw new IllegalStateException( "the scheduler isn't available" );
    }
    List<QuickSchedule> out = new java.util.ArrayList<>();
    for ( org.pentaho.platform.api.scheduler2.IJob j : s.getJobs( job -> true ) ) {
      Map<String, Object> p = j.getJobParams();
      Object in = p == null ? null : p.get( "ActionAdapterQuartzJob-StreamProvider-InputFile" );
      Object lineage = p == null ? null : p.get( "lineage-id" );
      if ( in != null && lineage != null && summarized( String.valueOf( in ) ) ) {
        out.add( new QuickSchedule( String.valueOf( lineage ), j.getJobName(), j.getUserName(), String.valueOf( in ) ) );
      }
    }
    return out;
  };
  LongSupplier summaryDay = () -> java.time.LocalDate.now().toEpochDay();

  /**
   * Administrators: the Quick report schedules, which of them get a summary, and the daily cap. A schedule whose owner
   * or report changed since it was opted in is taken off the list here too, so consent never carries over.
   */
  @GET
  @Path( "/summaries" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getSummaries() {
    return getSummaries( true ).response();
  }

  Reply getSummaries( boolean unused ) {
    if ( !admin.getAsBoolean() ) {
      return Reply.error( 403, "Only administrators can see the scheduled summaries." );
    }
    List<QuickSchedule> jobs;
    try {
      jobs = quickSchedules.list();
    } catch ( Exception e ) {
      return Reply.error( 503, "The schedules couldn't be read." );
    }
    Map<String, QuickSchedule> byLineage = new LinkedHashMap<>();
    jobs.forEach( j -> byLineage.put( j.lineage(), j ) );
    List<String> dropped = new java.util.ArrayList<>();
    for ( SummaryStore.Entry e : summaryStore.entries() ) {
      QuickSchedule j = byLineage.get( e.lineage() );
      if ( j == null || !j.owner().equals( e.owner() ) || !j.path().equals( e.path() ) ) {
        dropped.add( e.lineage() );
      }
    }
    for ( String l : dropped ) {
      try {
        summaryStore.drop( l );
        AssistantAudit.LOG.info( "Report assistant: scheduled summary " + l + " taken off the list (schedule removed, or its owner or report changed)" );
      } catch ( Exception e ) {
        return Reply.error( 500, "The scheduled summaries couldn't be updated." );
      }
    }
    Map<String, SummaryStore.Entry> on = new LinkedHashMap<>();
    summaryStore.entries().forEach( e -> on.put( e.lineage(), e ) );
    List<Map<String, Object>> list = new java.util.ArrayList<>();
    for ( QuickSchedule j : jobs ) {
      SummaryStore.Entry e = on.get( j.lineage() );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "lineage", j.lineage() );
      m.put( "name", j.name() );
      m.put( "owner", j.owner() );
      m.put( "path", j.path() );
      m.put( "summary", e != null );
      m.put( "groupNames", e != null && e.groupNames() );
      list.add( m );
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "dailyCap", summaryStore.dailyCap() );
    out.put( "usedToday", summaryStore.usedOn( java.time.LocalDate.ofEpochDay( summaryDay.getAsLong() ).toString() ) );
    out.put( "schedules", list );
    return new Reply( 200, out );
  }

  /** Administrators: {@code {dailyCap, schedules: [{lineage, groupNames}]}}, the schedules that get a summary. */
  @PUT
  @Path( "/summaries" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response putSummaries( String body ) {
    return putSummaries( body, true ).response();
  }

  Reply putSummaries( String body, boolean unused ) {
    if ( !admin.getAsBoolean() ) {
      return Reply.error( 403, "Only administrators can choose the scheduled summaries." );
    }
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the scheduled summaries." );
    }
    JsonNode cap = in.path( "dailyCap" );
    if ( !cap.isInt() || cap.asInt() < 0 || cap.asInt() > SummaryStore.MAX_DAILY_CAP ) {
      return Reply.error( 400, "The daily limit must be a whole number from 0 to " + SummaryStore.MAX_DAILY_CAP + "." );
    }
    if ( !in.path( "schedules" ).isArray() || in.path( "schedules" ).size() > 1000 ) {
      return Reply.error( 400, "List the schedules that get a summary." );
    }
    Map<String, QuickSchedule> byLineage = new LinkedHashMap<>();
    try {
      quickSchedules.list().forEach( j -> byLineage.put( j.lineage(), j ) );
    } catch ( Exception e ) {
      return Reply.error( 503, "The schedules couldn't be read." );
    }
    Map<String, SummaryStore.Entry> before = new LinkedHashMap<>();
    summaryStore.entries().forEach( e -> before.put( e.lineage(), e ) );
    List<SummaryStore.Entry> entries = new java.util.ArrayList<>();
    String who = user.get();
    long at = clock.getAsLong();
    for ( JsonNode n : in.path( "schedules" ) ) {
      String lineage = Json.text( n, "lineage", "" );
      QuickSchedule j = byLineage.get( lineage );
      if ( j == null ) {
        return Reply.error( 400, "One of the schedules isn't a report schedule, or was removed. Reload and try again." );
      }
      boolean names = n.path( "groupNames" ).asBoolean( false );
      SummaryStore.Entry old = before.get( lineage );
      boolean same = old != null && old.groupNames() == names && old.owner().equals( j.owner() ) && old.path().equals( j.path() );
      // owner and report come from the scheduler, never from the request
      entries.add( same ? old : new SummaryStore.Entry( lineage, j.owner(), j.path(), names, who, at ) );
    }
    try {
      summaryStore.write( entries, cap.asInt() );
    } catch ( Exception e ) {
      return Reply.error( 500, "The scheduled summaries couldn't be saved." );
    }
    AssistantAudit.LOG.info( "Report assistant: " + who + " set scheduled summaries for " + entries.size() + " schedule(s), daily limit " + cap.asInt() );
    return getSummaries( true );
  }

  /** Administrators: the newest requests first, 50 at a time. */
  @GET
  @Path( "/audit" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response audit( @QueryParam( "offset" ) Integer offset, @QueryParam( "user" ) String who ) {
    return audit( offset, who, true ).response();
  }

  Reply audit( Integer offset, String who, boolean unused ) {
    if ( !admin.getAsBoolean() ) {
      return Reply.error( 403, "Only administrators can read the assistant's audit." );
    }
    if ( who != null && who.length() > 200 ) {
      return Reply.error( 400, "The user filter is too long." );
    }
    int from = offset == null ? 0 : Math.max( 0, Math.min( offset, AssistantAudit.KEPT ) );
    return new Reply( 200, audit.page( from, 50, who ) );
  }

  // ------------------------------------------------------------------ the draft

  /**
   * Drafts a report: {@code {request, data?: {domain, model}, previous?}} to {@code {answer}}, where answer is a
   * checked draft, a question, or (with no data given) {@code {action: "pick", domain, model}} followed by the draft on
   * that data.
   */
  @POST
  @Path( "/draft" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response draft( String body ) {
    return draft( body, true ).response();
  }

  Reply draft( String body, boolean unused ) {
    String who = user.get();
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the request." );
    }
    String request = Json.text( in, "request", "" );
    String domain = Json.text( in.path( "data" ), "domain", "" );
    String model = Json.text( in.path( "data" ), "model", "" );
    String named = domain.isEmpty() ? null : domain + "/" + model;
    Gate g = gate( who, named, request, () -> ReportAssistant.checkRequest( request ) );
    if ( g.refused() != null ) {
      return g.refused();
    }
    AiSettings ai = g.ai();
    String provider = g.provider();
    int calls = 0;
    long tokensIn = 0;
    long tokensOut = 0;
    try {
      ReportAssistant.Model m = model( ai, in );
      Map<String, Object> picked = null;
      if ( domain.isEmpty() ) {
        ReportAssistant.Outcome p = ReportAssistant.pick( m, request, data.readable() );
        calls += p.calls();
        tokensIn += p.inputTokens();
        tokensOut += p.outputTokens();
        if ( !"pick".equals( Json.text( p.answer(), "action", "" ) ) ) {
          audit.record( who, null, request, "ask", Json.text( p.answer(), "question", "" ), calls, tokensIn, tokensOut, provider );
          return new Reply( 200, Map.of( "answer", p.answer() ) );
        }
        domain = Json.text( p.answer(), "domain", "" );
        model = Json.text( p.answer(), "model", "" );
        named = domain + "/" + model;
        picked = Map.of( "domain", domain, "model", model );
      }
      JsonNode described;
      try {
        described = data.describe( domain, model );
      } catch ( SecurityException | Json.BadRequest e ) {
        audit.record( who, named, request, "refused", "data not readable", calls, tokensIn, tokensOut, provider );
        return Reply.error( 403, "You can't open that data." );
      }
      ReportAssistant.Outcome d = ReportAssistant.draft( m, request, described, in.path( "previous" ) );
      calls += d.calls();
      tokensIn += d.inputTokens();
      tokensOut += d.outputTokens();
      String action = Json.text( d.answer(), "action", "" );
      audit.record( who, named, request, action, "ask".equals( action ) ? Json.text( d.answer(), "question", "" ) : null, calls, tokensIn,
        tokensOut, provider );
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "answer", d.answer() );
      if ( picked != null ) {
        out.put( "data", picked );
      }
      return new Reply( 200, out );
    } catch ( ReportAssistant.Refused e ) {
      audit.record( who, named, request, "refused", e.getMessage(), calls + e.calls, tokensIn + e.inputTokens, tokensOut + e.outputTokens,
        provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, named, request, "refused", e.getMessage(), calls, tokensIn, tokensOut, provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( Exception e ) {
      audit.record( who, named, request, "error", e.getMessage(), calls, tokensIn, tokensOut, provider );
      AssistantAudit.LOG.warn( "Report assistant: " + who + " on " + ( named == null ? "-" : named ) + " failed: " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) );
      return Reply.error( 502, "The assistant couldn't answer just now" + ( admin.getAsBoolean() ? ": " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) : ". Try again in a moment." ) );
    }
  }

  /** What every request passes first: the author, the switch, the provider, its own input, and the shared quota. */
  record Gate( Reply refused, AiSettings ai, String provider ) {
  }

  interface InputCheck {
    void run() throws ReportAssistant.Unusable;
  }

  private Gate gate( String who, String named, String request, InputCheck input ) {
    if ( !author.getAsBoolean() ) {
      audit.record( who, named, request, "refused", "not an author", 0, 0, 0, null );
      return new Gate( Reply.error( 403, "Only report authors can use the assistant." ), null, null );
    }
    if ( !settings.read().enabled() ) {
      audit.record( who, named, request, "off", null, 0, 0, 0, null );
      return new Gate( Reply.error( 403, "The report assistant is turned off. An administrator can turn it on." ), null, null );
    }
    AiSettings ai;
    try {
      ai = shared.read();
    } catch ( Exception e ) {
      ai = null;
    }
    if ( ai == null || !ai.ready() ) {
      audit.record( who, named, request, "off", "no AI provider", 0, 0, 0, null );
      return new Gate( Reply.error( 503, "No AI provider is set up. An administrator can set one under Administration, AI providers." ), null,
        null );
    }
    String provider = ai.provider() + ( ai.model() == null ? "" : "/" + ai.model() );
    try {
      input.run();
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, named, request, "refused", e.getMessage(), 0, 0, 0, provider );
      return new Gate( Reply.error( 422, e.getMessage() ), null, null );
    }
    if ( !quota.take( who ) ) {
      audit.record( who, named, request, "over-quota", null, 0, 0, 0, provider );
      // CWBA-1008: one quota for drafts and formulas, and the message says so; CWBA-1450: and when the next request is allowed
      long wait = Math.max( 1, quota.waitMillis( who ) );
      long minutes = ( wait + 59_999 ) / 60_000;
      return new Gate( new Reply( 429, Map.of( "error", "You've used " + quota.limit()
        + " assistant requests this hour across report drafting, formulas, parameters and SQL. You can ask again in "
        + ( minutes == 1 ? "1 minute." : minutes + " minutes." ) ), ( wait + 999 ) / 1000 ), null, null );
    }
    return new Gate( null, ai, provider );
  }

  // ------------------------------------------------------------------ formulas (CWBA-1008)

  /**
   * Writes, explains or fixes a formula: {@code {mode: write|explain|fix, request?, formula?, path}} to {@code
   * {answer}}. The fields are the stored report's, read as the author; the proposal is checked by the engine first.
   */
  @POST
  @Path( "/formula" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response formula( String body ) {
    return formula( body, true ).response();
  }

  Reply formula( String body, boolean unused ) {
    String who = user.get();
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the request." );
    }
    FormulaAssistant.Mode mode;
    try {
      mode = FormulaAssistant.Mode.valueOf( Json.text( in, "mode", "" ).toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return Reply.error( 400, "Say whether to write, explain or fix the formula (mode)." );
    }
    String request = in.path( "request" ).isTextual() ? in.get( "request" ).asText() : null;
    String formula = in.path( "formula" ).isTextual() ? in.get( "formula" ).asText() : null;
    String path = Json.text( in, "path", "" );
    if ( !path.startsWith( "/" ) || !path.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      return Reply.error( 400, "path must be a repository path to a .prpt file" );
    }
    // the audit keeps what was asked, or the formula when nothing was
    String asked = "formula " + mode.name().toLowerCase( Locale.ROOT ) + ": " + ( request != null && !request.isBlank() ? request
      : String.valueOf( formula ) );
    Gate g = gate( who, path, asked, () -> FormulaAssistant.checkInput( mode, request, formula ) );
    if ( g.refused() != null ) {
      return g.refused();
    }
    String provider = g.provider();
    try {
      JsonNode fields;
      try {
        fields = reportFields.of( path );
      } catch ( NoReport e ) {
        audit.record( who, path, asked, "refused", "report not readable", 0, 0, 0, provider );
        return Reply.error( e.status == 404 || e.status == 403 ? 403 : e.status, e.getMessage() );
      } catch ( SecurityException e ) {
        audit.record( who, path, asked, "refused", "report not readable", 0, 0, 0, provider );
        return Reply.error( 403, "You can't open that report." );
      }
      ReportAssistant.Outcome o = FormulaAssistant.help( model( g.ai(), in ), engine, mode, request, formula, fields, functions.get() );
      String action = Json.text( o.answer(), "action", "" );
      String detail = "ask".equals( action ) ? Json.text( o.answer(), "question", "" )
        : "unfixed".equals( action ) ? Json.text( o.answer().path( "error" ), "message", "" ) : null;
      audit.record( who, path, asked, action, detail, o.calls(), o.inputTokens(), o.outputTokens(), provider );
      return new Reply( 200, Map.of( "answer", o.answer() ) );
    } catch ( ReportAssistant.Refused e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), e.calls, e.inputTokens, e.outputTokens, provider );
      return Reply.error( 422, "The assistant's answer couldn't be read. Try asking differently." );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), 0, 0, 0, provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( Exception e ) {
      audit.record( who, path, asked, "error", e.getMessage(), 0, 0, 0, provider );
      AssistantAudit.LOG.warn( "Report assistant: " + who + " on " + path + " failed: " + ReportAssistant.cap( String.valueOf( e.getMessage() ),
        300 ) );
      return Reply.error( 502, "The assistant couldn't answer just now" + ( admin.getAsBoolean() ? ": " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) : ". Try again in a moment." ) );
    }
  }

  /**
   * CWBA-1015: the formula assistant for a quick report's calculated column: {@code {mode, request, formula, fields:
   * [{name, label, type, from, description}]}} to {@code {answer}}. A quick report may not be saved yet, so its fields
   * come from the dialog: names and words only, the ones the author already sees. Every proposal is checked by Quick's
   * own formula check and may name only those fields. Same switch, quota and audit as the other assistants; nothing
   * is changed here.
   */
  @POST
  @Path( "/quick-formula" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response quickFormula( String body ) {
    return quickFormula( body, true ).response();
  }

  /** What the audit names for a quick report, which may have no path yet. */
  static final String QUICK = "(quick report)";

  Reply quickFormula( String body, boolean unused ) {
    String who = user.get();
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the request." );
    }
    FormulaAssistant.Mode mode;
    try {
      mode = FormulaAssistant.Mode.valueOf( Json.text( in, "mode", "" ).toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return Reply.error( 400, "Say whether to write, explain or fix the formula (mode)." );
    }
    String request = in.path( "request" ).isTextual() ? in.get( "request" ).asText() : null;
    String formula = in.path( "formula" ).isTextual() ? in.get( "formula" ).asText() : null;
    String asked = "formula " + mode.name().toLowerCase( Locale.ROOT ) + ": " + ( request != null && !request.isBlank() ? request
      : String.valueOf( formula ) );
    JsonNode[] fields = new JsonNode[1];
    Gate g = gate( who, QUICK, asked, () -> {
      FormulaAssistant.checkInput( mode, request, formula );
      fields[0] = FormulaAssistant.quickFields( in.path( "fields" ) );
    } );
    if ( g.refused() != null ) {
      return g.refused();
    }
    String provider = g.provider();
    try {
      FormulaAssistant.Checker check = quickEngine.apply( FormulaAssistant.names( fields[0] ) );
      ReportAssistant.Outcome o = FormulaAssistant.help( FormulaAssistant.Editor.QUICK, model( g.ai(), in ), check, mode, request,
        formula, fields[0], quickFunctions.get() );
      String action = Json.text( o.answer(), "action", "" );
      String detail = "ask".equals( action ) ? Json.text( o.answer(), "question", "" )
        : "unfixed".equals( action ) ? Json.text( o.answer().path( "error" ), "message", "" ) : null;
      audit.record( who, QUICK, asked, action, detail, o.calls(), o.inputTokens(), o.outputTokens(), provider );
      return new Reply( 200, Map.of( "answer", o.answer() ) );
    } catch ( ReportAssistant.Refused e ) {
      audit.record( who, QUICK, asked, "refused", e.getMessage(), e.calls, e.inputTokens, e.outputTokens, provider );
      return Reply.error( 422, "The assistant's answer couldn't be read. Try asking differently." );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, QUICK, asked, "refused", e.getMessage(), 0, 0, 0, provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( Exception e ) {
      audit.record( who, QUICK, asked, "error", e.getMessage(), 0, 0, 0, provider );
      AssistantAudit.LOG.warn( "Report assistant: " + who + " on a quick report failed: " + ReportAssistant.cap( String.valueOf(
        e.getMessage() ), 300 ) );
      return Reply.error( 502, "The assistant couldn't answer just now" + ( admin.getAsBoolean() ? ": " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) : ". Try again in a moment." ) );
    }
  }

  // ------------------------------------------------------------------ parameters (CWBA-1009)

  /**
   * Proposes parameters: {@code {request, path}} to {@code {answer}}. The fields are the stored report's, read as the
   * author; every proposed parameter is checked first. Nothing is changed here: the designer applies what the author
   * accepts.
   */
  @POST
  @Path( "/parameters" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response parameters( String body ) {
    return parameters( body, true ).response();
  }

  Reply parameters( String body, boolean unused ) {
    String who = user.get();
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the request." );
    }
    String request = in.path( "request" ).isTextual() ? in.get( "request" ).asText() : null;
    String path = Json.text( in, "path", "" );
    if ( !path.startsWith( "/" ) || !path.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      return Reply.error( 400, "path must be a repository path to a .prpt file" );
    }
    String asked = "parameters: " + request;
    Gate g = gate( who, path, asked, () -> ParameterAssistant.checkInput( request ) );
    if ( g.refused() != null ) {
      return g.refused();
    }
    String provider = g.provider();
    try {
      JsonNode fields;
      try {
        fields = reportFields.of( path );
      } catch ( NoReport e ) {
        audit.record( who, path, asked, "refused", "report not readable", 0, 0, 0, provider );
        return Reply.error( e.status == 404 || e.status == 403 ? 403 : e.status, e.getMessage() );
      } catch ( SecurityException e ) {
        audit.record( who, path, asked, "refused", "report not readable", 0, 0, 0, provider );
        return Reply.error( 403, "You can't open that report." );
      }
      ReportAssistant.Outcome o = ParameterAssistant.help( model( g.ai(), in ), engine, request, fields, functions.get() );
      String action = Json.text( o.answer(), "action", "" );
      String detail = "ask".equals( action ) ? Json.text( o.answer(), "question", "" )
        : "unchecked".equals( action ) ? String.join( "; ", Json.MAPPER.convertValue( o.answer().path( "errors" ), String[].class ) )
        : ParameterAssistant.names( o.answer() );
      audit.record( who, path, asked, action, detail, o.calls(), o.inputTokens(), o.outputTokens(), provider );
      return new Reply( 200, Map.of( "answer", o.answer() ) );
    } catch ( ReportAssistant.Refused e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), e.calls, e.inputTokens, e.outputTokens, provider );
      return Reply.error( 422, "The assistant's answer couldn't be read. Try asking differently." );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), 0, 0, 0, provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( Exception e ) {
      audit.record( who, path, asked, "error", e.getMessage(), 0, 0, 0, provider );
      AssistantAudit.LOG.warn( "Report assistant: " + who + " on " + path + " failed: " + ReportAssistant.cap( String.valueOf( e.getMessage() ),
        300 ) );
      return Reply.error( 502, "The assistant couldn't answer just now" + ( admin.getAsBoolean() ? ": " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) : ". Try again in a moment." ) );
    }
  }

  // ------------------------------------------------------------------ SQL (CWBA-1010)

  /**
   * Writes, explains or fixes a SQL data source's query: {@code {mode, path, source, request, sql, error}} to {@code
   * {answer}}. The tables are the stored source's connection's, read as the author on a read-only connection; a proposal
   * must pass the shared read-only rules and name only those tables. Nothing runs and nothing is saved here.
   */
  @POST
  @Path( "/sql" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response sql( String body ) {
    return sql( body, true ).response();
  }

  Reply sql( String body, boolean unused ) {
    String who = user.get();
    JsonNode in;
    try {
      in = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Reply.error( 400, "Couldn't read the request." );
    }
    SqlAssistant.Mode mode;
    try {
      mode = SqlAssistant.Mode.valueOf( Json.text( in, "mode", "write" ).toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return Reply.error( 400, "mode must be write, explain or fix" );
    }
    String request = in.path( "request" ).isTextual() ? in.get( "request" ).asText() : null;
    String sql = in.path( "sql" ).isTextual() ? in.get( "sql" ).asText() : null;
    String error = in.path( "error" ).isTextual() ? in.get( "error" ).asText() : null;
    String path = Json.text( in, "path", "" );
    String source = Json.text( in, "source", "" );
    if ( !path.startsWith( "/" ) || !path.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      return Reply.error( 400, "path must be a repository path to a .prpt file" );
    }
    if ( !source.matches( "d[0-9]{1,4}" ) ) {
      return Reply.error( 400, "source must name one of the report's data sources" );
    }
    List<String> editor;
    try {
      editor = editorParameters( in );
    } catch ( IllegalArgumentException e ) {
      return Reply.error( 400, e.getMessage() );
    }
    String asked = "sql " + mode.name().toLowerCase( Locale.ROOT ) + ": " + ( request == null || request.isBlank() ? "" : request );
    Gate g = gate( who, path, asked, () -> SqlAssistant.checkInput( mode, request, sql, error ) );
    if ( g.refused() != null ) {
      return g.refused();
    }
    String provider = g.provider();
    try {
      SqlOpened opened;
      try {
        opened = sqlSource.open( path, source );
      } catch ( NoReport e ) {
        audit.record( who, path, asked, "refused", e.getMessage(), 0, 0, 0, provider );
        return Reply.error( e.status == 404 ? 403 : e.status, e.getMessage() );
      } catch ( SecurityException e ) {
        audit.record( who, path, asked, "refused", "report not readable", 0, 0, 0, provider );
        return Reply.error( 403, "You can't open that report." );
      }
      // CWBA-1448: the editor's parameters when it sends them, so one added but not saved yet may be used; the audit says
      // so (not which): Apply, Run query and Save check the query again against the saved report
      List<String> parameters = editor == null ? opened.parameters() : editor;
      if ( editor != null && !new LinkedHashSet<>( editor ).equals( new LinkedHashSet<>( opened.parameters() ) ) ) {
        asked += " (with unsaved parameters)";
      }
      ReportAssistant.Outcome o = SqlAssistant.help( model( g.ai(), in ), opened.rules().apply( new LinkedHashSet<>( parameters ) ), mode, request,
        sql, error, opened.tables(), parameters );
      String action = Json.text( o.answer(), "action", "" );
      String detail = "ask".equals( action ) ? Json.text( o.answer(), "question", "" )
        : "unchecked".equals( action ) ? Json.text( o.answer(), "error", "" )
        : "sql".equals( action ) ? ReportAssistant.cap( Json.text( o.answer(), "sql", "" ), 300 ) : null;
      audit.record( who, path, asked, "unchecked".equals( action ) ? "sql-unchecked" : action, detail, o.calls(), o.inputTokens(), o.outputTokens(), provider );
      return new Reply( 200, Map.of( "answer", o.answer() ) );
    } catch ( ReportAssistant.Refused e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), e.calls, e.inputTokens, e.outputTokens, provider );
      return Reply.error( 422, "The assistant's answer couldn't be read. Try asking differently." );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, path, asked, "refused", e.getMessage(), 0, 0, 0, provider );
      return Reply.error( 422, e.getMessage() );
    } catch ( Exception e ) {
      audit.record( who, path, asked, "error", e.getMessage(), 0, 0, 0, provider );
      AssistantAudit.LOG.warn( "Report assistant: " + who + " on " + path + " failed: " + ReportAssistant.cap( String.valueOf( e.getMessage() ),
        300 ) );
      return Reply.error( 502, "The assistant couldn't answer just now" + ( admin.getAsBoolean() ? ": " + ReportAssistant.cap(
        String.valueOf( e.getMessage() ), 300 ) : ". Try again in a moment." ) );
    }
  }

  private boolean providerReady() {
    try {
      AiSettings a = shared.read();
      return a != null && a.ready();
    } catch ( Exception e ) {
      return false;
    }
  }
}
