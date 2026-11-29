package org.pentaho.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.studio.common.ExportSupport;
import org.pentaho.studio.util.Json;

/**
 * Server-rendered exports: POST /pentaho/plugin/studio-reporting/api/export/{pdf|csv}
 * Body: {"file": <.xtable document incl. exec snapshot>}
 */
@Path( "/studio-reporting/api/export" )
public class ExportResource {
  private static final Log LOG = LogFactory.getLog( ExportResource.class );

  @POST
  @Path( "/{format}" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response export( @PathParam( "format" ) String format, String body ) {
    try {
      JsonNode req = Json.parse( body );
      return ExportSupport.respond( new ReportExecutor().toTable( req.path( "file" ) ), format, null );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.warn( "export failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }
}
