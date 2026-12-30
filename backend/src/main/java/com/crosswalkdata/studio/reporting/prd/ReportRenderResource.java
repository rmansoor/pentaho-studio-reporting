/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportProcessingException;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.SinglePageFlowSelector;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.FileSystemURLRewriter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.PageableHtmlOutputProcessor;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.stream.StreamRepository;
import org.pentaho.studio.common.ExportSupport;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Engine-rendered report output (CWBA-88): POST /pentaho/plugin/studio-reporting/api/report/render/{format}
 * with body {"file": <.xtable incl. exec snapshot>, "params": {"<filter id>": ["value", ...]}}.
 *
 * <p>Every format goes through {@link ReportCompiler} and the Pentaho Reporting classic engine, so PDF, Excel,
 * RTF, CSV and HTML show the same rows, groups and totals:</p>
 * <ul>
 *   <li>{@code pdf}, {@code xlsx} (numeric cells keep their number formats), {@code rtf}, {@code csv}</li>
 *   <li>{@code html}: the whole report as one HTML document; with {@code ?page=N} (0-based) one page of the
 *   paginated layout, and the response header {@code X-Page-Count} carries the number of pages (for the
 *   editor's print-layout preview, CWBA-89).</li>
 *   <li>{@code prpt}: the compiled report bundle, for Report Designer (CWBA-91).</li>
 * </ul>
 */
@Path( "/studio-reporting/api/report" )
public class ReportRenderResource {

  /**
   * The file to run (CWBA-104): a report on a query data source runs the query saved in its file (request "sourcePath")
   * unless the caller is an author; a query sent in the request is never run for others.
   */
  static JsonNode guarded( JsonNode req ) {
    JsonNode file = req.path( "file" );
    if ( !com.crosswalkdata.studio.reporting.sources.SourceQuery.has( file ) ) {
      return file;
    }
    JsonNode source = com.crosswalkdata.studio.reporting.sources.SourcesResource.sourceFor( file.path( "source" ), Json.text( req, "sourcePath", null ) );
    com.fasterxml.jackson.databind.node.ObjectNode f = file.deepCopy();
    f.set( "source", source );
    return f;
  }
  private static final Log LOG = LogFactory.getLog( ReportRenderResource.class );
  static final List<String> FORMATS = ReportOutput.FORMATS;
  /** Set when the columns don't fit the page even at the smallest font (CWBA-1273). */
  static final String TOO_WIDE_HEADER = "X-Studio-Too-Wide";
  static final List<String> PAGED = List.of( "pdf", "rtf", "html" );

  @POST
  @Path( "/render/{format}" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response render( @PathParam( "format" ) String format, @QueryParam( "page" ) Integer page, String body ) {
    try {
      if ( !FORMATS.contains( format ) ) {
        return Json.error( 400, "Format must be one of " + String.join( ", ", FORMATS ) );
      }
      JsonNode req = Json.parse( body );
      JsonNode file = guarded( req );
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      Integer pages = null;
      String title = Json.text( file, "title", "report" );
      String user = sessionUser();
      List<String> roles = user == null ? null : roles( user );
      if ( "html".equals( format ) && page != null && roles != null ) {
        // CWBA-827: the editor's print layout, paginated once per user, roles, locale, report and prompt values
        String key = PreviewPages.key( user, roles, org.pentaho.platform.util.messages.LocaleHelper.getLocale() + "\n"
          + file.toString() + "\n" + req.path( "params" ).toString() );
        PreviewPages.Page p = PreviewPages.shared().page( key, user, page, () -> new ReportCompiler().compile( file, params( req.path( "params" ) ) ) );
        buf.write( p.html() );
        pages = p.pages();
        Response r = ExportSupport.download( buf.toByteArray(), title, format, MIME.get( format ), true );
        return Response.fromResponse( r ).header( "X-Page-Count", pages ).header( "Cache-Control", "no-store" )
          .header( "Access-Control-Expose-Headers", "X-Page-Count" ).build();
      }
      MasterReport report = new ReportCompiler().compile( file, params( req.path( "params" ) ) );
      if ( "html".equals( format ) && page != null ) {
        pages = pagedHtml( report, page, buf );
      } else if ( "prpt".equals( format ) ) {
        buf.write( new PrptExporter().export( file, params( req.path( "params" ) ) ).bytes );
      } else {
        ReportOutput.write( report, format, buf );
      }
      Response r = ExportSupport.download( buf.toByteArray(), title, format, MIME.get( format ), "html".equals( format ) );
      if ( PAGED.contains( format ) && ReportCompiler.tooWide( report ) ) {
        // CWBA-1273: exported anyway; the editor suggests landscape or fewer columns
        r = Response.fromResponse( r ).header( TOO_WIDE_HEADER, "1" ).build();
      }
      return pages == null ? r : Response.fromResponse( r ).header( "X-Page-Count", pages )
        .header( "Access-Control-Expose-Headers", "X-Page-Count" ).build();
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      String refused = com.crosswalkdata.studio.reporting.meta.MetadataResource.refusal( e );
      if ( refused != null ) {
        return Json.error( 400, refused ); // CWBA-529: a condition SQL can't do as written
      }
      LOG.warn( "Report render failed", e );
      return Json.error( 500, e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
  }

  static final Map<String, String> MIME = ReportOutput.MIME;

  /** The signed-in user, or null outside a request. */
  static String sessionUser() {
    org.pentaho.platform.api.engine.IPentahoSession s = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    return s == null || s.getName() == null || s.getName().isBlank() ? null : s.getName();
  }

  /**
   * The user's roles, as row rules read them; null when they can't be read, and then nothing is kept for the user
   * (pages are laid out fresh each time), so a change of roles can't be missed.
   */
  static List<String> roles( String user ) {
    try {
      org.pentaho.platform.api.engine.IUserRoleListService service =
        org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.engine.IUserRoleListService.class );
      return service == null ? null : service.getRolesForUser( null, user );
    } catch ( RuntimeException | LinkageError e ) {
      return null;
    }
  }

  /**
   * The report as laid out by the pre-engine table renderer ({@link com.crosswalkdata.studio.reporting.ReportExecutor},
   * still behind the dashboards' {@code xtable.tableData} bean), as TableData JSON. Read-only; used by the
   * old-vs-engine parity suite (CWBA-92, scripts/parity.py). Body {"file": <.xtable incl. exec>}.
   */
  @POST
  @Path( "/table" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response table( String body ) {
    try {
      JsonNode file = guarded( Json.parse( body ) );
      String json = org.pentaho.studio.common.TableDataJson.write( new com.crosswalkdata.studio.reporting.ReportExecutor().toTable( file ) );
      return Response.ok( json, MediaType.APPLICATION_JSON ).header( "Cache-Control", "no-store" ).build();
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      String refused = com.crosswalkdata.studio.reporting.meta.MetadataResource.refusal( e );
      if ( refused != null ) {
        return Json.error( 400, refused ); // CWBA-529: a condition SQL can't do as written
      }
      LOG.warn( "Report table failed", e );
      return Json.error( 500, e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
  }

  /**
   * Saves the report as a Report Designer bundle next to its .xtable (CWBA-91): POST
   * .../report/save-prpt with {"file": <.xtable incl. exec>, "path": "/home/admin/Sales.prpt"}. The .xtable
   * itself is never written; the copy is one-way. Responds {"path", "metadataEmbedded", "note"}.
   */
  @POST
  @Path( "/save-prpt" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response savePrpt( String body ) {
    try {
      JsonNode req = Json.parse( body );
      String path = Json.required( req, "path" );
      if ( !path.startsWith( "/" ) || !path.toLowerCase( java.util.Locale.ROOT ).endsWith( ".prpt" ) || path.contains( ".." ) ) {
        throw new Json.BadRequest( "path must be an absolute repository path ending in .prpt" );
      }
      if ( com.crosswalkdata.studio.reporting.designer.DraftStore.inDraftsFolder( path ) ) {
        throw new Json.BadRequest( com.crosswalkdata.studio.reporting.designer.DraftStore.REFUSED_TARGET );
      }
      PrptExporter.Bundle b = new PrptExporter().export( guarded( req ), params( req.path( "params" ) ) );
      try ( java.io.OutputStream os = new org.pentaho.platform.repository2.unified.fileio.RepositoryFileOutputStream( path ) ) {
        os.write( b.bytes );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "path", path );
      out.put( "metadataEmbedded", b.metadataEmbedded );
      out.put( "note", b.note );
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.warn( "Save as .prpt failed", e );
      return Json.error( 500, e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
  }

  /**
   * One page of the paginated HTML layout, through the engine's pageable HTML processor (as the platform's
   * report viewer does). The pageable processor writes one document per page, so a single stream holds one page.
   *
   * @param page 0-based page to render
   * @return the number of pages
   */
  static int pagedHtml( MasterReport report, int page, OutputStream out ) throws Exception {
    return InlineHtml.page( report, page, out );
  }


  /** Prompt values for this run: {"name": ["v1", "v2"]} (a single string is accepted too). */
  static Map<String, List<String>> params( JsonNode p ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    p.fields().forEachRemaining( e -> {
      List<String> vs = new ArrayList<>();
      if ( e.getValue().isArray() ) {
        e.getValue().forEach( v -> {
          if ( !v.isNull() ) {
            vs.add( v.asText() );
          }
        } );
      } else if ( !e.getValue().isNull() ) {
        vs.add( e.getValue().asText() );
      }
      out.put( e.getKey(), vs );
    } );
    return out;
  }
}
