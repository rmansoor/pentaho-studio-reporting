package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.reporting.prd.QuickReportConversion;
import org.pentaho.studio.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Opening a Quick report (.xtable) in the web Report Designer (RD-7.4, CWBA-262):
 * /pentaho/plugin/studio-reporting/api/quick-report/conversion.
 * <ul>
 * <li>{@code GET ?path=}: {@code {notes}}, what the converted report won't keep. Nothing is run or written.</li>
 * <li>{@code POST {path, target}}: converts the saved Quick report to a new .prpt at {@code target}. 409 when a file is
 * already there, which may hold work done in the Designer. The Quick report itself is never written.</li>
 * </ul>
 * Files are read and written as the signed-in user, so the repository's own permissions apply.
 */
@Path( "/studio-reporting/api/quick-report" )
public class QuickReportResource {
  private static final Log LOG = LogFactory.getLog( QuickReportResource.class );
  /** The largest Quick report read: they are a few KB. */
  static final int MAX_BYTES = 5 * 1024 * 1024;

  interface Converter {
    byte[] convert( JsonNode file ) throws Exception;
  }

  private final Converter converter;
  private final Supplier<IUnifiedRepository> repository;

  public QuickReportResource() {
    this( QuickReportConversion::convert, () -> PentahoSystem.get( IUnifiedRepository.class ) );
  }

  QuickReportResource( Converter converter, Supplier<IUnifiedRepository> repository ) {
    this.converter = converter;
    this.repository = repository;
  }

  @GET
  @Path( "/conversion" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response conversionNotes( @QueryParam( "path" ) String path ) {
    return DesignerResource.response( notes( path ) );
  }

  Answer notes( String path ) {
    try {
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.set( "notes", Json.MAPPER.valueToTree( QuickReportConversion.notes( read( path ) ) ) );
      return new Answer( 200, out );
    } catch ( Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( NotFound e ) {
      return Answer.error( 404, e.getMessage() );
    } catch ( Exception e ) {
      return failed( path, e );
    }
  }

  @POST
  @Path( "/conversion" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response conversion( String body ) {
    return DesignerResource.response( convert( body ) );
  }

  Answer convert( String body ) {
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Answer.error( 400, "The request isn't valid JSON" );
    }
    Semaphore slots = OpenLimit.acquire( DesignerResource.currentUser() );
    if ( slots == null ) {
      return Answer.error( 429, OpenLimit.busyMessage() );
    }
    String path = Json.text( req, "path", null );
    try {
      JsonNode file = read( path );
      return DesignerResource.createReport( repository, Json.text( req, "target", null ), "Converted from " + path, title -> converter.convert( file ) );
    } catch ( Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( NotFound e ) {
      return Answer.error( 404, e.getMessage() );
    } catch ( Exception e ) {
      return failed( path, e );
    } finally {
      OpenLimit.release( slots );
    }
  }

  private static final class NotFound extends Exception {
    NotFound( String message ) {
      super( message );
    }
  }

  private static Answer failed( String path, Exception e ) {
    String id = UUID.randomUUID().toString().substring( 0, 8 );
    LOG.error( "Converting " + path + " for the designer failed [" + id + "]", e );
    return Answer.error( 500, "The report couldn't be read (error " + id + ")" );
  }

  private JsonNode read( String path ) throws NotFound, IOException {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) ) {
      throw new Json.BadRequest( "path must be a repository path to a Quick report (.xtable)" );
    }
    IUnifiedRepository repo = repository.get();
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      // also what a user without read permission gets: the repository hides the file
      throw new NotFound( "No such report: " + path );
    }
    byte[] bytes;
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      bytes = in.readNBytes( MAX_BYTES + 1 );
    }
    if ( bytes.length > MAX_BYTES ) {
      throw new Json.BadRequest( "The report is too large to convert" );
    }
    JsonNode file;
    try {
      file = Json.parse( new String( bytes, StandardCharsets.UTF_8 ) );
    } catch ( RuntimeException e ) {
      throw new Json.BadRequest( path + " isn't a Quick report" );
    }
    if ( !"report".equals( Json.text( file, "kind", "" ) ) ) {
      throw new Json.BadRequest( path + " isn't a Quick report" );
    }
    return file;
  }
}
