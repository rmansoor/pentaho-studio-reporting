/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Converting Quick reports (.xtable) to .prpt for good (RD-14.5, CWBA-385): each .xtable gets a .prpt next to it, with
 * its Quick settings inside, so it opens in Quick and in Designer.
 * <ul>
 * <li>The .prpt has the .xtable's permissions and owner; if they can't be copied, nothing is written.</li>
 * <li>The two files point at each other in their repository metadata (file ids, and a checksum of the .xtable as
 * converted), so a second run changes nothing, and opening, links and schedules can follow the .xtable to its .prpt
 * while the .xtable is unchanged; once it is edited, it opens and runs as itself again.</li>
 * <li>The .xtable is never changed or removed here: it stays as the backup until an administrator removes it.</li>
 * <li>A .prpt already at the target that wasn't made from this .xtable is never touched.</li>
 * </ul>
 * Everything is read and written as the signed-in user, so the repository's own permissions apply as well.
 */
public final class QuickMigration {
  /** On the .xtable: the id of the .prpt made from it. */
  static final String CONVERTED_TO = "studio.quick.convertedTo";
  /** On the .prpt: the id of the .xtable it was made from. */
  static final String CONVERTED_FROM = "studio.quick.convertedFrom";
  /**
   * On the .prpt: the path of the .xtable it was made from, so that links to the .xtable still lead to it after the
   * .xtable went to the trash.
   */
  static final String CONVERTED_FROM_PATH = "studio.quick.convertedFromPath";
  /** On the .prpt: the checksum of the .xtable as it was converted. */
  static final String SOURCE_CHECKSUM = "studio.quick.sourceChecksum";
  /** The most files one bulk run looks at; the rest wait for the next run. */
  static final int MAX_FILES = 5_000;
  static final int MAX_DEPTH = 64;
  static final int MAX_BYTES = QuickReportResource.MAX_BYTES;

  /** What became of one .xtable. */
  enum Outcome {
    /** A .prpt was made (or, in a dry run, would be). */
    CONVERTED,
    /** It was converted before, and hasn't changed since. */
    ALREADY,
    /** It was converted before, and the .xtable changed since: the .prpt may hold Designer work, so it is left alone. */
    CHANGED_SINCE,
    /** A .prpt that wasn't made from it is at the target. */
    TARGET_TAKEN,
    /** The signed-in user may not do it. */
    NOT_ALLOWED,
    /** It isn't a Quick report, or it is too large. */
    NOT_A_REPORT,
    FAILED
  }

  record Result( String path, Outcome outcome, String target, String message ) {
    ObjectNode json() {
      ObjectNode n = Json.MAPPER.createObjectNode().put( "path", path ).put( "outcome", outcome.name().toLowerCase( Locale.ROOT ) );
      if ( target != null ) {
        n.put( "target", target );
      }
      if ( message != null ) {
        n.put( "message", message );
      }
      return n;
    }
  }

  private final IUnifiedRepository repo;
  private final QuickReportResource.Converter converter;
  /** Whether reports are written with their Quick settings (the administrator setting); without them the .prpt can't open in Quick. */
  private final BooleanSupplier quickInPrpt;

  QuickMigration( IUnifiedRepository repo, QuickReportResource.Converter converter, BooleanSupplier quickInPrpt ) {
    this.repo = repo;
    this.converter = converter;
    this.quickInPrpt = quickInPrpt;
  }

  /** Where the .prpt made from this .xtable is, if it was converted and the user can read the .prpt; else null. */
  String target( String path ) {
    return link( path ).target();
  }

  /**
   * Where opening and schedules of this .xtable lead. {@code target}: its .prpt, when the .xtable is unchanged since it
   * was converted (or was removed after); null otherwise. {@code changedSince}: the .prpt made from it when the .xtable
   * was edited after conversion; then it opens and runs as itself, so an edit is never ignored.
   */
  record Link( String target, String changedSince ) {
    static final Link NONE = new Link( null, null );
  }

  Link link( String path ) {
    try {
      return find( path );
    } catch ( IOException e ) {
      return Link.NONE;
    }
  }

  private Link find( String path ) throws IOException {
    RepositoryFile f = path == null ? null : repo.getFile( path );
    if ( f == null && path != null && path.toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) ) {
      // removed after conversion: its .prpt, next to where it was, says it was made from this path
      RepositoryFile t = repo.getFile( path.substring( 0, path.length() - ".xtable".length() ) + ".prpt" );
      return t != null && !t.isFolder() && path.equals( metadata( t.getId() ).get( CONVERTED_FROM_PATH ) ) ? new Link( t.getPath(), null ) : Link.NONE;
    }
    if ( f == null || f.isFolder() ) {
      return Link.NONE;
    }
    RepositoryFile t = convertedTo( f );
    if ( t == null ) {
      return Link.NONE;
    }
    // edited after conversion: the .prpt doesn't have the edit, so don't lead there (fails closed: unreadable = changed)
    byte[] bytes = read( f );
    Object was = metadata( t.getId() ).get( SOURCE_CHECKSUM );
    return bytes != null && was != null && checksum( bytes ).equals( was.toString() ) ? new Link( t.getPath(), null ) : new Link( null, t.getPath() );
  }

  /**
   * "Remove originals" (an administrator): the converted Quick reports in a folder and its sub-folders that haven't
   * changed since, with the schedules that still name them. Without the confirmation that this list gives (or when the
   * list changed since), nothing is done; with it, they go to the trash, from where they can be restored.
   *
   * @param schedules the schedules that name each path
   */
  ObjectNode originals( String path, String confirm, java.util.function.Function<String, java.util.List<String>> schedules ) {
    RepositoryFile root = path == null ? null : repo.getFile( path );
    if ( root == null || !root.isFolder() ) {
      throw new Json.BadRequest( "folder must be a repository folder" );
    }
    ObjectNode out = Json.MAPPER.createObjectNode();
    ArrayNode remove = out.putArray( "remove" );
    ArrayNode kept = out.putArray( "kept" );
    java.util.List<RepositoryFile[]> pairs = new java.util.ArrayList<>();
    StringBuilder list = new StringBuilder();
    Deque<RepositoryFile> todo = new ArrayDeque<>();
    Map<Serializable, Integer> depth = new HashMap<>();
    todo.add( root );
    depth.put( root.getId(), 0 );
    int seen = 0;
    while ( !todo.isEmpty() && seen < MAX_FILES ) {
      RepositoryFile folder = todo.poll();
      for ( RepositoryFile c : repo.getChildren( folder.getId() ) ) {
        if ( c.isFolder() ) {
          int d = depth.get( folder.getId() ) + 1;
          if ( d <= MAX_DEPTH ) {
            depth.put( c.getId(), d );
            todo.add( c );
          }
          continue;
        }
        if ( !c.getName().toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) || seen++ >= MAX_FILES ) {
          continue;
        }
        RepositoryFile made = convertedTo( c );
        String why = null;
        if ( made == null ) {
          why = "not converted";
        } else {
          try {
            byte[] bytes = read( c );
            if ( bytes == null || !checksum( bytes ).equals( metadata( made.getId() ).get( SOURCE_CHECKSUM ) ) ) {
              why = "changed after it was converted";
            }
          } catch ( IOException e ) {
            why = "it can't be read";
          }
        }
        if ( why != null ) {
          kept.addObject().put( "path", c.getPath() ).put( "reason", why );
          continue;
        }
        ObjectNode n = remove.addObject().put( "path", c.getPath() ).put( "target", made.getPath() );
        ArrayNode named = n.putArray( "schedules" );
        java.util.List<String> js = schedules.apply( c.getPath() );
        js.forEach( named::add );
        pairs.add( new RepositoryFile[] { c, made } );
        list.append( c.getPath() ).append( '\n' ).append( made.getPath() ).append( '\n' ).append( String.join( "\n", js ) ).append( "\n\n" );
      }
    }
    String token = checksum( list.toString().getBytes( StandardCharsets.UTF_8 ) );
    out.put( "confirm", token );
    if ( confirm == null || !confirm.equals( token ) || pairs.isEmpty() ) {
      out.put( "removed", 0 );
      if ( confirm != null && !confirm.equals( token ) ) {
        out.put( "message", "The list changed since it was shown; nothing was removed. Check it again." );
      }
      return out;
    }
    int removed = 0;
    for ( RepositoryFile[] p : pairs ) {
      Map<String, Serializable> meta = new HashMap<>( metadata( p[ 1 ].getId() ) );
      meta.put( CONVERTED_FROM_PATH, p[ 0 ].getPath() );
      repo.setFileMetadata( p[ 1 ].getId(), meta );
      // not permanent: the repository's trash, from where it can be restored
      repo.deleteFile( p[ 0 ].getId(), false, "Converted to " + p[ 1 ].getPath() );
      removed++;
    }
    out.put( "removed", removed );
    return out;
  }

  /**
   * Converts the .xtable files in a folder and its sub-folders (an administrator's bulk run).
   *
   * @param dryRun says what would happen, and writes nothing
   */
  ObjectNode folder( String path, boolean dryRun ) {
    ObjectNode out = Json.MAPPER.createObjectNode();
    ArrayNode results = out.putArray( "results" );
    Map<String, Integer> counts = new HashMap<>();
    RepositoryFile root = path == null ? null : repo.getFile( path );
    if ( root == null || !root.isFolder() ) {
      throw new Json.BadRequest( "folder must be a repository folder" );
    }
    Deque<RepositoryFile> todo = new ArrayDeque<>();
    Map<Serializable, Integer> depth = new HashMap<>();
    todo.add( root );
    depth.put( root.getId(), 0 );
    int seen = 0;
    boolean more = false;
    while ( !todo.isEmpty() ) {
      RepositoryFile folder = todo.poll();
      for ( RepositoryFile c : repo.getChildren( folder.getId() ) ) {
        if ( c.isFolder() ) {
          int d = depth.get( folder.getId() ) + 1;
          if ( d <= MAX_DEPTH ) {
            depth.put( c.getId(), d );
            todo.add( c );
          }
        } else if ( c.getName().toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) ) {
          if ( seen++ >= MAX_FILES ) {
            more = true;
            break;
          }
          Result r = convert( c, dryRun );
          counts.merge( r.outcome().name().toLowerCase( Locale.ROOT ), 1, Integer::sum );
          results.add( r.json() );
        }
      }
      if ( more ) {
        break;
      }
    }
    out.put( "dryRun", dryRun ).put( "more", more );
    out.set( "counts", Json.MAPPER.valueToTree( counts ) );
    return out;
  }

  /** Converts one .xtable by its path (on open, or one file of a bulk run). */
  Result file( String path, boolean dryRun ) {
    if ( path == null || !path.startsWith( "/" ) || !path.toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) ) {
      throw new Json.BadRequest( "path must be a repository path to a Quick report (.xtable)" );
    }
    RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      // also what a user without read permission gets: the repository hides the file
      return new Result( path, Outcome.NOT_A_REPORT, null, "No such report: " + path );
    }
    return convert( f, dryRun );
  }

  Result convert( RepositoryFile xtable, boolean dryRun ) {
    String path = xtable.getPath();
    String targetPath = path.substring( 0, path.length() - ".xtable".length() ) + ".prpt";
    try {
      if ( !quickInPrpt.getAsBoolean() ) {
        return new Result( path, Outcome.NOT_ALLOWED, null,
          "Reports are written without their Quick settings on this server (" + QuickSettings.ENABLED + " is off), so a converted report couldn't open in Quick" );
      }
      byte[] bytes = read( xtable );
      if ( bytes == null ) {
        return new Result( path, Outcome.NOT_A_REPORT, null, "The report is too large to convert" );
      }
      JsonNode file;
      try {
        file = Json.parse( new String( bytes, StandardCharsets.UTF_8 ) );
      } catch ( RuntimeException e ) {
        return new Result( path, Outcome.NOT_A_REPORT, null, "It isn't a Quick report" );
      }
      if ( !"report".equals( Json.text( file, "kind", "" ) ) ) {
        return new Result( path, Outcome.NOT_A_REPORT, null, "It isn't a Quick report" );
      }
      String sum = checksum( bytes );

      // converted before?
      RepositoryFile made = convertedTo( xtable );
      if ( made != null ) {
        Object was = metadata( made.getId() ).get( SOURCE_CHECKSUM );
        return sum.equals( was )
          ? new Result( path, Outcome.ALREADY, made.getPath(), null )
          : new Result( path, Outcome.CHANGED_SINCE, made.getPath(), "The Quick report changed after it was converted; its .prpt is left as it is" );
      }
      RepositoryFile there = repo.getFile( targetPath );
      if ( there != null ) {
        Object from = there.isFolder() ? null : metadata( there.getId() ).get( CONVERTED_FROM );
        if ( from != null && from.toString().equals( String.valueOf( xtable.getId() ) ) ) {
          // made from it, but the link back was lost (a failed run): mend the link, change nothing else
          if ( !dryRun ) {
            link( xtable, there );
          }
          return new Result( path, Outcome.ALREADY, targetPath, null );
        }
        return new Result( path, Outcome.TARGET_TAKEN, targetPath, targetPath + " is already there and wasn't made from this report" );
      }

      // may the user? Copying the permissions needs the right to manage them, as does setting the owner
      String folderPath = path.substring( 0, path.lastIndexOf( '/' ) );
      if ( !repo.hasAccess( path, EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE, RepositoryFilePermission.ACL_MANAGEMENT ) )
        || !repo.hasAccess( folderPath.isEmpty() ? "/" : folderPath, EnumSet.of( RepositoryFilePermission.WRITE ) ) ) {
        return new Result( path, Outcome.NOT_ALLOWED, targetPath,
          "Converting needs the right to change the report, its folder and its permissions; ask an administrator" );
      }
      RepositoryFileAcl acl = repo.getAcl( xtable.getId() );
      if ( acl == null ) {
        return new Result( path, Outcome.NOT_ALLOWED, targetPath, "The report's permissions can't be read, so they can't be copied" );
      }
      // converted in memory on a dry run too (nothing is written), so it reports what a real run would, such as a
      // report with no saved query
      byte[] prpt = converter.convert( file );
      if ( dryRun ) {
        return new Result( path, Outcome.CONVERTED, targetPath, null );
      }
      RepositoryFile folder = repo.getFile( folderPath.isEmpty() ? "/" : folderPath );
      String name = targetPath.substring( targetPath.lastIndexOf( '/' ) + 1 );
      RepositoryFile wanted = new RepositoryFile.Builder( name ).title( xtable.getTitle() ).description( xtable.getDescription() ).build();
      RepositoryFileAcl copy = new RepositoryFileAcl.Builder( acl ).id( null ).build();
      RepositoryFile created = repo.createFile( folder.getId(), wanted,
        new SimpleRepositoryFileData( new ByteArrayInputStream( prpt ), "UTF-8", "application/zip" ), copy, "Converted from " + path );
      Map<String, Serializable> meta = new HashMap<>( metadata( created.getId() ) );
      meta.put( CONVERTED_FROM, String.valueOf( xtable.getId() ) );
      meta.put( SOURCE_CHECKSUM, sum );
      meta.put( CONVERTED_FROM_PATH, path );
      repo.setFileMetadata( created.getId(), meta );
      link( xtable, created );
      return new Result( path, Outcome.CONVERTED, created.getPath() == null ? targetPath : created.getPath(), null );
    } catch ( Json.BadRequest e ) {
      return new Result( path, Outcome.NOT_A_REPORT, null, e.getMessage() );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      return new Result( path, Outcome.NOT_ALLOWED, targetPath, "The repository refused it: " + e.getMessage() );
    } catch ( Exception e ) {
      return new Result( path, Outcome.FAILED, targetPath, e.getClass().getSimpleName() );
    }
  }

  /** The .prpt made from this .xtable, when the link holds both ways; null otherwise. */
  private RepositoryFile convertedTo( RepositoryFile xtable ) {
    Object id = metadata( xtable.getId() ).get( CONVERTED_TO );
    if ( id == null ) {
      return null;
    }
    RepositoryFile t = repo.getFileById( id.toString() );
    if ( t == null || t.isFolder() ) {
      return null;
    }
    Object back = metadata( t.getId() ).get( CONVERTED_FROM );
    // a link one way only (a file put in place of the .prpt) doesn't count
    return back != null && back.toString().equals( String.valueOf( xtable.getId() ) ) ? t : null;
  }

  private void link( RepositoryFile xtable, RepositoryFile prpt ) {
    Map<String, Serializable> meta = new HashMap<>( metadata( xtable.getId() ) );
    meta.put( CONVERTED_TO, String.valueOf( prpt.getId() ) );
    repo.setFileMetadata( xtable.getId(), meta );
  }

  private Map<String, Serializable> metadata( Serializable id ) {
    Map<String, Serializable> m = repo.getFileMetadata( id );
    return m == null ? Map.of() : m;
  }

  private byte[] read( RepositoryFile f ) throws IOException {
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      byte[] bytes = in.readNBytes( MAX_BYTES + 1 );
      return bytes.length > MAX_BYTES ? null : bytes;
    }
  }

  static String checksum( byte[] bytes ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( bytes ) );
    } catch ( java.security.NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }
}
