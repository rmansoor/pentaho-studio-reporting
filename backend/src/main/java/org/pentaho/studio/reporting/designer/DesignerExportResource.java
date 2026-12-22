/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.studio.util.Json;

import java.io.InputStream;
import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * RD-7.2 (CWBA-260): POST …/designer/export {path, document, format, values?, fileVersion} — the unsaved document
 * exported as PDF, XLSX, XLS, CSV, RTF, HTML, plain text or XML ({@link ReportExport}), downloaded. The same rules as
 * the preview: the document is checked as a save would check it, a changed document needs write access to the file,
 * and the run is bounded (rows, query time, total time, size). A parameter without a valid value answers 400 with the
 * parameter panel, as the preview shows it.
 */
@Path( "/studio-reporting/api/designer/export" )
public class DesignerExportResource {
  private static final Log LOG = LogFactory.getLog( DesignerExportResource.class );

  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  public Response export( String body ) {
    if ( body == null || body.length() > DesignerResource.MAX_SAVE_CHARS ) {
      return Json.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    String path = Json.text( req, "path", null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) || !req.path( "document" ).isObject() ) {
      return Json.error( 400, "path (a .prpt) and document are required" );
    }
    ReportExport.Format format = ReportExport.Format.of( Json.text( req, "format", "" ) );
    if ( format == null ) {
      return Json.error( 400, "format is one of pdf, xlsx, xls, csv, rtf, html, txt or xml" );
    }
    // its own view, so an export never replaces the preview that's open (and the user's run limit counts both)
    try ( PreviewRun run = PreviewRun.start( DesignerResource.currentUser(), "export-" + format.extension, 0 ) ) {
      byte[] prpt = edited( req, path );
      if ( prpt == null ) {
        return Json.error( 404, "No such report: " + path );
      }
      run.check();
      ReportExport.Result r = ReportExport.export( prpt, req.get( "values" ), format, run );
      if ( r.bytes() == null ) {
        return Response.status( 400 ).type( MediaType.APPLICATION_JSON ).entity( Json.MAPPER.writeValueAsString(
          r.parameters().put( "error", "Give the report's parameters valid values (in the preview) to export it" ) ) ).build();
      }
      String name = path.substring( path.lastIndexOf( '/' ) + 1 ).replaceAll( "(?i)\\.prpt$", "" ).replaceAll( "[^A-Za-z0-9 ._-]", "_" );
      return Response.ok( r.bytes(), format.contentType )
        .header( "Content-Disposition", "attachment; filename=\"" + name + "." + format.extension + "\"" )
        .header( "Cache-Control", "no-store" ).header( "X-Content-Type-Options", "nosniff" )
        // the export ran a query to its row limit: only the first rows are in the file
        .header( "X-Studio-Rows-Cut", r.rowsCut() ? String.valueOf( ReportExport.MAX_ROWS ) : null ).build();
    } catch ( PreviewRun.Stopped s ) {
      return Json.error( s.reason.status, message( s.reason ) );
    } catch ( Refusal r ) {
      return Json.error( r.status, r.getMessage() );
    } catch ( PrptLimits.TooLarge t ) {
      return Json.error( 413, t.getMessage() );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception | StackOverflowError e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "A report export failed [" + id + "]: " + PreviewRules.kinds( e ) );
      LOG.debug( "Exporting " + path + " failed [" + id + "]", e );
      boolean query = false;
      for ( Throwable t = e; t != null && !query; t = t.getCause() == t ? null : t.getCause() ) {
        query = t instanceof ReportDataFactoryException;
      }
      return query ? Json.error( 422, "A query of the report couldn't be run (error " + id + ")" )
        : Json.error( 500, "The report couldn't be exported (error " + id + ")" );
    }
  }

  private static String message( PreviewRun.Reason why ) {
    switch ( why ) {
      case TIME:
        return "The export took too long and was stopped. Filter the report's data, or set a row limit, to export it from the designer";
      case SIZE:
        return "The export is larger than " + ReportExport.MAX_BYTES / ( 1024 * 1024 ) + " MB; run the saved report to export it in full";
      default:
        return why.message;
    }
  }

  /** A request the export answers with a status and message. */
  private static final class Refusal extends RuntimeException {
    final int status;

    Refusal( int status, String message ) {
      super( message );
      this.status = status;
    }
  }

  /** The .prpt a save of the document would write (the stored one when it has no changes), checked as the preview does. */
  private static byte[] edited( JsonNode req, String path ) throws Exception {
    IUnifiedRepository repo = DesignerPreviewResource.repository.get();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      return null;
    }
    if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
      throw new Refusal( 413, "The report is too large to open in the web designer" );
    }
    if ( DesignerResource.changed( f, req ) ) {
      throw new Refusal( 409, "The report was changed since you opened it; reopen it to see the changes" );
    }
    QuickBase.check( repo, f, req );
    Semaphore slot = OpenLimit.acquire( DesignerResource.currentUser() );
    if ( slot == null ) {
      throw new Refusal( 429, OpenLimit.busyMessage() );
    }
    try {
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      if ( stored.length > DocumentIO.MAX_BYTES ) {
        throw new Refusal( 413, "The report is too large to open in the web designer" );
      }
      byte[] prpt = QuickBase.edited( stored, req );
      if ( prpt == null ) {
        return stored;
      }
      if ( !repo.hasAccess( path, EnumSet.of( RepositoryFilePermission.WRITE ) ) ) {
        throw new Refusal( 403, "You can't save changes to this report, so they can't be exported" );
      }
      return prpt;
    } finally {
      OpenLimit.release( slot );
    }
  }
}
