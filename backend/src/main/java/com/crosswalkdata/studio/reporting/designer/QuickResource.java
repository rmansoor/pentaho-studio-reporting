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
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.util.Json;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import com.crosswalkdata.studio.reporting.prd.ModelHeadings;

import java.io.InputStream;
import java.util.EnumSet;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Quick in a Report Designer file (CWBA-384): /pentaho/plugin/studio-reporting/api/designer/quick. Nothing is saved
 * here: a change goes back to the browser, and the Designer's save writes it ({@link DesignerResource#save}).
 * <ul>
 * <li>{@code GET settings?path=}: the report's Quick settings;</li>
 * <li>{@code POST apply {path, fileVersion, lastModified, document, settings, rebuilt, change}}: the new state after a
 * Quick change, {@code change} being the new settings;</li>
 * <li>{@code POST rebuild}, the same without {@code change}: the state with Quick's own layout.</li>
 * </ul>
 * All need the right to save the report, except:
 * <ul>
 * <li>{@code GET table?path=} (CWBA-706): the same settings for whoever may read the report, so a dashboard's report
 * widget shows it as a table to its viewers.</li>
 * </ul>
 * Off when {@link QuickSettings#enabled()} isn't (on by default since CWBA-707).
 */
@Path( "/studio-reporting/api/designer/quick" )
public class QuickResource {
  private static final Log LOG = LogFactory.getLog( QuickResource.class );
  static Supplier<IUnifiedRepository> repository = () -> PentahoSystem.get( IUnifiedRepository.class );

  @GET
  @Path( "settings" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response settings( @QueryParam( "path" ) String path ) {
    return DesignerResource.response( settingsOf( path ) );
  }

  @GET
  @Path( "table" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response table( @QueryParam( "path" ) String path ) {
    return DesignerResource.response( tableOf( path ) );
  }

  @POST
  @Path( "apply" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response apply( String body ) {
    return DesignerResource.response( change( body, true ) );
  }

  @POST
  @Path( "rebuild" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response rebuild( String body ) {
    return DesignerResource.response( change( body, false ) );
  }

  /** Whether Quick settings in .prpt files are on: New › Report offers "Quick report" only then. */
  @GET
  @Path( "enabled" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response enabled() {
    return Json.ok( Json.MAPPER.createObjectNode().put( "enabled", Boolean.TRUE.equals( QuickBase.enabled.get() ) ) );
  }

  /**
   * New › Report, "Quick report" (CWBA-383): {@code {path, settings}} creates a new .prpt at {@code path} from the Quick
   * settings (with exec), made as {@code apply} makes one. 409 when a file is already there.
   */
  @POST
  @Path( "new" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response create( String body ) {
    return DesignerResource.response( created( body ) );
  }

  static Answer created( String body ) {
    if ( !Boolean.TRUE.equals( QuickBase.enabled.get() ) ) {
      return Answer.error( 404, "Quick settings in Report Designer files aren't turned on" );
    }
    if ( body == null || body.length() > DesignerResource.MAX_SAVE_CHARS ) {
      return Answer.error( 413, "The settings are too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Answer.error( 400, "The request isn't valid JSON" );
    }
    if ( !req.path( "settings" ).isObject() ) {
      return Answer.error( 400, "settings are required" );
    }
    String path = Json.text( req, "path", null );
    if ( path == null || path.isBlank() ) {
      // CWBA-832: an unsaved draft of the author's, named at its first Save
      return DesignerResource.createDraft( repository, DesignerResource.currentUser(), Json.text( req.get( "settings" ), "title", null ),
        "Started as a Quick report in the web Report Designer", title -> QuickBase.fresh( req.get( "settings" ) ) );
    }
    return DesignerResource.createReport( repository, path, "Created as a Quick report in the web Report Designer",
      title -> QuickBase.fresh( req.get( "settings" ) ) );
  }

  /**
   * The editor's settings call. Whoever may read the report gets them (CWBA-903), with {@code mayChange} saying whether
   * they may save changes; a reader gets them as {@link #tableOf} gives them, without the query text, and Quick shows the
   * report read-only.
   */
  static Answer settingsOf( String path ) {
    return with( path, null, RepositoryFilePermission.READ, ( stored, f ) -> {
      MasterReport report = DocumentIO.parse( stored );
      QuickSettings.Opened o = QuickSettings.open( report );
      if ( o.settings == null || o.edits.dataChanged() ) {
        return Answer.error( 404, "This report has no Quick settings that can be used" );
      }
      boolean mayChange = repository.get().hasAccess( path, EnumSet.of( RepositoryFilePermission.WRITE ) );
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.set( "settings", forReader( mayChange ? QuickSettings.full( report, o.settings ) : o.settings.deepCopy() ) );
      out.put( "mayChange", mayChange );
      if ( mayChange ) {
        keptHeadings( o.settings, out );
      }
      out.put( "fileVersion", f.getVersionId() == null ? null : String.valueOf( f.getVersionId() ) );
      out.put( "lastModified", f.getLastModifiedDate() == null ? 0L : f.getLastModifiedDate().getTime() );
      return new Answer( 200, out );
    } );
  }

  /** The reader's language, as the field list uses it (CWBA-1413); tests replace it. */
  static java.util.function.Supplier<String> locale = () -> org.pentaho.platform.util.messages.LocaleHelper.getLocale().toString();

  /**
   * CWBA-1413: headings that follow the model in the reader's language, as the report shows them when it runs and as
   * Quick's field list shows the fields. As stored when the model can't be read.
   */
  static JsonNode forReader( JsonNode settings ) {
    String domain = Json.text( settings, "domain", "" );
    String model = Json.text( settings, "model", "" );
    if ( domain.isEmpty() || model.isEmpty() || settings.hasNonNull( "source" ) ) {
      return settings;
    }
    try {
      return ModelHeadings.forReader( settings, models.apply( domain, model ), locale.get() );
    } catch ( RuntimeException e ) {
      LOG.debug( "No model for the headings of " + domain + "/" + model, e );
      return settings;
    }
  }

  /** The model of a Quick report, as the user may read it (CWBA-518); tests replace it. */
  static java.util.function.BiFunction<String, String, LogicalModel> models =
    ( domain, model ) -> new MetadataResource().readableDomain( domain, model ).findLogicalModel( model );

  /**
   * CWBA-518: for the author of a report saved before headings followed the reader's language, the headings that stay
   * as stored because they aren't the model's names; Quick offers to use the model's names instead. Left out when
   * there are none, or the model can't be read (the report says so when it runs).
   */
  static void keptHeadings( JsonNode settings, ObjectNode out ) {
    String domain = Json.text( settings, "domain", "" );
    String model = Json.text( settings, "model", "" );
    if ( domain.isEmpty() || model.isEmpty() || settings.hasNonNull( "source" ) ) {
      return;
    }
    try {
      java.util.List<ObjectNode> kept = ModelHeadings.kept( settings, models.apply( domain, model ) );
      if ( !kept.isEmpty() ) {
        out.putArray( "keptHeadings" ).addAll( kept );
      }
    } catch ( RuntimeException e ) {
      LOG.debug( "No model for the headings of " + domain + "/" + model, e );
    }
  }

  /**
   * CWBA-706: a report's Quick settings for a reader, only while its data is still Quick's (else 404). As stored: no
   * query text and no connection details; a saved query runs on the server from the file itself.
   */
  static Answer tableOf( String path ) {
    return readable( path, false );
  }

  /** How long a reader waits for one of their parse slots before 429 (CWBA-708). */
  static java.time.Duration readWait = java.time.Duration.ofSeconds( 15 );

  /**
   * A report's Quick settings for a reader (CWBA-708). The access check runs on every call; the parse only once per
   * version of the file ({@link QuickReadCache}), so a dashboard's report widgets, and each widget's settings and rows,
   * don't each parse the file. A miss waits a while for one of the user's parse slots instead of answering 429 at once.
   */
  private static Answer readable( String path, boolean withQuery ) {
    if ( !Boolean.TRUE.equals( QuickBase.enabled.get() ) ) {
      return Answer.error( 404, "Quick settings in Report Designer files aren't turned on" );
    }
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Answer.error( 400, "path must be a repository path to a .prpt file" );
    }
    try {
      IUnifiedRepository repo = repository.get();
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Answer.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Answer.error( 413, "The report is too large to open in the web designer" );
      }
      if ( !repo.hasAccess( path, EnumSet.of( RepositoryFilePermission.READ ) ) ) {
        return Answer.error( 403, "You can't open this report" );
      }
      String key = QuickReadCache.key( f );
      QuickReadCache.Parsed parsed = QuickReadCache.get( key );
      if ( parsed == null ) {
        Semaphore slot = OpenLimit.acquire( DesignerResource.currentUser(), readWait );
        if ( slot == null ) {
          return Answer.error( 429, OpenLimit.busyMessage() );
        }
        try {
          // another request may have parsed it while this one waited
          parsed = QuickReadCache.get( key );
          if ( parsed == null ) {
            byte[] stored;
            try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
              stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
            }
            parsed = QuickReadCache.parse( stored );
            QuickReadCache.put( key, parsed );
          }
        } finally {
          OpenLimit.release( slot );
        }
      }
      if ( parsed.settings() == null ) {
        return Answer.error( 404, "This report has no Quick settings that can be used" );
      }
      ObjectNode out = Json.MAPPER.createObjectNode();
      out.set( "settings", withQuery ? QuickExec.with( parsed.full().deepCopy() ) : parsed.settings().deepCopy() );
      return new Answer( 200, out );
    } catch ( DocumentApplier.Refused | Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Answer.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Answer.error( 413, e.getMessage() );
    } catch ( Exception | StackOverflowError e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "Reading a report's Quick settings failed [" + id + "]: " + PreviewRules.kinds( e ) );
      LOG.debug( "Reading the Quick settings of " + path + " failed [" + id + "]", e );
      return Answer.error( 500, "The report couldn't be read (error " + id + ")" );
    }
  }

  /**
   * The Quick settings of a .prpt a reader may open, with the query saved in it and the exec worked out from them
   * ({@link QuickExec}), for the server to run (a saved query's rows, CWBA-706; never sent to the browser); refused as the endpoint
   * refuses: a {@link SecurityException} without access, a {@link Json.BadRequest} otherwise.
   */
  public static JsonNode readableSettings( String path ) {
    Answer a = readable( path, true );
    if ( a.status() == 200 ) {
      return a.body().get( "settings" );
    }
    String why = Json.text( a.body(), "error", "The report can't be read" );
    if ( a.status() == 403 ) {
      throw new SecurityException( why );
    }
    throw new Json.BadRequest( why );
  }

  static Answer change( String body, boolean change ) {
    if ( body == null || body.length() > DesignerResource.MAX_SAVE_CHARS ) {
      return Answer.error( 413, "The document is too large" );
    }
    JsonNode req;
    try {
      req = Json.parse( body );
    } catch ( RuntimeException e ) {
      return Answer.error( 400, "The request isn't valid JSON" );
    }
    if ( !req.path( "document" ).isObject() || change && !req.path( "change" ).isObject() ) {
      return Answer.error( 400, change ? "document and change are required" : "document is required" );
    }
    return with( Json.text( req, "path", null ), req, RepositoryFilePermission.WRITE, ( stored, f ) ->
      new Answer( 200, QuickBase.change( stored, req, change ? req.get( "change" ) : null, LocaleHelper.getLocale() ) ) );
  }

  private interface Work {
    Answer on( byte[] stored, RepositoryFile f ) throws Exception;
  }

  private static Answer with( String path, JsonNode req, RepositoryFilePermission needed, Work work ) {
    if ( !Boolean.TRUE.equals( QuickBase.enabled.get() ) ) {
      return Answer.error( 404, "Quick settings in Report Designer files aren't turned on" );
    }
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase().endsWith( ".prpt" ) ) {
      return Answer.error( 400, "path must be a repository path to a .prpt file" );
    }
    Semaphore slot = OpenLimit.acquire( DesignerResource.currentUser() );
    if ( slot == null ) {
      return Answer.error( 429, OpenLimit.busyMessage() );
    }
    try {
      IUnifiedRepository repo = repository.get();
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return Answer.error( 404, "No such report: " + path );
      }
      if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
        return Answer.error( 413, "The report is too large to open in the web designer" );
      }
      if ( !repo.hasAccess( path, EnumSet.of( needed ) ) ) {
        return Answer.error( 403, needed == RepositoryFilePermission.WRITE ? "You can't save changes to this report" : "You can't open this report" );
      }
      if ( req != null && DesignerResource.changed( f, req ) ) {
        return Answer.error( 409, "The report was changed since you opened it; reopen it to see the changes" );
      }
      byte[] stored;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        stored = in.readNBytes( DocumentIO.MAX_BYTES + 1 );
      }
      return work.on( stored, f );
    } catch ( DocumentApplier.Refused | Json.BadRequest e ) {
      return Answer.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Answer.error( 403, e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return Answer.error( 413, e.getMessage() );
    } catch ( Exception | StackOverflowError e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      LOG.error( "A Quick change of a report failed [" + id + "]: " + PreviewRules.kinds( e ) );
      LOG.debug( "A Quick change of " + path + " failed [" + id + "]", e );
      return Answer.error( 500, "The report couldn't be changed (error " + id + ")" );
    } finally {
      OpenLimit.release( slot );
    }
  }
}
