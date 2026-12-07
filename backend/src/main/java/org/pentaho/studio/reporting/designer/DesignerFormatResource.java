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
