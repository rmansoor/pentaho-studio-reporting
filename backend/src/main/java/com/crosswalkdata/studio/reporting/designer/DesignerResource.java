/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * The web Report Designer's document API (RD-0, CWBA-209): /pentaho/plugin/studio-reporting/api/designer/*.
 * Files are read as the signed-in user, so the repository's own permissions apply.
 */
@Path( "/studio-reporting/api/designer" )
public class DesignerResource {

  /** The answer to someone without Create Content who makes or saves a report (CWBA-783). */
  static final String NEEDS_CREATE = "Making and saving reports needs the Create Content permission, which you don't have";

  /**
   * Whether the caller may make or save reports (Create Content, CWBA-783). The repository refuses such writes too, but
   * with an error that reads as a crash; this answers 403 with a plain message first. Unit tests run without the
   * platform (its classes need Spring Security, which isn't on their class path); there the repository's own check is
   * left to decide. On a server the classes are always there.
   */
  static java.util.function.BooleanSupplier mayCreate = () -> {
    org.pentaho.platform.api.engine.IAuthorizationPolicy p;
    try {
      p = PentahoSystem.get( org.pentaho.platform.api.engine.IAuthorizationPolicy.class );
    } catch ( NoClassDefFoundError noPlatform ) {
      return true;
    }
    return p == null || p.isAllowed( "org.pentaho.repository.create" );
  };

  /** 403 for someone without Create Content, else null. */
  static DesignerPreviewResource.Answer refusedWithoutCreate() {
    return mayCreate.getAsBoolean() ? null : DesignerPreviewResource.Answer.error( 403, NEEDS_CREATE );
  }

  private static final Log LOG = LogFactory.getLog( DesignerResource.class );
  /** Parsing a report costs memory and CPU: at most this many opens per user at a time (review of #31). */
  static final int MAX_PARALLEL_PER_USER = OpenLimit.MAX_PARALLEL_PER_USER;

  /** RD-0.1 (CWBA-223): a .prpt as the designer's JSON document (see {@link DocumentReader}). */
  @GET
  @Path( "/document" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response document( @QueryParam( "path" ) String path ) {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Json.error( 400, "path must be a repository path to a .prpt file" );
    }
    String user = currentUser();
    if ( othersDraft( path, user ) ) {
      return Json.error( 404, "No such report: " + path );
    }
    Semaphore slots = OpenLimit.acquireRead( user );
    if ( slots == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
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
      org.pentaho.reporting.engine.classic.core.MasterReport report = DocumentIO.parse( bytes );
      ObjectNode doc = DocumentReader.read( report, LocaleHelper.getLocale() );
      if ( QuickSettings.enabled() ) {
        doc.set( "quick", QuickSettings.mode( report ) );
      }
      doc.put( "path", path );
      // CWBA-832: a new report not saved yet; its first Save asks where it goes
      doc.put( "draft", DraftStore.isOwnDraft( path, user ) );
      // what a save checks against (RD-0.2): the file must not have changed since it was opened
      doc.put( "fileVersion", f.getVersionId() == null ? null : String.valueOf( f.getVersionId() ) );
      doc.put( "lastModified", f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime() );
      return Json.ok( doc );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      // the details (parser messages, resource keys) stay in the server log; the user gets an id to quote
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Opening " + path + " in the designer failed [" + id + "]", e );
      return Json.error( 500, "The report couldn't be opened in the web designer (error " + id + ")" );
    } finally {
      OpenLimit.release( slots );
    }
  }

  /** Largest document a save accepts (the JSON of the 36 samples is at most a few hundred KB). */
  static final int MAX_SAVE_CHARS = 20 * 1024 * 1024;

  /**
   * RD-0.2 (CWBA-224): save an edited document to the .prpt it was opened from. Body: {path, fileVersion, document}, and {settings,
   * rebuilt} after a Quick change ({@link QuickBase}).
   * The file is written as the signed-in user, so the repository's write permission applies. 409 when the file changed
   * since it was opened (another save, or Report Designer); 400 for an edit the designer can't apply yet.
   */
  @PUT
  @Path( "/document" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response save( String body ) {
    if ( body == null || body.length() > MAX_SAVE_CHARS ) {
      return Json.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    String path = Json.text( req, "path", null );
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) || !req.has( "document" ) ) {
      return Json.error( 400, "path (a .prpt) and document are required" );
    }
    DesignerPreviewResource.Answer refused = refusedWithoutCreate();
    if ( refused != null ) {
      return response( refused );
    }
    String user = currentUser();
    if ( othersDraft( path, user ) ) {
      return Json.error( 404, "No such report: " + path );
    }
    Semaphore slots = OpenLimit.acquire( user );
    if ( slots == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
    }
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Json.error( 404, "No such report: " + path );
      }
      String current = f.getVersionId() == null ? null : String.valueOf( f.getVersionId() );
      long currentModified = f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime();
      if ( changed( f, req ) ) {
        return Json.error( 409, "The report was changed since you opened it; reopen it to see the changes" );
      }
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      byte[] saved = QuickBase.edited( stored, req );
      ObjectNode out = Json.MAPPER.createObjectNode();
      if ( saved == null ) {
        out.put( "saved", false );
        out.put( "fileVersion", current );
        out.put( "lastModified", currentModified );
        return Json.ok( out );
      }
      RepositoryFile updated = repo.updateFile( f, new SimpleRepositoryFileData( new ByteArrayInputStream( saved ), "UTF-8",
        "application/zip" ), "Saved in the web Report Designer" );
      out.put( "saved", true );
      out.put( "fileVersion", updated.getVersionId() == null ? null : String.valueOf( updated.getVersionId() ) );
      out.put( "lastModified", updated.getLastModifiedDate() == null ? 0L : updated.getLastModifiedDate().getTime() );
      return Json.ok( out );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Saving " + path + " from the designer failed [" + id + "]", e );
      return Json.error( 500, "The report couldn't be saved (error " + id + ")" );
    } finally {
      OpenLimit.release( slots );
    }
  }

  /** Whether the file changed since the request's document was opened (its fileVersion, or lastModified without versions). */
  static boolean changed( RepositoryFile f, JsonNode req ) {
    String current = f.getVersionId() == null ? null : String.valueOf( f.getVersionId() );
    long opened = req.path( "lastModified" ).asLong( 0 );
    long modified = f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime();
    return current != null ? !current.equals( Json.text( req, "fileVersion", null ) ) : opened != 0 && opened != modified;
  }

  /**
   * RD-0.4 (CWBA-226): a new, empty report at {path} (a .prpt in an existing folder), created as the signed-in user
   * so the repository's permissions apply. 409 if a file is already there.
   */
  @POST
  @Path( "/document/new" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response create( String body ) {
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    String template = Json.text( req, "template", null );
    // CWBA-832: without a path the report starts as the author's unsaved draft; its first Save asks where it goes
    String path = Json.text( req, "path", null );
    boolean draft = path == null || path.isBlank();
    String title = Json.text( req, "title", null );
    if ( template == null || template.isBlank() ) {
      return response( draft ? createDraft( () -> PentahoSystem.get( IUnifiedRepository.class ), currentUser(), title, "Started in the web Report Designer", BlankReport::create )
        : createReport( () -> PentahoSystem.get( IUnifiedRepository.class ), path, "Created in the web Report Designer", BlankReport::create ) );
    }
    // RD-12.1: from a template, read before anything is created (a template the user can't read makes no report)
    IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
    byte[] bytes;
    try {
      bytes = ReportTemplates.bytes( repo, template );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return Json.error( 403, "You can't read that template" );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Reading the template " + template + " failed [" + id + "]", e );
      return Json.error( 500, "The template couldn't be read (error " + id + ")" );
    }
    return response( draft ? createDraft( () -> repo, currentUser(), title, "Started from a template in the web Report Designer", t -> ReportTemplates.create( bytes, t ) )
      : createReport( () -> repo, path, "Created from a template in the web Report Designer", t -> ReportTemplates.create( bytes, t ) ) );
  }

  /** RD-12.1: the templates a new report can start from (the shipped ones and the templates folder's). */
  @GET
  @Path( "/templates" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response templates() {
    try {
      return Json.ok( ReportTemplates.list( PentahoSystem.get( IUnifiedRepository.class ) ) );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Listing the report templates failed [" + id + "]", e );
      return Json.error( 500, "The templates couldn't be listed (error " + id + ")" );
    }
  }

  /** RD-12.1: saves a stored report as a template ({path, name, replace}), as the user. */
  @POST
  @Path( "/templates" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response saveTemplate( String body ) {
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    try {
      String path = ReportTemplates.save( PentahoSystem.get( IUnifiedRepository.class ), Json.text( req, "path", null ),
        Json.text( req, "name", null ), req.path( "replace" ).asBoolean( false ) );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.put( "path", path );
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( ReportTemplates.NoFolder e ) {
      return Json.error( 404, e.getMessage() );
    } catch ( ReportTemplates.Exists e ) {
      return Json.error( 409, e.getMessage() );
    } catch ( PrptLimits.TooLarge e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return Json.error( 403, "You don't have permission to add templates" );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Saving a report template failed [" + id + "]", e );
      return Json.error( 500, "The template couldn't be saved (error " + id + ")" );
    }
  }

  /** RD-12.2: what the report wizard offers (the totals a field can have). */
  @GET
  @Path( "/wizard" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response wizardOptions() {
    return Json.ok( ReportWizard.options() );
  }

  /**
   * RD-12.2 (CWBA-272): runs the report wizard on a saved report ({path, fileVersion, lastModified, template?, query,
   * groups, fields}) and saves the report it makes, as the user. 409 when the report changed since it was opened.
   */
  @POST
  @Path( "/document/wizard" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response wizard( String body ) {
    if ( body == null || body.length() > MAX_SAVE_CHARS ) {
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
      return Json.error( 400, "path (a .prpt) is required" );
    }
    DesignerPreviewResource.Answer refused = refusedWithoutCreate();
    if ( refused != null ) {
      return response( refused );
    }
    if ( othersDraft( path, currentUser() ) ) {
      return Json.error( 404, "No such report: " + path );
    }
    String template = Json.text( req, "template", null );
    Semaphore slots = OpenLimit.acquire( currentUser() );
    if ( slots == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
    }
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Json.error( 404, "No such report: " + path );
      }
      if ( changed( f, req ) ) {
        return Json.error( 409, "The report was changed since you opened it; reopen it to see the changes" );
      }
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      byte[] look = template == null || template.isBlank() ? null : ReportTemplates.bytes( repo, template );
      byte[] made = ReportWizard.run( stored, look, template, req, ReportWizard.FIELD_LIST );
      RepositoryFile updated = repo.updateFile( f, new SimpleRepositoryFileData( new ByteArrayInputStream( made ), "UTF-8",
        "application/zip" ), "Made with the report wizard in the web Report Designer" );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.put( "fileVersion", updated.getVersionId() == null ? null : String.valueOf( updated.getVersionId() ) );
      out.put( "lastModified", updated.getLastModifiedDate() == null ? 0L : updated.getLastModifiedDate().getTime() );
      return Json.ok( out );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return Json.error( 400, r.getMessage() );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException | SecurityException e ) {
      return Json.error( 403, "You can't change this report, or read that template" );
    } catch ( PrptLimits.TooLarge e ) {
      return Json.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "The report wizard failed on " + path + " [" + id + "]", e );
      return Json.error( 500, "The wizard couldn't make the report (error " + id + ")" );
    } finally {
      OpenLimit.release( slots );
    }
  }

  /** A new report's bytes, given its title (the file's name). */
  interface NewReport {
    byte[] bytes( String title ) throws Exception;
  }

  /**
   * A new file with its title stored (CWBA-785, F3). {@code Builder.title(String)} alone only sets the field of the object
   * passed in; the repository keeps a title as the default locale's {@code file.title}, so without it Files listed a saved
   * report by its file name, extension included.
   */
  static RepositoryFile.Builder newFile( String name, String title ) {
    return new RepositoryFile.Builder( name ).title( title ).title( RepositoryFile.DEFAULT_LOCALE, title );
  }

  /** Creates the report at {path}, or says why not; {@code content} is made only once nothing else stands in the way. */
  static DesignerPreviewResource.Answer createReport( java.util.function.Supplier<IUnifiedRepository> repository, String path, String comment, NewReport content ) {
    int slash = path == null ? -1 : path.lastIndexOf( '/' );
    if ( path == null || slash < 0 || !path.toLowerCase().endsWith( ".prpt" ) || path.length() - slash <= 6 || path.contains( ".." ) ) {
      return DesignerPreviewResource.Answer.error( 400, "path must be a repository path to a new .prpt file" );
    }
    if ( DraftStore.inDraftsFolder( path ) ) {
      return DesignerPreviewResource.Answer.error( 400, DraftStore.REFUSED_TARGET );
    }
    DesignerPreviewResource.Answer refused = refusedWithoutCreate();
    if ( refused != null ) {
      return refused;
    }
    try {
      IUnifiedRepository repo = repository.get();
      String folderPath = slash == 0 ? "/" : path.substring( 0, slash );
      RepositoryFile folder = repo.getFile( folderPath );
      if ( folder == null || !folder.isFolder() ) {
        return DesignerPreviewResource.Answer.error( 404, "No such folder: " + folderPath );
      }
      if ( repo.getFile( path ) != null ) {
        return DesignerPreviewResource.Answer.error( 409, "A file with that name is already there" );
      }
      String name = path.substring( slash + 1 );
      String bad = reserved( name, repo.getReservedChars() );
      if ( bad != null ) {
        return DesignerPreviewResource.Answer.error( 400, "A report name can't contain " + bad );
      }
      String title = name.substring( 0, name.length() - ".prpt".length() );
      RepositoryFile created = repo.createFile( folder.getId(), newFile( name, title ).build(),
        new SimpleRepositoryFileData( new ByteArrayInputStream( content.bytes( title ) ), "UTF-8", "application/zip" ), comment );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.put( "path", created.getPath() );
      return new DesignerPreviewResource.Answer( 200, out );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return DesignerPreviewResource.Answer.error( 403, "You don't have permission to create a report in that folder" );
    } catch ( Json.BadRequest | DocumentApplier.Refused e ) {
      return DesignerPreviewResource.Answer.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return DesignerPreviewResource.Answer.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Creating " + path + " in the designer failed [" + id + "]", e );
      return DesignerPreviewResource.Answer.error( 500, "The report couldn't be created (error " + id + ")" );
    }
  }

  /** Longest title a new report takes; the rest is cut. */
  static final int MAX_TITLE = 200;
  /** The time cleanup of old drafts goes by (tests replace it). */
  static java.util.function.LongSupplier clock = System::currentTimeMillis;

  /** Whether the path is someone else's draft: never theirs to open, whatever the repository says (CWBA-832). */
  static boolean othersDraft( String path, String user ) {
    return DraftStore.isDraft( path ) && !DraftStore.isOwnDraft( path, user );
  }

  /**
   * CWBA-832: a new report as the author's unsaved draft, {@code /home/<user>/.drafts/<uuid>.prpt}, hidden in the
   * repository and made as the author. Old drafts of theirs are cleaned up first. Needs Create Content, as any new report.
   */
  static DesignerPreviewResource.Answer createDraft( java.util.function.Supplier<IUnifiedRepository> repository, String user, String title,
                                                     String comment, NewReport content ) {
    DesignerPreviewResource.Answer refused = refusedWithoutCreate();
    if ( refused != null ) {
      return refused;
    }
    String shown = title == null || title.isBlank() ? "New report" : title.strip();
    if ( shown.length() > MAX_TITLE ) {
      shown = shown.substring( 0, MAX_TITLE );
    }
    try {
      IUnifiedRepository repo = repository.get();
      String path = DraftStore.newDraft( repo, user, clock.getAsLong() );
      int slash = path.lastIndexOf( '/' );
      RepositoryFile folder = repo.getFile( path.substring( 0, slash ) );
      RepositoryFile created = repo.createFile( folder.getId(), newFile( path.substring( slash + 1 ), shown ).hidden( true ).build(),
        new SimpleRepositoryFileData( new ByteArrayInputStream( content.bytes( shown ) ), "UTF-8", "application/zip" ), comment );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.put( "path", created.getPath() );
      out.put( "draft", true );
      return new DesignerPreviewResource.Answer( 200, out );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return DesignerPreviewResource.Answer.error( 403, "You don't have permission to start a report in your home folder" );
    } catch ( Json.BadRequest | DocumentApplier.Refused e ) {
      return DesignerPreviewResource.Answer.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return DesignerPreviewResource.Answer.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Starting a new report in the designer failed [" + id + "]", e );
      return DesignerPreviewResource.Answer.error( 500, "The report couldn't be started (error " + id + ")" );
    }
  }

  /**
   * CWBA-832: the first Save of a draft. Body: {path (the draft), target, fileVersion, lastModified, document, settings?,
   * rebuilt?, replace?}. The report with the author's edits is written to {@code target} as the author (so the target
   * folder's permissions apply), and only then is the draft deleted: when the write fails, the draft is as it was.
   * 409 when a file is at the target and {@code replace} isn't set.
   */
  @PUT
  @Path( "/document/save-as" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response saveAs( String body ) {
    if ( body == null || body.length() > MAX_SAVE_CHARS ) {
      return Json.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Json.error( 400, "The request isn't valid JSON" );
    }
    String user = currentUser();
    Semaphore slots = OpenLimit.acquire( user );
    if ( slots == null ) {
      return Json.error( 429, OpenLimit.busyMessage() );
    }
    try {
      return response( saveAs( () -> PentahoSystem.get( IUnifiedRepository.class ), user, req ) );
    } finally {
      OpenLimit.release( slots );
    }
  }

  static DesignerPreviewResource.Answer saveAs( java.util.function.Supplier<IUnifiedRepository> repository, String user, JsonNode req ) {
    String path = Json.text( req, "path", null );
    String target = Json.text( req, "target", null );
    if ( !req.has( "document" ) ) {
      return DesignerPreviewResource.Answer.error( 400, "document is required" );
    }
    if ( !DraftStore.isOwnDraft( path, user ) ) {
      // someone else's draft isn't there for this user; a saved report is saved with PUT /document
      return DesignerPreviewResource.Answer.error( 404, "No such unsaved report: " + path );
    }
    int slash = target == null ? -1 : target.lastIndexOf( '/' );
    if ( target == null || slash < 0 || !target.toLowerCase().endsWith( ".prpt" ) || target.length() - slash <= 6 || target.contains( ".." ) ) {
      return DesignerPreviewResource.Answer.error( 400, "target must be a repository path to a .prpt file" );
    }
    if ( DraftStore.inDraftsFolder( target ) ) {
      return DesignerPreviewResource.Answer.error( 400, DraftStore.REFUSED_TARGET );
    }
    DesignerPreviewResource.Answer refused = refusedWithoutCreate();
    if ( refused != null ) {
      return refused;
    }
    try {
      IUnifiedRepository repo = repository.get();
      RepositoryFile draft = repo.getFile( path );
      if ( draft == null || draft.isFolder() ) {
        return DesignerPreviewResource.Answer.error( 404, "No such unsaved report: " + path );
      }
      if ( changed( draft, req ) ) {
        return DesignerPreviewResource.Answer.error( 409, "The report was changed since you opened it; reopen it to see the changes" );
      }
      String folderPath = slash == 0 ? "/" : target.substring( 0, slash );
      RepositoryFile folder = repo.getFile( folderPath );
      if ( folder == null || !folder.isFolder() ) {
        return DesignerPreviewResource.Answer.error( 404, "No such folder: " + folderPath );
      }
      String name = target.substring( slash + 1 );
      String bad = reserved( name, repo.getReservedChars() );
      if ( bad != null ) {
        return DesignerPreviewResource.Answer.error( 400, "A report name can't contain " + bad );
      }
      RepositoryFile existing = repo.getFile( target );
      if ( existing != null && ( existing.isFolder() || !req.path( "replace" ).asBoolean( false ) ) ) {
        return DesignerPreviewResource.Answer.error( 409, "A file with that name is already there" );
      }
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( draft.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      byte[] edited = QuickBase.edited( stored, req );
      byte[] bytes = edited == null ? stored : edited;
      SimpleRepositoryFileData data = new SimpleRepositoryFileData( new ByteArrayInputStream( bytes ), "UTF-8", "application/zip" );
      // the draft isn't changed until the report is safely where the author wants it
      RepositoryFile saved = existing != null ? repo.updateFile( existing, data, "Saved in the web Report Designer" )
        : repo.createFile( folder.getId(), newFile( name, name.substring( 0, name.length() - ".prpt".length() ) ).build(),
          data, "Saved in the web Report Designer" );
      DraftStore.delete( repo, draft, "Saved as " + saved.getPath() );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.put( "saved", true );
      out.put( "path", saved.getPath() );
      out.put( "fileVersion", saved.getVersionId() == null ? null : String.valueOf( saved.getVersionId() ) );
      out.put( "lastModified", saved.getLastModifiedDate() == null ? 0L : saved.getLastModifiedDate().getTime() );
      return new DesignerPreviewResource.Answer( 200, out );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return DesignerPreviewResource.Answer.error( 403, "You don't have permission to save a report in that folder" );
    } catch ( DocumentApplier.Refused | Json.BadRequest r ) {
      return DesignerPreviewResource.Answer.error( 400, r.getMessage() );
    } catch ( SecurityException e ) {
      return DesignerPreviewResource.Answer.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return DesignerPreviewResource.Answer.error( 413, e.getMessage() );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Saving an unsaved report from the designer failed [" + id + "]", e );
      return DesignerPreviewResource.Answer.error( 500, "The report couldn't be saved (error " + id + ")" );
    }
  }

  static Response response( DesignerPreviewResource.Answer a ) {
    return a.status() == 200 ? Json.ok( a.body() ) : Json.error( a.status(), a.body().get( "error" ).asText() );
  }

  /** The repository's reserved characters in a file name, quoted for the author, or null when there are none. */
  static String reserved( String name, java.util.List<Character> reservedChars ) {
    StringBuilder found = new StringBuilder();
    for ( char c : name.toCharArray() ) {
      if ( ( reservedChars != null && reservedChars.contains( c ) ) || c < 0x20 ) {
        if ( found.indexOf( String.valueOf( c ) ) < 0 ) {
          found.append( c < 0x20 ? "?" : String.valueOf( c ) );
        }
      }
    }
    return found.length() == 0 ? null : "\"" + found + "\"";
  }

  static String currentUser() {
    try {
      org.pentaho.platform.api.engine.IPentahoSession s = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
      return s == null || s.getName() == null ? "" : s.getName();
    } catch ( RuntimeException e ) {
      return "";
    }
  }
}
