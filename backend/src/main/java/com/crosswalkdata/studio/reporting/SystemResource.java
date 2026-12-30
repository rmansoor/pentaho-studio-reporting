/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.Map;

/** GET /pentaho/plugin/studio-reporting/api/system/status - health + (re)registers the .xtable extension. */
@Path( "/studio-reporting/api/system" )
public class SystemResource {
  @GET
  @Path( "/status" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response status() {
    String ext = ReportingLifecycleListener.EXTENSIONS.ensureRegistered();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "plugin", "studio-reporting" );
    m.put( "version", "0.1.0" );
    m.put( "extensions", ext );
    m.put( "extensionsReady", ReportingLifecycleListener.EXTENSIONS.isReady( ext ) );
    return Json.ok( m );
  }
}
