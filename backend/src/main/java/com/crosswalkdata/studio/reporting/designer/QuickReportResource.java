/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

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
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import com.crosswalkdata.studio.reporting.prd.QuickReportConversion;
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
  private final java.util.function.BooleanSupplier admin;
  private final java.util.function.BooleanSupplier quickInPrpt;

  public QuickReportResource() {
    this( QuickReportConversion::convert, () -> PentahoSystem.get( IUnifiedRepository.class ), com.crosswalkdata.studio.reporting.sources.Access::isAdmin,
      QuickSettings::enabled );
  }

  QuickReportResource( Converter converter, Supplier<IUnifiedRepository> repository ) {
    this( converter, repository, () -> false, () -> false );
  }

  QuickReportResource( Converter converter, Supplier<IUnifiedRepository> repository, java.util.function.BooleanSupplier admin,
    java.util.function.BooleanSupplier quickInPrpt ) {
    this.converter = converter;
    this.repository = repository;
    this.admin = admin;
    this.quickInPrpt = quickInPrpt;
  }

  private QuickMigration migration() {
    return new QuickMigration( repository.get(), converter, quickInPrpt );
  }

  /**
   * RD-14.5 (CWBA-385): an administrator converts every Quick report in a folder and its sub-folders, {@code {folder,
   * dryRun}}. Each gets a .prpt next to it with its permissions; the Quick reports stay as they are.
   */
  @POST
  @Path( "/migration" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response migrateFolder( String body ) {
    return DesignerResource.response( migrate( body ) );
  }

  Answer migrate( String body ) {
    if ( !admin.getAsBoolean() ) {
      return Answer.error( 403, "Converting all Quick reports is for administrators" );
    }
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
    try {
      return new Answer( 200, migration().folder( Json.text( req, "folder", null ), req.path( "dryRun" ).asBoolean( true ) ) );
    } catch ( Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( Exception e ) {
      return failed( Json.text( req, "folder", "?" ), e );
    } finally {
      OpenLimit.release( slots );
    }
  }

  /** The schedules that name each Quick report ("name (owner)"), read once per request. */
  interface Schedules {
    java.util.Map<String, java.util.List<String>> byInputFile() throws Exception;
  }

  Schedules schedules = () -> {
    org.pentaho.platform.api.scheduler2.IScheduler s = PentahoSystem.get( org.pentaho.platform.api.scheduler2.IScheduler.class, "IScheduler2", null );
    java.util.Map<String, java.util.List<String>> out = new java.util.HashMap<>();
    if ( s == null ) {
      throw new IllegalStateException( "the scheduler isn't available" );
    }
    for ( org.pentaho.platform.api.scheduler2.IJob j : s.getJobs( job -> true ) ) {
      Object in = j.getJobParams() == null ? null : j.getJobParams().get( "ActionAdapterQuartzJob-StreamProvider-InputFile" );
      if ( in != null ) {
        out.computeIfAbsent( String.valueOf( in ), k -> new java.util.ArrayList<>() ).add( j.getJobName() + " (" + j.getUserName() + ")" );
      }
    }
    return out;
  };

  /**
   * RD-14.5: "Remove originals" (administrators), {@code {folder, confirm}}: without {@code confirm}, the converted
   * Quick reports that would go to the trash, the schedules that still name them, and the confirmation for that list;
   * with it, they go to the trash. Quick reports that weren't converted, or changed since, are kept and listed.
   */
  @POST
  @Path( "/migration/originals" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response removeOriginals( String body ) {
    return DesignerResource.response( originals( body ) );
  }

  Answer originals( String body ) {
    if ( !admin.getAsBoolean() ) {
      return Answer.error( 403, "Removing the converted Quick reports is for administrators" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Answer.error( 400, "The request isn't valid JSON" );
    }
    try {
      // the schedules are read first: without them nobody could be told what stops, so nothing is removed
      java.util.Map<String, java.util.List<String>> byFile = schedules.byInputFile();
      return new Answer( 200, migration().originals( Json.text( req, "folder", null ), Json.text( req, "confirm", null ),
        p -> byFile.getOrDefault( p, java.util.List.of() ) ) );
    } catch ( Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( Exception e ) {
      return failed( Json.text( req, "folder", "?" ), e );
    }
  }

  /** RD-14.5: converts one Quick report when it is opened, {@code {path}}, if the signed-in user may. */
  @POST
  @Path( "/migration/file" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response migrateFile( String body ) {
    return DesignerResource.response( migrateOne( body ) );
  }

  Answer migrateOne( String body ) {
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
    try {
      QuickMigration.Result r = migration().file( Json.text( req, "path", null ), req.path( "dryRun" ).asBoolean( false ) );
      return new Answer( 200, r.json() );
    } catch ( Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } finally {
      OpenLimit.release( slots );
    }
  }

  /**
   * RD-14.5: where a converted Quick report's .prpt is, {@code {target}} (null when it isn't converted, can't be read, or
   * the Quick report changed since; then {@code changedSince} names the .prpt).
   */
  @GET
  @Path( "/migration/target" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response migrationTarget( @QueryParam( "path" ) String path ) {
    ObjectNode out = Json.MAPPER.createObjectNode();
    QuickMigration.Link link = migration().link( path );
    out.put( "target", link.target() );
    out.put( "changedSince", link.changedSince() );
    return DesignerResource.response( new Answer( 200, out ) );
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
      JsonNode file = read( path );
      java.util.List<String> notes = new java.util.ArrayList<>( QuickReportConversion.notes( file ) );
      // CWBA-714: what the copy won't add up as Studio does, named before the copy is made
      String model;
      try {
        model = new com.crosswalkdata.studio.reporting.prd.PrptExporter().modelNote( file );
      } catch ( RuntimeException | LinkageError e ) {
        model = null; // the other notes still help
      }
      if ( model != null ) {
        notes.add( model );
      }
      out.set( "notes", Json.MAPPER.valueToTree( notes ) );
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
