/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.studio.util.Json;

/** RD-0.3 (CWBA-225): GET /plugin/studio-reporting/api/designer/metadata, in the signed-in user's locale. */
@Path( "/studio-reporting/api/designer/metadata" )
public class DesignerMetadataResource {
  private static final Log LOG = LogFactory.getLog( DesignerMetadataResource.class );

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response metadata() {
    try {
      CacheControl cc = new CacheControl();
      cc.setPrivate( true );
      cc.setMaxAge( 3600 );
      return Response.ok( Json.MAPPER.writeValueAsString( DesignerMetadata.get( LocaleHelper.getLocale() ) ), MediaType.APPLICATION_JSON )
        .cacheControl( cc ).build();
    } catch ( Exception e ) {
      LOG.error( "Listing the designer metadata failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }
}
