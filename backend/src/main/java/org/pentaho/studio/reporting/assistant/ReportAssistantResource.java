/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.studio.reporting.assistant;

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
import org.pentaho.studio.common.ai.AiSettings;
import org.pentaho.studio.common.ai.AiSettingsStore;
import org.pentaho.studio.common.ai.Providers;
import org.pentaho.studio.reporting.meta.MetadataResource;
import org.pentaho.studio.reporting.sources.Access;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The report assistant (CWBA-1007): drafts a report from a description, for authors, when an administrator has turned
 * it on and an AI provider is set for all assistants. It reads only what the author may read, sends names and
 * descriptions but never data rows, and records every request for administrators.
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

  /** Where the AI provider shared by all assistants comes from (tests give their own). */
  public interface Shared {
    AiSettings read() throws Exception;

    /** Why the shared setting can't be used, or null. */
    default String problem() {
      return null;
    }
  }

  /** A status and a JSON body, turned into a Response at the edge (the tests have no JAX-RS runtime). */
  record Reply( int status, Object body ) {
    static Reply error( int status, String message ) {
      return new Reply( status, Map.of( "error", message ) );
    }

    Response response() {
      return status == 200 ? Json.ok( body ) : Json.error( status, String.valueOf( ( (Map<?, ?>) body ).get( "error" ) ) );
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
    }, () -> PentahoSessionHolder.getSession().getName(), Access::isAdmin, Access::isAuthor, QUOTA, AUDIT, CLOCK );
  }

  ReportAssistantResource( AssistantSettings settings, Shared shared, Function<AiSettings, ReportAssistant.Model> models, Data data,
                           Supplier<String> user, BooleanSupplier admin, BooleanSupplier author, Quota quota, AssistantAudit audit,
                           LongSupplier clock ) {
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
    if ( !author.getAsBoolean() ) {
      audit.record( who, named, request, "refused", "not an author", 0, 0, 0, null );
      return Reply.error( 403, "Only report authors can use the assistant." );
    }
    if ( !settings.read().enabled() ) {
      audit.record( who, named, request, "off", null, 0, 0, 0, null );
      return Reply.error( 403, "The report assistant is turned off. An administrator can turn it on." );
    }
    AiSettings ai;
    try {
      ai = shared.read();
    } catch ( Exception e ) {
      ai = null;
    }
    if ( ai == null || !ai.ready() ) {
      audit.record( who, named, request, "off", "no AI provider", 0, 0, 0, null );
      return Reply.error( 503, "No AI provider is set up. An administrator can set one under Administration, AI providers." );
    }
    String provider = ai.provider() + ( ai.model() == null ? "" : "/" + ai.model() );
    try {
      ReportAssistant.checkRequest( request );
    } catch ( ReportAssistant.Unusable e ) {
      audit.record( who, named, request, "refused", e.getMessage(), 0, 0, 0, provider );
      return Reply.error( 422, e.getMessage() );
    }
    if ( !quota.take( who ) ) {
      audit.record( who, named, request, "over-quota", null, 0, 0, 0, provider );
      return Reply.error( 429, "You've used the assistant " + quota.limit() + " times in the last hour. Try again later." );
    }
    int calls = 0;
    long tokensIn = 0;
    long tokensOut = 0;
    try {
      ReportAssistant.Model m = models.apply( ai );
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

  private boolean providerReady() {
    try {
      AiSettings a = shared.read();
      return a != null && a.ready();
    } catch ( Exception e ) {
      return false;
    }
  }
}
