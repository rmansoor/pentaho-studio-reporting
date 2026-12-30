/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Report templates (RD-12.1, CWBA-271): a new report can start from one of the four templates Report Designer ships
 * (Cobalt, Jade, Maple, Nickel) or from a {@code .prpt} in the repository's templates folder ({@value #FOLDER_SETTING},
 * by default {@value #DEFAULT_FOLDER}); a saved report can be saved there as a template.
 * <p>
 * A report made from a template is the template as it is (bands, styles, page setup, data source, functions and its
 * own files), named after the new file: what Report Designer makes when it starts from a template. Templates in the
 * repository are read and written as the signed-in user, so the folder's permissions decide who sees and adds them.
 */
final class ReportTemplates {
  /** The templates shipped with the plugin, by id, in the order they are offered. */
  static final List<String> SHIPPED = List.of( "cobalt", "jade", "maple", "nickel" );
  static final String SHIPPED_PREFIX = "shipped:";
  static final String FOLDER_SETTING = "studio.reporting.designer.templateFolder";
  static final String DEFAULT_FOLDER = "/public/Templates";

  private ReportTemplates() {
  }

  static String folder() {
    String f = System.getProperty( FOLDER_SETTING, DEFAULT_FOLDER ).trim();
    return f.isEmpty() || !f.startsWith( "/" ) ? DEFAULT_FOLDER : f.replaceAll( "/+$", "" );
  }

  /**
   * The templates a new report can start from: the shipped ones, then the {@code .prpt} files in the templates folder
   * the user can read; and whether the folder is there.
   */
  static ObjectNode list( IUnifiedRepository repo ) {
    ObjectNode out = Json.MAPPER.createObjectNode();
    ArrayNode a = out.putArray( "templates" );
    for ( String id : SHIPPED ) {
      a.addObject().put( "id", SHIPPED_PREFIX + id ).put( "name", title( id ) ).put( "shipped", true );
    }
    String folder = folder();
    out.put( "folder", folder );
    RepositoryFile f = repo == null ? null : repo.getFile( folder );
    out.put( "folderExists", f != null && f.isFolder() );
    if ( f != null && f.isFolder() ) {
      for ( RepositoryFile c : repo.getChildren( f.getId() ) ) {
        if ( !c.isFolder() && c.getName().toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
          String name = c.getTitle() != null && !c.getTitle().isBlank() ? c.getTitle() : c.getName();
          if ( name.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
            name = name.substring( 0, name.length() - 5 ); // a title is often the file name
          }
          a.addObject().put( "id", c.getPath() ).put( "name", name ).put( "shipped", false );
        }
      }
    }
    return out;
  }

  private static String title( String id ) {
    return Character.toUpperCase( id.charAt( 0 ) ) + id.substring( 1 );
  }

  /** The bytes of a template: a shipped one by its id, or a {@code .prpt} in the templates folder, read as the user. */
  static byte[] bytes( IUnifiedRepository repo, String id ) throws Exception {
    if ( id.startsWith( SHIPPED_PREFIX ) ) {
      String name = id.substring( SHIPPED_PREFIX.length() );
      if ( !SHIPPED.contains( name ) ) {
        throw new Json.BadRequest( "No such template: " + name );
      }
      try ( InputStream in = ReportTemplates.class.getResourceAsStream( "templates/" + name + ".prpt" ) ) {
        if ( in == null ) {
          throw new IllegalStateException( "The template " + name + " is missing from the plugin" );
        }
        return in.readAllBytes();
      }
    }
    String folder = folder();
    if ( !id.startsWith( folder + "/" ) || id.indexOf( '/', folder.length() + 1 ) >= 0 || id.contains( ".." )
      || !id.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      throw new Json.BadRequest( "A template is one of the shipped ones or a .prpt in " + folder );
    }
    RepositoryFile f = repo.getFile( id );
    if ( f == null || f.isFolder() ) {
      throw new Json.BadRequest( "No such template: " + id );
    }
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      return in.readAllBytes();
    }
  }

  /** A new report from a template's bytes: the template, named {@code title}. */
  static byte[] create( byte[] template, String title ) throws Exception {
    MasterReport report = DocumentIO.parse( template );
    report.setName( title );
    return DocumentWriter.write( report );
  }

  /** A template name a file can have: without the extension, no path, not blank. */
  static String templateName( String name ) {
    String n = name == null ? "" : name.trim();
    if ( n.toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      n = n.substring( 0, n.length() - 5 ).trim();
    }
    if ( n.isEmpty() || n.length() > 100 || n.contains( "/" ) || n.contains( "\\" ) || n.startsWith( "." ) ) {
      throw new Json.BadRequest( "A template name is a plain name, up to 100 characters" );
    }
    return n;
  }

  /**
   * Saves a stored report as a template in the templates folder, as the user: a copy of the report's file as stored.
   * An existing template of that name is only replaced when asked to.
   */
  static String save( IUnifiedRepository repo, String reportPath, String name, boolean replace ) throws Exception {
    String n = templateName( name );
    String bad = DesignerResource.reserved( n, repo.getReservedChars() );
    if ( bad != null ) {
      throw new Json.BadRequest( "A template name can't contain " + bad );
    }
    String folder = folder();
    RepositoryFile dir = repo.getFile( folder );
    if ( dir == null || !dir.isFolder() ) {
      throw new NoFolder( "There is no templates folder (" + folder + "); an administrator can create it" );
    }
    RepositoryFile source = reportPath == null ? null : repo.getFile( reportPath );
    if ( source == null || source.isFolder() || !source.getName().toLowerCase( Locale.ROOT ).endsWith( ".prpt" ) ) {
      throw new Json.BadRequest( "Save the report first; a template is made from the saved report" );
    }
    byte[] bytes;
    try ( InputStream in = repo.getDataForRead( source.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      bytes = in.readAllBytes();
    }
    DocumentIO.parse( bytes ); // a report the designer can open (and within the size limits)
    String path = folder + "/" + n + ".prpt";
    RepositoryFile existing = repo.getFile( path );
    SimpleRepositoryFileData data = new SimpleRepositoryFileData( new ByteArrayInputStream( bytes ), "UTF-8", "application/zip" );
    if ( existing != null ) {
      if ( !replace || existing.isFolder() ) {
        throw new Exists( "A template named " + n + " is already there" );
      }
      repo.updateFile( existing, data, "Saved as a template in the web Report Designer" );
    } else {
      repo.createFile( dir.getId(), new RepositoryFile.Builder( n + ".prpt" ).title( n ).build(), data,
        "Saved as a template in the web Report Designer" );
    }
    return path;
  }

  /** The templates folder isn't there. */
  static final class NoFolder extends RuntimeException {
    NoFolder( String m ) {
      super( m );
    }
  }

  /** A template of that name is there, and replacing it wasn't asked for. */
  static final class Exists extends RuntimeException {
    Exists( String m ) {
      super( m );
    }
  }
}
