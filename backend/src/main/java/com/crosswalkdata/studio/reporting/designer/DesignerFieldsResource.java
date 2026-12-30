/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * RD-1.9 (CWBA-238): GET /plugin/studio-reporting/api/designer/fields?path=… — the stored report's fields (its query's
 * columns, functions and parameters, {@link DesignerFields}). The path is the only input: the file is read as the
 * signed-in user and its own data sources are used, never any sent by the browser. Answers are kept per user, file
 * and version, as a query can return other columns for another user (data security, roles, connections).
 */
@Path( "/studio-reporting/api/designer/fields" )
public class DesignerFieldsResource {
  private static final Log LOG = LogFactory.getLog( DesignerFieldsResource.class );
  private static final int CACHED = 64;
  /** Field lists by ReportCache key (user, path, version), most recently used last. */
  private static final Map<String, ObjectNode> ANSWERS = new LinkedHashMap<>( 16, 0.75f, true ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, ObjectNode> e ) {
      return size() > CACHED;
    }
  };

  /**
   * @param query RD-3.1: optional, another query of the stored report (the active query chosen before saving); it must
   *              be one of the stored report's own query names
   */
  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response fields( @QueryParam( "path" ) String path, @QueryParam( "query" ) String query, @QueryParam( "report" ) String report ) {
    return run( path, query, false, null, null, report, null );
  }

  /**
   * CWBA-384: POST …/designer/fields {path, query, report, settings, rebuilt} — as the GET, after a Quick change that
   * isn't saved: the fields of the report made from those settings. With "preview": true, the first rows.
   */
  @jakarta.ws.rs.POST
  @jakarta.ws.rs.Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response fieldsOf( String body ) {
    if ( body == null || body.length() > MAX_PARAMETERS_BODY + QuickSettings.MAX_BYTES ) {
      return Json.error( 413, "The request is too large" );
    }
    com.fasterxml.jackson.databind.JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request must be JSON" );
    }
    String query = Json.text( req, "query", null );
    boolean preview = req.path( "preview" ).asBoolean( false );
    if ( preview && ( query == null || query.isEmpty() ) ) {
      return Json.error( 400, "query must name one of the report's queries" );
    }
    return run( Json.text( req, "path", null ), query, preview, null, null, Json.text( req, "report", null ), req );
  }

  /**
   * RD-3.1: GET …/designer/fields/preview?path=…&amp;query=… — the first rows of one of the stored report's queries,
   * run as the signed-in user with the report's parameter defaults ({@link DesignerFields#preview}); never cached.
   */
  @GET
  @Path( "preview" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response preview( @QueryParam( "path" ) String path, @QueryParam( "query" ) String query, @QueryParam( "report" ) String report ) {
    if ( query == null || query.isEmpty() ) {
      return Json.error( 400, "query must name one of the report's queries" );
    }
    return run( path, query, true, null, null, report, null );
  }

  /**
   * RD-3.2: POST …/designer/fields/test {path, source, query, text} — a query being written in the SQL editor, run on
   * its stored data source's connection like the preview; CWBA-1282: or on {connection: {kind: "jndi", name}}, an
   * approved server connection not saved yet (a JDBC connection from the browser never runs). Needs the Write Report Queries
   * permission and an approved connection; the query guard applies to authors who aren't administrators.
   */
  @jakarta.ws.rs.POST
  @Path( "test" )
  @jakarta.ws.rs.Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response test( String body ) {
    com.fasterxml.jackson.databind.JsonNode req;
    try {
      req = Json.parse( body == null ? "" : body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request must be JSON" );
    }
    String query = req.path( "query" ).asText( "" );
    if ( query.isEmpty() ) {
      return Json.error( 400, "query must name the query being written" );
    }
    boolean builder = req.path( "builder" ).isObject();
    if ( !( req.path( "text" ).isTextual() || builder ) || !req.path( "source" ).isTextual() ) {
      return Json.error( 400, "source and text (or a Metadata query's builder form) are required" );
    }
    testBuilder.set( builder ? req.get( "builder" ) : null );
    // CWBA-1282: only a server connection's name; a custom JDBC connection runs once saved
    com.fasterxml.jackson.databind.JsonNode conn = req.path( "connection" );
    testJndi.set( "jndi".equals( conn.path( "kind" ).asText( "" ) ) && conn.path( "name" ).isTextual() ? conn.get( "name" ).asText() : null );
    testNewSource.set( req.path( "newSource" ).isObject() ? req.get( "newSource" ) : null );
    try {
      return run( req.path( "path" ).asText( null ), query, true, req.get( "source" ).asText(), req.path( "text" ).asText( "" ), null, req );
    } finally {
      testBuilder.remove();
      testJndi.remove();
      testNewSource.remove();
    }
  }

  /** The largest parameter preview request (the parameter list and the viewer's values). */
  static final int MAX_PARAMETERS_BODY = 2 * 1024 * 1024;

  /**
   * RD-4.2 (CWBA-252): POST …/designer/fields/parameters {path, parameters, values} — the parameter panel as a viewer
   * sees it ({@link ParameterPreview}): the edited parameter list (checked as a save checks it; null for the stored
   * one), with the viewer's values (converted to each parameter's type) and each list's values from its stored query,
   * run as the signed-in user under the data source rules; never cached.
   */
  @jakarta.ws.rs.POST
  @Path( "parameters" )
  @jakarta.ws.rs.Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response parameters( String body ) {
    if ( body != null && body.length() > MAX_PARAMETERS_BODY + QuickSettings.MAX_BYTES ) {
      return Json.error( 413, "The request is too large" );
    }
    com.fasterxml.jackson.databind.JsonNode req;
    try {
      req = Json.parse( body == null ? "" : body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request must be JSON" );
    }
    String path = req.path( "path" ).asText( null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
    }
    com.fasterxml.jackson.databind.JsonNode params = req.get( "parameters" );
    if ( params != null && !params.isNull() && !params.isArray() ) {
      return Json.error( 400, "parameters is the document's parameter list" );
    }
    java.util.Set<String> unsaved;
    try {
      unsaved = queryNames( req.get( "dataSources" ) );
    } catch ( DocumentApplier.Refused r ) {
      return Json.error( 400, r.getMessage() );
    }
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Json.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Json.error( 413, "The report is too large to open in the web designer" );
      }
      String version = QuickBase.version( f );
      java.util.concurrent.Semaphore slot = OpenLimit.acquireRead( user() );
      if ( slot == null ) {
        return Json.error( 429, OpenLimit.busyMessage() );
      }
      try {
        MasterReport report = QuickBase.report( repo, f, user(), req );
        ObjectNode out;
        try {
          out = ParameterPreview.panel( report, params, req.get( "values" ), new java.util.LinkedHashMap<>(), unsaved );
        } catch ( DocumentApplier.Refused r ) {
          return Json.error( 400, r.getMessage() );
        }
        out.put( "fileVersion", version );
        return Json.ok( out );
      } finally {
        OpenLimit.release( slot );
      }
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Previewing the parameters of a report failed [" + id + "]" );
      LOG.debug( "Previewing the parameters of " + path + " failed [" + id + "]", e );
      return Json.error( 500, "The report's parameters couldn't be previewed (error " + id + ")" );
    }
  }

  /** RD-3.3: the test request's Metadata builder form, for the run on this thread. */
  private static final ThreadLocal<com.fasterxml.jackson.databind.JsonNode> testBuilder = new ThreadLocal<>();

  /** CWBA-1282: the server connection named in the test request (kind jndi only), for the run on this thread. */
  private static final ThreadLocal<String> testJndi = new ThreadLocal<>();

  /** CWBA-1346: a Metadata or MDX data source not saved yet, as the document has it, for the run on this thread. */
  private static final ThreadLocal<com.fasterxml.jackson.databind.JsonNode> testNewSource = new ThreadLocal<>();

  /** {@code subReport}: RD-6.1, a sub-report's document id; its own fields (and queries) instead of the report's. {@code req}: the request when it
   * has a body, for the Quick settings in it. */
  private Response run( String path, String query, boolean preview, String testSource, String testText, String subReport, com.fasterxml.jackson.databind.JsonNode req ) {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
    }
    if ( query != null && ( query.isEmpty() || query.length() > ReportData.MAX_NAME ) ) {
      return Json.error( 400, "query must name one of the report's queries" );
    }
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Json.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Json.error( 413, "The report is too large to open in the web designer" );
      }
      String version = QuickBase.version( f );
      QuickBase.check( repo, f, req );
      String key = QuickBase.key( user(), f, req );
      String answer = key + "\u0000" + ( query == null ? "" : query ) + "\u0000" + ( subReport == null ? "" : subReport );
      ObjectNode known = null;
      if ( !preview ) {
        synchronized ( ANSWERS ) {
          known = ANSWERS.get( answer );
        }
      }
      if ( known != null ) {
        return Json.ok( known );
      }
      // running the query counts against the user's limit, as opening and saving do: past it, nothing starts
      java.util.concurrent.Semaphore slot = OpenLimit.acquire( user() );
      if ( slot == null ) {
        return Json.error( 429, OpenLimit.busyMessage() );
      }
      try {
        MasterReport report = QuickBase.report( repo, f, user(), req );
        if ( subReport != null ) {
          synchronized ( report ) {
            org.pentaho.reporting.engine.classic.core.SubReport sub = SubReports.find( report, QuickBase.place( report, req, subReport ), null );
            if ( sub == null ) {
              return Json.error( 404, "The report has no sub-report " + subReport );
            }
            report = SubReports.asReport( sub, report );
          }
        }
        ObjectNode out;
        try {
          out = testText != null ? DesignerFields.test( report, testSource, query, testText, testBuilder.get(), testJndi.get(), testNewSource.get() )
            : preview ? DesignerFields.preview( report, query, DesignerFields.PREVIEW_ROWS )
            : DesignerFields.fields( report, DesignerFields.TIMEOUT_SECONDS * 1000L, query );
        } catch ( SecurityException denied ) {
          return Json.error( 403, denied.getMessage() );
        } catch ( IllegalArgumentException unknown ) {
          return Json.error( 404, "The report has no query of that name" );
        }
        out.put( "fileVersion", version );
        if ( !preview && !out.has( "error" ) ) {
          synchronized ( ANSWERS ) {
            ANSWERS.put( answer, out );
          }
        }
        return Json.ok( out );
      } finally {
        OpenLimit.release( slot );
      }
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Listing the fields of a report for the designer failed [" + id + "]" );
      LOG.debug( "Listing the fields of " + path + " failed [" + id + "]", e );
      return Json.error( 500, "The report's fields couldn't be listed (error " + id + ")" );
    }
  }

  private static String user() {
    IPentahoSession s = PentahoSessionHolder.getSession();
    return s == null || s.getName() == null ? "" : s.getName();
  }

  /** The most data sources, and queries in all, whose names a parameter preview takes from the browser. */
  static final int MAX_PREVIEW_SOURCES = 100;
  static final int MAX_PREVIEW_QUERIES = 1000;

  /**
   * CWBA-1274: the query names in the browser's edited data sources, for the parameter preview of a report not saved
   * since a query was added. Only the names are read; nothing else in the sources (connection, query text, scripts)
   * is looked at, so nothing from them can run.
   */
  static java.util.Set<String> queryNames( com.fasterxml.jackson.databind.JsonNode sources ) {
    java.util.Set<String> names = new java.util.LinkedHashSet<>();
    if ( sources == null || sources.isNull() || sources.isMissingNode() ) {
      return names;
    }
    if ( !sources.isArray() || sources.size() > MAX_PREVIEW_SOURCES ) {
      throw new DocumentApplier.Refused( "dataSources is the document's data source list, at most " + MAX_PREVIEW_SOURCES );
    }
    for ( com.fasterxml.jackson.databind.JsonNode s : sources ) {
      for ( com.fasterxml.jackson.databind.JsonNode q : s.path( "queries" ) ) {
        if ( !q.isTextual() || q.asText().isEmpty() || q.asText().length() > 200 ) {
          throw new DocumentApplier.Refused( "a query name is a text of at most 200 characters" );
        }
        names.add( q.asText() );
        if ( names.size() > MAX_PREVIEW_QUERIES ) {
          throw new DocumentApplier.Refused( "at most " + MAX_PREVIEW_QUERIES + " queries" );
        }
      }
    }
    return names;
  }
}
