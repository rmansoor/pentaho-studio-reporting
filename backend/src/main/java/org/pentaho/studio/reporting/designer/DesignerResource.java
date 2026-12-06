package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.studio.util.Json;

import java.io.InputStream;

/**
 * The web Report Designer's document API (RD-0, CWBA-209): /pentaho/plugin/studio-reporting/api/designer/*.
 * Files are read as the signed-in user, so the repository's own permissions apply.
 */
@Path( "/studio-reporting/api/designer" )
public class DesignerResource {
  private static final Log LOG = LogFactory.getLog( DesignerResource.class );

  /** RD-0.1 (CWBA-223): a .prpt as the designer's JSON document (see {@link DocumentReader}). */
  @GET
  @Path( "/document" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response document( @QueryParam( "path" ) String path ) {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
    }
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        // also what a user without read permission gets: the repository hides the file
        return Json.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Json.error( 413, "The report is too large to open in the web designer" );
      }
      byte[] bytes;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        bytes = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      ObjectNode doc = DocumentReader.read( DocumentIO.parse( bytes ), LocaleHelper.getLocale() );
      doc.put( "path", path );
      // what a save checks against (RD-0.2): the file must not have changed since it was opened
      doc.put( "fileVersion", f.getVersionId() == null ? null : String.valueOf( f.getVersionId() ) );
      doc.put( "lastModified", f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime() );
      return Json.ok( doc );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "Opening " + path + " in the designer failed", e );
      return Json.error( 500, "The report couldn't be read: " + e.getMessage() );
    }
  }
}
