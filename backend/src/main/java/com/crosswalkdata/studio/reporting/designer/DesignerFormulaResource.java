/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.util.Json;

import java.util.Map;

/**
 * RD-2.2 (CWBA-240): the formula editor's API under /plugin/studio-reporting/api/designer/formula.
 * <ul>
 * <li>GET functions: LibFormula's functions by category, with descriptions and parameters;</li>
 * <li>POST check {formula}: where it fails, which functions and fields it uses;</li>
 * <li>POST check-all {formulas}: the same for each of a report's formulas (RD-12.3, the inspections panel);</li>
 * <li>POST evaluate {formula, values} or {formula, path} (and {settings, rebuilt} after a Quick change): the result against the values given, or against the first
 * row of the stored report's query (read as the signed-in user, under the field list's rules).</li>
 * </ul>
 */
@Path( "/studio-reporting/api/designer/formula" )
public class DesignerFormulaResource {
  private static final int MAX_BODY = 64 * 1024;

  @GET
  @Path( "functions" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response functions() {
    return Json.ok( DesignerFormulas.functions( LocaleHelper.getLocale() ) );
  }

  @POST
  @Path( "check" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response check( String body ) {
    JsonNode req = parse( body );
    return req == null ? Json.error( 400, "The request isn't valid" ) : Json.ok( DesignerFormulas.check( Json.text( req, "formula", "" ) ) );
  }

  /** RD-12.3: checks every formula of a report at once, for the inspections panel ({formulas: [...]}, at most 500). */
  @POST
  @Path( "check-all" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response checkAll( String body ) {
    JsonNode req = parse( body, DesignerFormulas.MAX_BATCH_BYTES );
    if ( req == null ) {
      return Json.error( 400, "The request isn't valid" );
    }
    try {
      return Json.ok( DesignerFormulas.checkAll( req.get( "formulas" ) ) );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 400, e.getMessage() );
    }
  }

  @POST
  @Path( "evaluate" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response evaluate( String body ) {
    JsonNode req = parse( body, MAX_BODY + QuickSettings.MAX_BYTES );
    if ( req != null && Json.text( req, "formula", "" ).length() > MAX_BODY || !QuickBase.in( req ) && body != null && body.length() > MAX_BODY ) {
      req = null;
    }
    if ( req == null ) {
      return Json.error( 400, "The request isn't valid" );
    }
    String formula = Json.text( req, "formula", "" );
    if ( req.has( "values" ) && req.get( "values" ).isObject() ) {
      // every evaluation takes the user's slot (review of #50), as reading the report's data does
      java.util.concurrent.Semaphore slot = OpenLimit.acquire( user() );
      if ( slot == null ) {
        return Json.error( 429, OpenLimit.busyMessage() );
      }
      try {
        return answer( DesignerFormulas.evaluate( formula, SystemValues.addTo( ( (ObjectNode) req.get( "values" ) ).deepCopy() ) ) );
      } finally {
        OpenLimit.release( slot );
      }
    }
    String path = Json.text( req, "path", null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "values or the path of a .prpt is required" );
    }
    // the check comes first: a formula that won't be evaluated doesn't run the query
    ObjectNode checked = DesignerFormulas.check( formula );
    if ( !checked.path( "ok" ).asBoolean() ) {
      return Json.ok( checked );
    }
    java.util.concurrent.Semaphore slot = OpenLimit.acquire( user() );
    if ( slot == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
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
      MasterReport report = QuickBase.report( repo, f, user(), req );
      ObjectNode values = JsonNodeFactory.instance.objectNode();
      for ( Map.Entry<String, Object> e : DesignerFields.firstRow( report ).entrySet() ) {
        Object v = e.getValue();
        if ( v instanceof Number ) {
          values.put( e.getKey(), new java.math.BigDecimal( v.toString() ) );
        } else if ( v instanceof Boolean ) {
          values.put( e.getKey(), (Boolean) v );
        } else if ( v != null ) {
          values.put( e.getKey(), String.valueOf( v ) );
        }
      }
      ObjectNode out = DesignerFormulas.evaluate( formula, SystemValues.addTo( values.deepCopy() ) );
      out.set( "row", values );
      return answer( out );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      return Json.error( 500, "The formula couldn't be evaluated against the report's data" );
    } finally {
      OpenLimit.release( slot );
    }
  }

  /** An evaluation's answer; a full server pool is 429 (try again). */
  private static Response answer( ObjectNode out ) {
    return out.path( "busy" ).asBoolean() ? Json.error( 429, out.path( "error" ).asText() ) : Json.ok( out );
  }

  private static JsonNode parse( String body ) {
    return parse( body, MAX_BODY );
  }

  private static JsonNode parse( String body, int max ) {
    if ( body == null || body.length() > max ) {
      return null;
    }
    try {
      return Json.parse( body );
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  private static String user() {
    IPentahoSession s = PentahoSessionHolder.getSession();
    return s == null || s.getName() == null ? "" : s.getName();
  }
}
