/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.layout;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import com.crosswalkdata.studio.reporting.designer.DocumentIO;
import com.crosswalkdata.studio.reporting.designer.OpenLimit;
import com.crosswalkdata.studio.reporting.designer.QuickBase;
import org.pentaho.studio.util.Json;

import java.util.UUID;

/**
 * RD-1.1 (CWBA-230): GET /plugin/studio-reporting/api/designer/layout?path=… — where Report Designer's design view
 * would draw the report's bands and elements ({@link DesignLayout}). The file is read as the signed-in user; the
 * parsed report is kept for the editing session ({@link ReportCache}).
 */
@Path( "/studio-reporting/api/designer/layout" )
public class DesignerLayoutResource {
  private static final Log LOG = LogFactory.getLog( DesignerLayoutResource.class );

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response layout( @QueryParam( "path" ) String path, @QueryParam( "focus" ) String focus ) {
    return layout( path, null, focus );
  }

  /**
   * RD-1.2 (CWBA-231): the layout of the designer's current, unsaved document. Body: {path, document}, and {settings, rebuilt}
   * after a Quick change ({@link QuickBase}). The edits are
   * applied to a copy of the cached report (as a save would apply them, with the same refusals) and the copy is laid
   * out; boxes come back in the document's ids, new elements included.
   */
  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response layoutOf( String body ) {
    if ( body == null || body.length() > 20 * 1024 * 1024 ) {
      return Json.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    if ( !req.has( "document" ) ) {
      return Json.error( 400, "document is required" );
    }
    return layout( Json.text( req, "path", null ), req, Json.text( req, "focus", null ) );
  }

  /** @param edited the request with the edited document, or null for the stored report */
  private Response layout( String path, JsonNode edited, String focus ) {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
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
      QuickBase.check( repo, f, edited );
      MasterReport report = ReportCache.cached( QuickBase.key( user(), f, edited ) );
      if ( report == null ) {
        // a cache miss parses the file: it shares the user's limit with opening and saving (review of #38)
        java.util.concurrent.Semaphore slot = OpenLimit.acquireRead( user() );
        if ( slot == null ) {
          return Json.error( 429, OpenLimit.busyMessage() );
        }
        try {
          report = QuickBase.report( repo, f, user(), edited );
        } finally {
          OpenLimit.release( slot );
        }
      }
      ObjectNode out;
      if ( edited == null && focus != null ) {
        // RD-6.1: one sub-report of the stored report, on its own
        synchronized ( report ) {
          org.pentaho.reporting.engine.classic.core.SubReport sub = com.crosswalkdata.studio.reporting.designer.SubReports.find( report, focus, null );
          if ( sub == null ) {
            return Json.error( 404, "The report has no sub-report " + focus );
          }
          out = DesignLayout.layoutOf( com.crosswalkdata.studio.reporting.designer.SubReports.asReport( sub, report ), sub, focus, null );
        }
      } else if ( edited == null ) {
        synchronized ( report ) {
          out = DesignLayout.layout( report );
        }
      } else {
        // the cached report stays as stored: edits go to a copy (instance ids kept, so the layout can match boxes)
        org.pentaho.reporting.engine.classic.core.MasterReport copy;
        JsonNode stored;
        synchronized ( report ) {
          copy = report.derive( true );
          // the document was read from the stored report, so that is what its edits are measured against
          stored = com.crosswalkdata.studio.reporting.designer.DocumentReader.read( report, java.util.Locale.US );
        }
        java.util.Map<org.pentaho.reporting.engine.classic.core.Element, String> ids = new java.util.IdentityHashMap<>();
        QuickBase.apply( copy, stored, edited, ids );
        if ( focus != null ) {
          org.pentaho.reporting.engine.classic.core.SubReport sub = com.crosswalkdata.studio.reporting.designer.SubReports.find( copy, focus, ids );
          if ( sub == null ) {
            return Json.error( 404, "The report has no sub-report " + focus );
          }
          out = DesignLayout.layoutOf( com.crosswalkdata.studio.reporting.designer.SubReports.asReport( sub, copy ), sub, focus, ids );
        } else {
          out = DesignLayout.layout( copy, ids );
        }
      }
      out.put( "fileVersion", QuickBase.version( f ) );
      return Json.ok( out );
    } catch ( com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Laying out " + path + " for the designer failed [" + id + "]", e );
      return Json.error( 500, "The report's layout couldn't be computed (error " + id + ")" );
    }
  }

  private static String user() {
    IPentahoSession s = PentahoSessionHolder.getSession();
    return s == null || s.getName() == null ? "" : s.getName();
  }
}
