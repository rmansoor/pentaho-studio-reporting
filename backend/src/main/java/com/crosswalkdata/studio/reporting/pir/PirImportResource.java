/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.pir;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import com.crosswalkdata.studio.reporting.sources.Access;
import org.pentaho.studio.util.Json;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Imports Interactive Reporting files (CWBA-174): {@code POST .../import/prpti {"path": "/home/x/a.prpti" | "/home/x"}}
 * converts the file, or every .prpti directly in the folder, into a Studio report next to it. Existing files are never
 * overwritten (" (2)" is added to the name), the .prpti is only read, and every file gets a report of what was mapped,
 * approximated and not mapped. Authors only; files are read and written with the user's own repository permissions.
 */
@Path( "/studio-reporting/api/import" )
public class PirImportResource {
  private static final Log LOG = LogFactory.getLog( PirImportResource.class );
  static final int MAX_FILES = 200;
  static final long MAX_SIZE = 10L << 20;

  /** The repository operations the import uses (the platform's, or an in-memory one in tests). */
  interface Repo {
    /** null when the path does not exist. */
    Boolean isFolder( String path );

    /** The paths of the folder's direct children. */
    List<String> children( String folder );

    byte[] read( String path ) throws Exception;

    boolean exists( String path );

    void write( String path, byte[] bytes ) throws Exception;
  }

  @POST
  @Path( "/prpti" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response prpti( String body ) {
    try {
      if ( !Access.isAuthor() ) {
        return Json.error( 403, "Importing reports needs permission to create content" );
      }
      return Json.ok( run( Json.parse( body ), platformRepo(), new PirConverter( platformModels() ) ) );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.warn( "PIR import failed", e );
      return Json.error( 500, e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
  }

  /** A file to import: what to call it in the report, its name, where its .xtable goes, its bytes. */
  static final class Item {
    final String label;
    final String prptiPath;
    final java.util.concurrent.Callable<byte[]> bytes;

    Item( String label, String prptiPath, java.util.concurrent.Callable<byte[]> bytes ) {
      this.label = label;
      this.prptiPath = prptiPath;
      this.bytes = bytes;
    }
  }

  static final int MAX_UPLOADS = 50;
  static final long MAX_UPLOAD_TOTAL = 50L << 20;
  static final java.util.regex.Pattern BAD_NAME = java.util.regex.Pattern.compile( "[\\\\/:*?\"<>|\\p{Cntrl}]" );

  /**
   * {"path": file or folder} imports .prpti files stored in the repository (servers where PIR is installed);
   * {"folder": "/home/x", "files": [{"name": "Sales.prpti", "data": "<base64>"}]} imports files uploaded from the
   * user's computer into that folder (a CE server cannot store .prpti files: no PIR plugin, no such content type).
   * Responds {"files": [{file, status: imported|failed, target, title, mapped, approximated, notMapped}], "imported", "failed"}.
   */
  static Map<String, Object> run( JsonNode req, Repo repo, PirConverter converter ) {
    List<Item> items = req.has( "files" ) ? uploads( req, repo ) : stored( req, repo );
    List<Map<String, Object>> out = new ArrayList<>();
    int ok = 0;
    for ( Item it : items ) {
      Map<String, Object> one = new LinkedHashMap<>();
      one.put( "file", it.label );
      String name = it.prptiPath.substring( it.prptiPath.lastIndexOf( '/' ) + 1 );
      PirConverter.Result r;
      try {
        byte[] bytes = it.bytes.call();
        if ( bytes.length > MAX_SIZE ) {
          throw new Json.BadRequest( "the file is larger than " + ( MAX_SIZE >> 20 ) + " MB" );
        }
        r = converter.convert( name, bytes );
        if ( r.spec != null ) {
          String target = target( repo, it.prptiPath );
          repo.write( target, Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes( r.spec ) );
          one.put( "status", "imported" );
          one.put( "target", target );
          one.put( "title", r.spec.path( "title" ).asText() );
          ok++;
        } else {
          one.put( "status", "failed" );
        }
      } catch ( Exception e ) {
        r = new PirConverter.Result();
        r.notMapped.add( e instanceof Json.BadRequest ? e.getMessage() : "could not be imported: " + e.getMessage() );
        one.put( "status", "failed" );
        LOG.info( "PIR import of " + it.label + " failed", e );
      }
      one.put( "mapped", r.mapped );
      one.put( "approximated", r.approximated );
      one.put( "notMapped", r.notMapped );
      out.add( one );
    }
    Map<String, Object> res = new LinkedHashMap<>();
    res.put( "files", out );
    res.put( "imported", ok );
    res.put( "failed", items.size() - ok );
    return res;
  }

  private static String absolute( String path, String what ) {
    if ( path == null || !path.startsWith( "/" ) || path.contains( ".." ) ) {
      throw new Json.BadRequest( what + " must be an absolute repository path" );
    }
    return path.length() > 1 && path.endsWith( "/" ) ? path.substring( 0, path.length() - 1 ) : path;
  }

  /** A stored .prpti, or every .prpti directly in a stored folder. */
  static List<Item> stored( JsonNode req, Repo repo ) {
    String path = absolute( Json.required( req, "path" ), "path" );
    Boolean folder = repo.isFolder( path );
    if ( folder == null ) {
      throw new Json.BadRequest( "Not found: " + path );
    }
    List<String> files = new ArrayList<>();
    if ( folder ) {
      for ( String c : repo.children( path ) ) {
        if ( isPrpti( c ) && Boolean.FALSE.equals( repo.isFolder( c ) ) ) {
          files.add( c );
        }
      }
      files.sort( String.CASE_INSENSITIVE_ORDER );
      if ( files.size() > MAX_FILES ) {
        throw new Json.BadRequest( "The folder has " + files.size() + " Interactive Reports; import at most " + MAX_FILES + " at a time" );
      }
    } else if ( isPrpti( path ) ) {
      files.add( path );
    } else {
      throw new Json.BadRequest( "Choose an Interactive Report (.prpti) or a folder" );
    }
    List<Item> out = new ArrayList<>();
    files.forEach( f -> out.add( new Item( f, f, () -> repo.read( f ) ) ) );
    return out;
  }

  /** Uploaded files (base64), converted into an existing folder; the .prpti itself is not stored. */
  static List<Item> uploads( JsonNode req, Repo repo ) {
    String folder = absolute( Json.required( req, "folder" ), "folder" );
    if ( !Boolean.TRUE.equals( repo.isFolder( folder ) ) ) {
      throw new Json.BadRequest( "Not a folder: " + folder );
    }
    JsonNode files = req.path( "files" );
    if ( !files.isArray() || files.size() == 0 ) {
      throw new Json.BadRequest( "No files to import" );
    }
    if ( files.size() > MAX_UPLOADS ) {
      throw new Json.BadRequest( "Import at most " + MAX_UPLOADS + " files at a time" );
    }
    long total = 0;
    List<Item> out = new ArrayList<>();
    for ( JsonNode f : files ) {
      String name = Json.required( f, "name" ).trim();
      if ( !isPrpti( name ) || BAD_NAME.matcher( name ).find() || name.length() > 200 ) {
        throw new Json.BadRequest( "Not an Interactive Report file name: " + name );
      }
      String data = Json.required( f, "data" );
      total += data.length() * 3L / 4;
      if ( total > MAX_UPLOAD_TOTAL ) {
        throw new Json.BadRequest( "The files are larger than " + ( MAX_UPLOAD_TOTAL >> 20 ) + " MB together" );
      }
      out.add( new Item( name, ( "/".equals( folder ) ? "" : folder ) + "/" + name, () -> {
        try {
          return java.util.Base64.getDecoder().decode( data );
        } catch ( IllegalArgumentException e ) {
          throw new Json.BadRequest( "the upload is not valid base64" );
        }
      } ) );
    }
    return out;
  }

  static boolean isPrpti( String path ) {
    return path.toLowerCase( Locale.ROOT ).endsWith( ".prpti" );
  }

  /** "Sales.prpti" -> "Sales.xtable", or "Sales (2).xtable" … when taken. */
  static String target( Repo repo, String prpti ) {
    String base = prpti.substring( 0, prpti.length() - ".prpti".length() );
    String t = base + ".xtable";
    for ( int n = 2; repo.exists( t ); n++ ) {
      if ( n > 99 ) {
        throw new Json.BadRequest( "too many copies of " + base + ".xtable already" );
      }
      t = base + " (" + n + ").xtable";
    }
    return t;
  }

  // ------------------------------------------------------------------------------------------------- platform

  static Repo platformRepo() {
    IUnifiedRepository r = PentahoSystem.get( IUnifiedRepository.class );
    return new Repo() {
      @Override
      public Boolean isFolder( String path ) {
        RepositoryFile f = r.getFile( path );
        return f == null ? null : f.isFolder();
      }

      @Override
      public List<String> children( String folder ) {
        List<String> out = new ArrayList<>();
        RepositoryFile f = r.getFile( folder );
        for ( RepositoryFile c : r.getChildren( f.getId() ) ) {
          if ( !c.isHidden() ) {
            out.add( c.getPath() );
          }
        }
        return out;
      }

      @Override
      public byte[] read( String path ) throws Exception {
        RepositoryFile f = r.getFile( path );
        SimpleRepositoryFileData d = r.getDataForRead( f.getId(), SimpleRepositoryFileData.class );
        try ( InputStream in = d.getInputStream() ) {
          return in.readNBytes( (int) MAX_SIZE + 1 );
        }
      }

      @Override
      public boolean exists( String path ) {
        return r.getFile( path ) != null;
      }

      @Override
      public void write( String path, byte[] bytes ) throws Exception {
        try ( java.io.OutputStream os = new org.pentaho.platform.repository2.unified.fileio.RepositoryFileOutputStream( path ) ) {
          os.write( bytes );
        }
      }
    };
  }

  /** The platform's metadata models, read with the user's access (as the editor's model list). */
  static PirConverter.Models platformModels() {
    MetadataResource meta = new MetadataResource();
    return new PirConverter.Models() {
      @Override
      public List<JsonNode> list() {
        List<JsonNode> out = new ArrayList<>();
        Json.parse( entity( meta.models() ) ).forEach( out::add );
        return out;
      }

      @Override
      public JsonNode model( String domain, String model ) {
        return Json.parse( entity( meta.model( domain, model ) ) );
      }
    };
  }

  private static String entity( Response r ) {
    Object e = r.getEntity();
    String s = e instanceof byte[] ? new String( (byte[]) e, StandardCharsets.UTF_8 ) : String.valueOf( e );
    if ( r.getStatus() >= 400 ) {
      throw new Json.BadRequest( Json.text( Json.parse( s ), "error", "metadata lookup failed" ) );
    }
    return s;
  }
}
