/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.studio.util.Json;

import java.io.InputStream;
import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * RD-7.1 (CWBA-259): POST /plugin/studio-reporting/api/designer/preview — one page of the designer's current, unsaved
 * document, run as the signed-in user ({@link ReportPreview}). Body: {path, fileVersion, lastModified, document (as a
 * save sends them), values (as the parameter preview takes them), page (0-based), view, seq}.
 * <p>
 * The page comes back inside JSON, never as an HTML page of this server. A document with changes needs write access to
 * the file, as saving it does: without it, its edits could be run by someone who could never save them.
 */
@Path( "/studio-reporting/api/designer/preview" )
public class DesignerPreviewResource {
  private static final Log LOG = LogFactory.getLog( DesignerPreviewResource.class );
  static Supplier<IUnifiedRepository> repository = () -> PentahoSystem.get( IUnifiedRepository.class );

  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response preview( String body ) {
    Answer a = answer( body );
    return a.status == 200 ? Json.ok( a.body ) : Json.error( a.status, a.body.get( "error" ).asText() );
  }

  /** The answer, apart from its HTTP form (tests have no JAX-RS runtime). */
  record Answer( int status, ObjectNode body ) {
    static Answer error( int status, String message ) {
      return new Answer( status, Json.MAPPER.createObjectNode().put( "error", message ) );
    }
  }

  static Answer answer( String body ) {
    if ( body == null || body.length() > DesignerResource.MAX_SAVE_CHARS ) {
      return Answer.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Answer.error( 400, "The request isn't valid JSON" );
    }
    String path = Json.text( req, "path", null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) || !req.path( "document" ).isObject() ) {
      return Answer.error( 400, "path (a .prpt) and document are required" );
    }
    String view = req.path( "view" ).asText( "" );
    if ( !view.matches( "[A-Za-z0-9-]{1,64}" ) ) {
      return Answer.error( 400, "view names the preview asking (letters, digits and -)" );
    }
    try ( PreviewRun run = PreviewRun.start( DesignerResource.currentUser(), view, req.path( "seq" ).asLong( 0 ) ) ) {
      return run( req, path, run );
    } catch ( PreviewRun.Stopped s ) {
      return Answer.error( s.reason.status, s.getMessage() );
    } catch ( PrptLimits.TooLarge t ) {
      return Answer.error( 413, t.getMessage() );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Answer.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Answer.error( 403, e.getMessage() );
    } catch ( Exception | StackOverflowError e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "A report preview failed [" + id + "]: " + PreviewRules.kinds( e ) );
      LOG.debug( "Previewing " + path + " failed [" + id + "]", e );
      boolean query = false;
      for ( Throwable t = e; t != null && !query; t = t.getCause() == t ? null : t.getCause() ) {
        query = t instanceof ReportDataFactoryException;
      }
      return query ? Answer.error( 422, "A query of the report couldn't be run (error " + id + ")" )
        : Answer.error( 500, "The report couldn't be previewed (error " + id + ")" );
    }
  }

  private static Answer run( JsonNode req, String path, PreviewRun run ) throws Exception {
    IUnifiedRepository repo = repository.get();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      return Answer.error( 404, "No such report: " + path );
    }
    if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
      return Answer.error( 413, "The report is too large to open in the web designer" );
    }
    if ( DesignerResource.changed( f, req ) ) {
      return Answer.error( 409, "The report was changed since you opened it; reopen it to see the changes" );
    }
    QuickBase.check( repo, f, req );
    byte[] prpt;
    // making the .prpt costs what a save does, and shares its limit; running the report has PreviewRun's
    Semaphore slot = OpenLimit.acquire( DesignerResource.currentUser() );
    if ( slot == null ) {
      return Answer.error( 429, OpenLimit.busyMessage() );
    }
    try {
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      if ( stored.length > DocumentIO.MAX_BYTES ) {
        return Answer.error( 413, "The report is too large to open in the web designer" );
      }
      prpt = QuickBase.edited( stored, req );
      if ( prpt == null ) {
        prpt = stored;
      } else if ( !repo.hasAccess( path, EnumSet.of( RepositoryFilePermission.WRITE ) ) ) {
        return Answer.error( 403, "You can't save changes to this report, so they can't be previewed" );
      }
    } finally {
      OpenLimit.release( slot );
    }
    run.check();
    ObjectNode out = ReportPreview.render( prpt, req.get( "values" ), req.path( "page" ).asInt( 0 ), run,
      ReportPreview.locale( req.path( "locale" ).asText( "" ) ) );
    return new Answer( 200, out );
  }
}
