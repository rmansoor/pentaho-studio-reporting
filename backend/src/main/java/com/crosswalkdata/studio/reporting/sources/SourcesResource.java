/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import com.crosswalkdata.studio.reporting.prd.ReportCompiler;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Report data sources (CWBA-104):
 * <ul>
 *   <li>GET {@code /sources}: the approved sources ({sql, olap: [{name, label}]}) and what the caller may do
 *   ({admin, author}); for administrators also the connections and catalogs that could be approved.</li>
 *   <li>PUT {@code /sources} (administrators): the new allow-list.</li>
 *   <li>POST {@code /sources/query} {"source", "params": {name: [values]}, "limit"} or {"path", "params", "limit"}: the
 *   query's columns and rows. A query in the request needs an author (create content); others run the query saved
 *   in a file they can read.</li>
 * </ul>
 */
@Path( "/studio-reporting/api/sources" )
public class SourcesResource {
  private static final Log LOG = LogFactory.getLog( SourcesResource.class );
  private final SourceRegistry registry = new SourceRegistry();

  /**
   * CWBA-1279: whether the CDA plugin is installed, so the Add data source menu offers a CDA source only then; the
   * server's registered plugins (the plugin's id is cda); replaceable in tests.
   */
  static java.util.function.BooleanSupplier cdaInstalled = () -> {
    try {
      org.pentaho.platform.api.engine.IPluginManager pm = PentahoSystem.get( org.pentaho.platform.api.engine.IPluginManager.class );
      return pm != null && pm.getRegisteredPlugins() != null && pm.getRegisteredPlugins().contains( "cda" );
    } catch ( RuntimeException | LinkageError e ) {
      LOG.debug( "couldn't list the server's plugins", e );
      return false;
    }
  };

  /** Whether the caller may change the list, and the server's connection and catalog names; replaceable in tests. */
  static java.util.function.BooleanSupplier admin = Access::isAdmin;
  static java.util.function.Supplier<List<String>> connectionNames = SourcesResource::connections;
  static java.util.function.Supplier<List<String>> catalogNames = SourcesResource::catalogs;

  /** The flags for the Add data source menu that don't depend on the caller (CWBA-1279). */
  static Map<String, Object> plugins() {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "cda", cdaInstalled.getAsBoolean() );
    return out;
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response list() {
    try {
      Map<String, Object> out = new LinkedHashMap<>();
      boolean admin = Access.isAdmin();
      JsonNode approved = registry.read();
      out.put( "approved", approved );
      out.put( "admin", admin );
      // "author": may write report queries (the Write Report Queries permission, not content creation)
      out.put( "author", Access.canWriteQueries() );
      // RD-13.4: administrators add scriptable sources only while scripting is allowed on the server
      out.put( "scripting", admin && com.crosswalkdata.studio.reporting.designer.ScriptSources.allowed() );
      out.putAll( plugins() );
      if ( admin && SourceRegistry.ignoredLegacy() != null ) {
        out.put( "notice", SourceRegistry.ignoredLegacy() );
      }
      if ( admin ) {
        Map<String, Object> candidates = new LinkedHashMap<>();
        candidates.put( "sql", connections() );
        candidates.put( "olap", catalogs() );
        out.put( "candidates", candidates );
      }
      // CWBA-1280: each SQL connection's database type, for the Report Designer's list; only name and type, and only
      // for connections the caller may already see (administrators: all; others: the approved ones)
      out.put( "types", types( datasources(), admin ? null : approvedSql( approved ) ) );
      // CWBA-1283: the list's version, for a conditional save (If-Match)
      return withTag( Json.ok( out ), SourceRegistry.etag( approved ) );
    } catch ( Exception e ) {
      LOG.error( "Listing report data sources failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  @PUT
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response save( String body, @HeaderParam( HttpHeaders.IF_MATCH ) String ifMatch ) {
    Saved r = attempt( body, ifMatch );
    Response out = r.status == 200 ? Json.ok( r.body ) : r.body != null
      ? Response.fromResponse( Json.ok( r.body ) ).status( r.status ).build() : Json.error( r.status, r.message );
    return r.tag == null ? out : withTag( out, r.tag );
  }

  /** What a save did: its status, the answer's body (or an error message) and the list's version now (CWBA-1283). */
  static final class Saved {
    final int status;
    final Object body;
    final String message;
    final String tag;

    Saved( int status, Object body, String message, String tag ) {
      this.status = status;
      this.body = body;
      this.message = message;
      this.tag = tag;
    }
  }

  /** The save without HTTP: the checks, the conditional write and the answer (CWBA-1283). */
  Saved attempt( String body, String ifMatch ) {
    try {
      if ( !admin.getAsBoolean() ) {
        return new Saved( 403, null, "Only administrators choose the data sources reports may use", null );
      }
      JsonNode req = Json.parse( body );
      synchronized ( SourceRegistry.LOCK ) {
        return saveIfCurrent( req, ifMatch );
      }
    } catch ( Json.BadRequest e ) {
      return new Saved( 400, null, e.getMessage(), null );
    } catch ( Exception e ) {
      LOG.error( "Saving report data sources failed", e );
      return new Saved( 500, null, e.getMessage(), null );
    }
  }

  /** The answer to a stale save: what the list is now, and its version, so the client can re-apply and save again. */
  static final String CHANGED = "Another administrator changed the report data sources. Reload and try again.";
  /** CWBA-1391: the answer to a save that doesn't say which version it was made from. */
  static final String REQUIRED = "Say which version of the report data sources this save is from (If-Match). Reload and try again.";

  /**
   * CWBA-1283: saves only when the list is still the one the client read (If-Match, a strong entity tag compared
   * exactly); otherwise 409 with the current list and its ETag, and nothing is written. "*" saves whatever the list
   * is. CWBA-1391: a save without If-Match is refused with 428, also with the current list and its ETag.
   */
  private Saved saveIfCurrent( JsonNode req, String ifMatch ) throws Exception {
    JsonNode current = registry.read();
    String tag = SourceRegistry.etag( current );
    String match = ifMatch == null ? null : ifMatch.trim();
    if ( match == null || match.isEmpty() ) {
      return refused( 428, REQUIRED, "required", current, tag );
    }
    if ( !"*".equals( match ) && !tag.equals( match ) ) {
      return refused( 409, CHANGED, "changed", current, tag );
    }
    // CWBA-298: a request without the JDBC policy (the approved-sources dialog) keeps the stored one
    if ( !req.has( "jdbc" ) && current.has( "jdbc" ) && req.isObject() ) {
      ( (com.fasterxml.jackson.databind.node.ObjectNode) req ).set( "jdbc", current.get( "jdbc" ) );
    }
    JsonNode list = SourceRegistry.normalize( req );
    List<String> conns = connectionNames.get();
    List<String> cats = catalogNames.get();
    for ( JsonNode s : list.path( "sql" ) ) {
      if ( !conns.contains( Json.text( s, "name", "" ) ) ) {
        throw new Json.BadRequest( "No connection named " + Json.text( s, "name", "" ) );
      }
    }
    for ( JsonNode s : list.path( "olap" ) ) {
      if ( !cats.contains( Json.text( s, "name", "" ) ) ) {
        throw new Json.BadRequest( "No Mondrian catalog named " + Json.text( s, "name", "" ) );
      }
    }
    registry.write( list );
    JsonNode saved = registry.read();
    return new Saved( 200, saved, null, SourceRegistry.etag( saved ) );
  }

  /** A refused save: nothing written; the list as it is now and its version, so the client can save from it. */
  private static Saved refused( int status, String error, String code, JsonNode current, String tag ) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "error", error );
    out.put( "code", code );
    out.put( "approved", current );
    return new Saved( status, out, error, tag );
  }

  private static Response withTag( Response r, String tag ) {
    return Response.fromResponse( r ).header( HttpHeaders.ETAG, tag ).build();
  }

  @POST
  @Path( "/query" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response query( String body ) {
    try {
      JsonNode req = Json.parse( body );
      JsonNode source = sourceFor( req.path( "source" ), Json.text( req, "path", null ) );
      Map<String, List<String>> params = new LinkedHashMap<>();
      req.path( "params" ).fields().forEachRemaining( e -> {
        List<String> vs = new ArrayList<>();
        e.getValue().forEach( v -> vs.add( v.asText() ) );
        params.put( e.getKey(), vs );
      } );
      return Json.ok( SourceQuery.run( source, params, req.path( "limit" ).asInt( 1000 ), registry ) );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "Source query failed", e );
      return Json.error( 500, rootMessage( e ) );
    }
  }

  /**
   * The source to run: the request's own (with the Write Report Queries permission), else the one saved in the file
   * at path (read permission is the repository's). Without the permission a request may not carry its own query. A
   * request whose query was left out, because its user can't change the file (CWBA-448), runs the saved one too.
   */
  public static JsonNode sourceFor( JsonNode requested, String path ) {
    return sourceFor( requested, path, Access.canWriteQueries() );
  }

  public static JsonNode sourceFor( JsonNode requested, String path, boolean mayWrite ) {
    return sourceFor( requested, path, mayWrite, SourcesResource::savedReport );
  }

  static JsonNode sourceFor( JsonNode requested, String path, boolean mayWrite, java.util.function.Function<String, JsonNode> files ) {
    if ( requested.isObject() && mayWrite && !Json.text( requested, "query", "" ).isBlank() ) {
      return requested;
    }
    if ( path == null || path.isBlank() ) {
      if ( mayWrite ) {
        throw new Json.BadRequest( "Missing required field 'query'" );
      }
      throw new SecurityException( "Writing report queries needs the Write Report Queries permission; open the saved report instead" );
    }
    JsonNode saved = files.apply( path ).path( "source" );
    if ( !saved.isObject() ) {
      throw new Json.BadRequest( path + " has no query data source" );
    }
    return saved;
  }

  /** A saved report's settings: a Studio report (.xtable), or the Quick settings of a .prpt (CWBA-706). */
  static JsonNode savedReport( String path ) {
    return path.toLowerCase( java.util.Locale.ROOT ).endsWith( ".prpt" )
      ? com.crosswalkdata.studio.reporting.designer.QuickResource.readableSettings( path )
      : ReportCompiler.readRepositoryJson( path );
  }

  static List<String> connections() {
    IDatasourceMgmtService ds = PentahoSystem.get( IDatasourceMgmtService.class, PentahoSessionHolder.getSession() );
    try {
      List<String> out = new ArrayList<>();
      if ( ds != null ) {
        ds.getDatasources().forEach( c -> out.add( c.getName() ) );
      }
      return out;
    } catch ( Exception e ) {
      throw new IllegalStateException( "Could not list the connections", e );
    }
  }

  static List<org.pentaho.database.model.IDatabaseConnection> datasources() {
    IDatasourceMgmtService ds = PentahoSystem.get( IDatasourceMgmtService.class, PentahoSessionHolder.getSession() );
    try {
      return ds == null ? List.of() : ds.getDatasources();
    } catch ( Exception e ) {
      LOG.debug( "Could not list the connections' types", e );
      return List.of();
    }
  }

  /** The names of the approved SQL connections. */
  static java.util.Set<String> approvedSql( JsonNode approved ) {
    java.util.Set<String> out = new java.util.HashSet<>();
    approved.path( "sql" ).forEach( n -> out.add( n.path( "name" ).asText( "" ) ) );
    return out;
  }

  /**
   * CWBA-1280: {name: database type} of the connections in {@code visible} (all of them when null). Nothing else of a
   * connection leaves the server: no host, port, database, user, password or options.
   */
  static Map<String, String> types( List<org.pentaho.database.model.IDatabaseConnection> all, java.util.Set<String> visible ) {
    Map<String, String> out = new java.util.TreeMap<>();
    for ( org.pentaho.database.model.IDatabaseConnection c : all ) {
      String name = c.getName();
      if ( name == null || ( visible != null && !visible.contains( name ) ) ) {
        continue;
      }
      org.pentaho.database.model.IDatabaseType t = c.getDatabaseType();
      out.put( name, t == null || t.getName() == null ? "" : t.getName() );
    }
    return out;
  }

  static List<String> catalogs() {
    IOlapService olap = PentahoSystem.get( IOlapService.class, "IOlapService", PentahoSessionHolder.getSession() );
    try {
      return olap == null ? List.of() : olap.getCatalogNames( PentahoSessionHolder.getSession() );
    } catch ( Exception e ) {
      throw new IllegalStateException( "Could not list the Mondrian catalogs", e );
    }
  }

  static String rootMessage( Throwable e ) {
    Throwable t = e;
    while ( t.getCause() != null && t.getCause() != t ) {
      t = t.getCause();
    }
    return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
  }
}
