package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.studio.util.Json;

import java.util.TimeZone;

/** RD-2.4 (CWBA-242): POST /plugin/studio-reporting/api/designer/format/preview, in the signed-in user's locale. */
@Path( "/studio-reporting/api/designer/format" )
public class DesignerFormatResource {
  private static final int MAX_BODY = 16 * 1024;

  /**
   * RD-2.5 (CWBA-243): POST .../format/conditional {path, field, rules, group, groupFields, format}: Quick report's
   * conditional formatting rules compiled for a designer element (see {@link DesignerConditional}).
   */
  @POST
  @Path( "conditional" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response conditional( String body ) {
    if ( body == null || body.length() > MAX_BODY ) {
      return Json.error( 413, "The request is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    String path = Json.text( req, "path", null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
    }
    String user = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() == null ? ""
      : org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession().getName();
    java.util.concurrent.Semaphore slot = OpenLimit.acquire( user );
    if ( slot == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
    }
    try {
      org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
        org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
      org.pentaho.platform.api.repository2.unified.RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Json.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Json.error( 413, "The report is too large to open in the web designer" );
      }
      String version = f.getVersionId() != null ? String.valueOf( f.getVersionId() )
        : String.valueOf( f.getLastModifiedDate() == null ? 0 : f.getLastModifiedDate().getTime() );
      org.pentaho.reporting.engine.classic.core.MasterReport report = org.pentaho.studio.reporting.designer.layout.ReportCache.get(
        org.pentaho.studio.reporting.designer.layout.ReportCache.key( user, path, version ), () -> {
          try ( java.io.InputStream in = repo.getDataForRead( f.getId(),
            org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData.class ).getInputStream() ) {
            byte[] bytes = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
            return new org.pentaho.studio.reporting.designer.layout.ReportCache.Parsed( DocumentIO.parse( bytes ), bytes.length );
          }
        } );
      return Json.ok( DesignerConditional.compile( req, report ) );
    } catch ( DocumentApplier.Refused r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( Exception e ) {
      return Json.error( 500, "The rules couldn't be compiled" );
    } finally {
      OpenLimit.release( slot );
    }
  }

  @POST
  @Path( "preview" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response preview( String body ) {
    if ( body == null || body.length() > MAX_BODY ) {
      return Json.error( 413, "The request is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    return Json.ok( DesignerFormats.preview( req, LocaleHelper.getLocale(), TimeZone.getDefault() ) );
  }
}
