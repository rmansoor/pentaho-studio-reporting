/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Unsaved new reports (CWBA-832). A new report is a draft until its first Save: a .prpt in a hidden folder in the
 * author's own home folder, {@code /home/<user>/.drafts/<uuid>.prpt}, written as the author, so the repository keeps
 * everyone else out and every designer endpoint (fields, layout, preview) reads it by its path as any report. The first
 * Save writes it where the author chooses and then deletes the draft.
 * <p>
 * Cleanup runs as the author when they start another draft: drafts not changed for {@link #MAX_AGE_MS} go, and at most
 * {@link #MAX_DRAFTS} stay. It deletes only files whose path is exactly a draft path of the caller; nothing else in the
 * folder is touched.
 */
public final class DraftStore {
  private static final Log LOG = LogFactory.getLog( DraftStore.class );

  /** The folder's name in a home folder. */
  public static final String FOLDER = ".drafts";
  /** Drafts not changed for a week are deleted. */
  public static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
  /** Drafts one author keeps at most (the oldest go first). */
  public static final int MAX_DRAFTS = 20;
  /** A draft's file name: a random UUID, lower case, and .prpt. */
  private static final Pattern NAME = Pattern.compile( "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.prpt" );

  public static final String REFUSED_TARGET = "Reports can't be saved in the drafts folder; choose another folder";
  public static final String REFUSED_LINK = "a link can't open an unsaved report; save it first";

  private DraftStore() {
  }

  /** The caller's drafts folder, or null for a user name that can't be one path segment. */
  static String folder( String user ) {
    if ( user == null || user.isBlank() || user.contains( "/" ) || user.contains( ".." ) ) {
      return null;
    }
    return "/home/" + user + "/" + FOLDER;
  }

  /** Whether the path is exactly one of the user's drafts: /home/&lt;user&gt;/.drafts/&lt;uuid&gt;.prpt. */
  public static boolean isOwnDraft( String path, String user ) {
    String folder = folder( user );
    if ( folder == null || path == null || !path.startsWith( folder + "/" ) ) {
      return false;
    }
    return NAME.matcher( path.substring( folder.length() + 1 ) ).matches();
  }

  /** Whether the path is any user's draft (/home/&lt;someone&gt;/.drafts/&lt;uuid&gt;.prpt). */
  public static boolean isDraft( String path ) {
    if ( path == null || !path.startsWith( "/home/" ) ) {
      return false;
    }
    String[] parts = path.split( "/", -1 );
    return parts.length == 5 && !parts[ 2 ].isEmpty() && FOLDER.equals( parts[ 3 ] ) && NAME.matcher( parts[ 4 ] ).matches();
  }

  /** Whether a path lies in or is a drafts folder anywhere: no report may be saved, created or linked there. */
  public static boolean inDraftsFolder( String path ) {
    if ( path == null ) {
      return false;
    }
    for ( String segment : path.split( "/" ) ) {
      if ( FOLDER.equalsIgnoreCase( segment.strip() ) ) {
        return true;
      }
    }
    return false;
  }

  /**
   * A new draft path for the user, its hidden folder made when missing; their old drafts are cleaned up first.
   *
   * @throws SecurityException when the user has no home folder to keep drafts in
   */
  static String newDraft( IUnifiedRepository repo, String user, long now ) {
    String folderPath = folder( user );
    if ( folderPath == null ) {
      throw new SecurityException( "Unsaved reports need a home folder" );
    }
    RepositoryFile folder = repo.getFile( folderPath );
    if ( folder == null ) {
      RepositoryFile home = repo.getFile( "/home/" + user );
      if ( home == null || !home.isFolder() ) {
        throw new SecurityException( "Unsaved reports need a home folder" );
      }
      folder = repo.createFolder( home.getId(), new RepositoryFile.Builder( FOLDER ).folder( true ).hidden( true ).build(),
        "Unsaved reports of the web Report Designer" );
    } else if ( !folder.isFolder() ) {
      throw new SecurityException( "Unsaved reports need a home folder" );
    }
    cleanup( repo, user, folder, now, MAX_DRAFTS - 1 );
    return folderPath + "/" + UUID.randomUUID() + ".prpt";
  }

  /**
   * Deletes the user's old drafts: those not changed for {@link #MAX_AGE_MS}, then the oldest until {@code keep} are
   * left. Only exact draft paths of this user count; anything else in the folder is left alone.
   *
   * @return how many were deleted
   */
  static int cleanup( IUnifiedRepository repo, String user, RepositoryFile folder, long now, int keep ) {
    List<RepositoryFile> drafts = new ArrayList<>();
    for ( RepositoryFile c : repo.getChildren( folder.getId() ) ) {
      if ( !c.isFolder() && isOwnDraft( c.getPath(), user ) ) {
        drafts.add( c );
      }
    }
    drafts.sort( Comparator.comparingLong( DraftStore::changedAt ) );
    int deleted = 0;
    for ( int i = 0; i < drafts.size(); i++ ) {
      RepositoryFile d = drafts.get( i );
      boolean old = now - changedAt( d ) > MAX_AGE_MS;
      boolean over = drafts.size() - i > keep;
      if ( !old && !over ) {
        break;
      }
      if ( delete( repo, d, "An unsaved report of the web Report Designer, cleaned up" ) ) {
        deleted++;
      }
    }
    return deleted;
  }

  /** Deletes a draft for good (not to the trash); false when the repository refused, which the next cleanup retries. */
  static boolean delete( IUnifiedRepository repo, RepositoryFile draft, String why ) {
    try {
      repo.deleteFile( draft.getId(), true, why );
      return true;
    } catch ( RuntimeException e ) {
      LOG.warn( "An unsaved report couldn't be deleted: " + e.getMessage() );
      return false;
    }
  }

  private static long changedAt( RepositoryFile f ) {
    return f.getLastModifiedDate() != null ? f.getLastModifiedDate().getTime() : f.getCreatedDate() != null ? f.getCreatedDate().getTime() : 0L;
  }
}
