/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.docbundle.DocumentMetaData;
import org.pentaho.reporting.libraries.docbundle.MemoryDocumentBundle;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.PropertyResourceBundle;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The report's own files (RD-10.2, CWBA-268): what Report Designer keeps in the .prpt next to the report, marked
 * "sticky" so every save carries them over: images that elements name by their path, and resource bundles
 * ({@code .properties}) that resource labels read. The document lists them as {@value #FIELD}:
 * {@code [{path, mimeType, size}]}.
 * <p>
 * A save changes them by the list it sends:
 * <ul>
 * <li>an entry with {@code "$embed": {"name", "mimeType", "data"}} adds a file or replaces the one at its path
 * (base64; the same bytes as stored are no change);</li>
 * <li>a resource bundle's entry with {@code "texts": {key: text}} (RD-10.3, {@link BundleTexts}) writes the file from
 * them, or makes it when it is new; the same texts as stored are no change;</li>
 * <li>a stored file left out of the list is deleted, unless an element still names it (refused, with the element).</li>
 * </ul>
 * New files are PNG, JPEG or GIF images under {@value #IMAGES} (the checks of an embedded image, {@link ImageValues})
 * and resource bundles at the top of the report ({@code name.properties}, {@code name_de.properties}), which must read
 * as one, and style files ({@code name.prptstyle}, RD-10.1), which the engine must read and which are written again from
 * their rules (an entry with {@code "rules"} writes one from the designer, {@link StyleSheets}); nothing else can be added, so a save can't put content, scripts or another report's parts into the file.
 * Images embedded in a single element ({@code resources/image<n>}) are not listed: the writer makes them from the
 * element, which can replace its image with a new upload. Model files a Metadata source embeds are not listed either.
 */
final class BundleResources {
  static final String FIELD = "resources";
  static final String IMAGES = "images/";
  /** The most files a report can have from the web designer, and the largest resource bundle. */
  static final int MAX_FILES = 100;
  static final int MAX_PROPERTIES_BYTES = 1024 * 1024;
  /** The most bytes one save can add. */
  static final int MAX_ADDED_BYTES = 20 * 1024 * 1024;
  private static final String PROPERTIES = ".properties";
  /** RD-10.1: a style file's rules (see {@link StyleSheets}). */
  static final String RULES = "rules";
  private static final Pattern NAME = Pattern.compile( "[A-Za-z0-9][A-Za-z0-9_.-]{0,99}" );
  private static final Pattern LOCALE = Pattern.compile( "_[a-z]{2,3}(_[A-Z]{2})?(_[A-Za-z0-9]+)?$" );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private BundleResources() {
  }

  /** What a save changed in the report's files. */
  static final class Changes {
    static final Changes NONE = new Changes( 0, Set.of() );
    private final int count;
    private final Set<String> deleted;

    Changes( int count, Set<String> deleted ) {
      this.count = count;
      this.deleted = deleted;
    }

    int count() {
      return count;
    }

    /** Refuses the save when an element of the changed report still names a deleted file. */
    void checkUnused( MasterReport report ) {
      if ( deleted.isEmpty() ) {
        return;
      }
      Set<String> bases = new TreeSet<>();
      DocumentBundle b = report.getBundle();
      for ( String d : deleted ) {
        if ( d.endsWith( PROPERTIES ) && !anotherLocale( b, base( d ) ) ) {
          bases.add( base( d ) );
        }
      }
      String user = user( report, deleted, bases );
      if ( user != null ) {
        throw new Refused( user );
      }
    }
  }

  /** The listed files of a report: its sticky entries, but the Metadata models its data sources embed. */
  static ArrayNode read( MasterReport report ) {
    ArrayNode a = F.arrayNode();
    DocumentBundle b = report.getBundle();
    if ( b == null ) {
      return a;
    }
    Set<String> models = new LinkedHashSet<>();
    DocumentWriter.models( report, models );
    for ( String p : new TreeSet<>( Arrays.asList( b.getMetaData().getManifestEntryNames() ) ) ) {
      if ( !sticky( b, p ) || models.contains( p ) || p.endsWith( "/" ) ) {
        continue;
      }
      ObjectNode f = a.addObject().put( "path", p ).put( "mimeType", mime( b, p ) ).put( "size", size( b, p ) );
      byte[] data = p.endsWith( PROPERTIES ) ? bytes( b, p ) : null;
      Map<String, String> texts = data == null ? null : BundleTexts.parse( data );
      if ( texts != null ) {
        f.set( BundleTexts.FIELD, BundleTexts.json( texts ) ); // RD-10.3: edited in the designer
      }
      if ( p.endsWith( StyleSheets.EXTENSION ) ) {
        // RD-10.1: a style file's rules, edited in the designer
        byte[] style = bytes( b, p );
        org.pentaho.reporting.engine.classic.core.style.css.ElementStyleDefinition d = style == null ? null : StyleSheets.parse( report, style );
        if ( d != null ) {
          f.set( RULES, StyleSheets.rules( d ) );
        }
      }
    }
    return a;
  }

  /**
   * Applies the listed files to the report: the report then holds a bundle with them, which every later step uses (the
   * image checks, the writer, the preview).
   */
  static Changes apply( MasterReport report, JsonNode stored, JsonNode edited ) {
    if ( !edited.isArray() ) {
      throw new Refused( "The report's files must be a list" );
    }
    if ( edited.size() > MAX_FILES ) {
      throw new Refused( "A report can have at most " + MAX_FILES + " files" );
    }
    DocumentBundle b = report.getBundle();
    Set<String> before = new LinkedHashSet<>();
    for ( JsonNode s : stored ) {
      before.add( s.path( "path" ).asText() );
    }
    Map<String, byte[]> put = new LinkedHashMap<>();
    Map<String, String> types = new LinkedHashMap<>();
    Set<String> kept = new LinkedHashSet<>();
    long added = 0;
    for ( JsonNode e : edited ) {
      String path = e.path( "path" ).asText();
      if ( !kept.add( path ) ) {
        throw new Refused( "The report lists the file " + path + " twice" );
      }
      if ( !e.has( ImageValues.EMBED ) && e.has( BundleTexts.FIELD ) && path.endsWith( PROPERTIES ) ) {
        // RD-10.3: a resource bundle written from its texts; the same texts as stored are no change (comments stay)
        String where = "The file " + path;
        checkPath( path, before, where );
        Map<String, String> texts = BundleTexts.fromJson( e.get( BundleTexts.FIELD ), where );
        byte[] old = before.contains( path ) ? bytes( b, path ) : null;
        if ( old != null && texts.equals( BundleTexts.parse( old ) ) ) {
          continue;
        }
        byte[] bytes = BundleTexts.write( texts );
        if ( bytes.length > MAX_PROPERTIES_BYTES ) {
          throw new Refused( where + ": a resource bundle can be at most " + MAX_PROPERTIES_BYTES / 1024 + " KB" );
        }
        added += bytes.length;
        if ( added > MAX_ADDED_BYTES ) {
          throw new Refused( "A save can add at most " + MAX_ADDED_BYTES / ( 1024 * 1024 ) + " MB of files" );
        }
        put.put( path, bytes );
        types.put( path, "text/plain" );
        continue;
      }
      if ( !e.has( ImageValues.EMBED ) && e.has( RULES ) && path.endsWith( StyleSheets.EXTENSION ) ) {
        // RD-10.1: a style file written from its rules; the same rules as stored are no change
        String where = "The style file " + path;
        checkPath( path, before, where );
        org.pentaho.reporting.engine.classic.core.style.css.ElementStyleDefinition old = null;
        if ( before.contains( path ) ) {
          byte[] was = bytes( b, path );
          old = was == null ? null : StyleSheets.parse( report, was );
          if ( old == null ) {
            throw new Refused( where + " doesn't read as a style file; replace it with an upload" );
          }
          if ( DocumentApplier.same( StyleSheets.rules( old ), e.get( RULES ) ) ) {
            continue;
          }
        }
        byte[] bytes = StyleSheets.write( StyleSheets.rules( old, e.get( RULES ), where ) );
        added = add( added, bytes, where );
        put.put( path, bytes );
        types.put( path, "text/xml" );
        continue;
      }
      if ( !e.has( ImageValues.EMBED ) ) {
        if ( !before.contains( path ) ) {
          throw new Refused( "The report has no file " + path + "; add it as an upload" );
        }
        continue;
      }
      JsonNode up = e.get( ImageValues.EMBED );
      String where = "The file " + path;
      String type;
      byte[] bytes;
      if ( path.endsWith( PROPERTIES ) ) {
        checkPath( path, before, where );
        bytes = properties( up, where );
        type = "text/plain";
      } else if ( path.endsWith( StyleSheets.EXTENSION ) ) {
        // RD-10.1: an uploaded style file is read by the engine and written again, so only its rules are stored
        checkPath( path, before, where );
        bytes = styleFile( report, up, where );
        type = "text/xml";
      } else {
        String ext = ImageValues.extension( up.path( "mimeType" ).asText() );
        if ( ext == null || !matches( path, ext ) ) {
          throw new Refused( where + ": only PNG, JPEG and GIF images, resource bundles (.properties) and style files (" + StyleSheets.EXTENSION + ") can be added" );
        }
        checkPath( path, before, where );
        bytes = ImageValues.image( up, where );
        type = up.path( "mimeType" ).asText().toLowerCase( Locale.ROOT );
      }
      if ( before.contains( path ) && Arrays.equals( bytes, bytes( b, path ) ) ) {
        continue; // as stored
      }
      added += bytes.length;
      if ( added > MAX_ADDED_BYTES ) {
        throw new Refused( "A save can add at most " + MAX_ADDED_BYTES / ( 1024 * 1024 ) + " MB of files" );
      }
      put.put( path, bytes );
      types.put( path, type );
    }
    Set<String> deleted = new LinkedHashSet<>( before );
    deleted.removeAll( kept );
    if ( put.isEmpty() && deleted.isEmpty() ) {
      return Changes.NONE;
    }
    try {
      report.setBundle( changed( b, put, types, deleted ) );
    } catch ( IOException ex ) {
      throw new Refused( "The report's files couldn't be changed" );
    }
    return new Changes( put.size() + deleted.size(), deleted );
  }

  /**
   * A new file's path: an image in {@value #IMAGES} or a resource bundle at the top, with a plain name; a stored file
   * keeps the path it has.
   */
  private static void checkPath( String path, Set<String> before, String where ) {
    if ( before.contains( path ) ) {
      return;
    }
    String name = path.endsWith( PROPERTIES ) || path.endsWith( StyleSheets.EXTENSION ) ? path
      : path.startsWith( IMAGES ) ? path.substring( IMAGES.length() ) : null;
    if ( name == null || !NAME.matcher( name ).matches() || name.contains( ".." ) ) {
      throw new Refused( where + ": a new image goes into " + IMAGES + "; a resource bundle or style file at the top of the report, with a name of letters, digits, '.', '_' and '-'" );
    }
  }

  private static boolean matches( String path, String ext ) {
    String p = path.toLowerCase( Locale.ROOT );
    return p.endsWith( ext ) || ( ".jpg".equals( ext ) && p.endsWith( ".jpeg" ) );
  }

  private static long add( long added, byte[] bytes, String where ) {
    if ( bytes.length > MAX_PROPERTIES_BYTES ) {
      throw new Refused( where + ": a style file can be at most " + MAX_PROPERTIES_BYTES / 1024 + " KB" );
    }
    if ( added + bytes.length > MAX_ADDED_BYTES ) {
      throw new Refused( "A save can add at most " + MAX_ADDED_BYTES / ( 1024 * 1024 ) + " MB of files" );
    }
    return added + bytes.length;
  }

  /** An uploaded style file, read by the engine and written again from its rules. */
  private static byte[] styleFile( MasterReport report, JsonNode up, String where ) {
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode( up.path( "data" ).asText() );
    } catch ( IllegalArgumentException ex ) {
      throw new Refused( where + ": the data isn't valid base64" );
    }
    if ( bytes.length > MAX_PROPERTIES_BYTES ) {
      throw new Refused( where + ": a style file can be at most " + MAX_PROPERTIES_BYTES / 1024 + " KB" );
    }
    org.pentaho.reporting.engine.classic.core.style.css.ElementStyleDefinition d = StyleSheets.parse( report, bytes );
    if ( d == null ) {
      throw new Refused( where + ": the file isn't a style file the report engine reads" );
    }
    if ( d.getRuleCount() > StyleSheets.MAX_RULES ) {
      throw new Refused( where + ": a style file can have at most " + StyleSheets.MAX_RULES + " rules" );
    }
    return StyleSheets.write( d );
  }

  /** A resource bundle's bytes, once they read as one (UTF-8 or ISO-8859-1, as Java reads them). */
  private static byte[] properties( JsonNode up, String where ) {
    String data = up.path( "data" ).asText();
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode( data );
    } catch ( IllegalArgumentException ex ) {
      throw new Refused( where + ": the data isn't valid base64" );
    }
    if ( bytes.length > MAX_PROPERTIES_BYTES ) {
      throw new Refused( where + ": a resource bundle can be at most " + MAX_PROPERTIES_BYTES / 1024 + " KB" );
    }
    for ( byte x : bytes ) {
      if ( x == 0 ) {
        throw new Refused( where + ": the file isn't a resource bundle (it has binary content)" );
      }
    }
    try {
      new PropertyResourceBundle( new ByteArrayInputStream( bytes ) );
    } catch ( Exception ex ) {
      throw new Refused( where + ": the file isn't a valid resource bundle" );
    }
    return bytes;
  }

  /** A copy of the bundle with the files added, replaced (sticky, as Report Designer keeps them) and deleted. */
  private static DocumentBundle changed( DocumentBundle in, Map<String, byte[]> put, Map<String, String> types, Set<String> deleted )
    throws IOException {
    MemoryDocumentBundle out = new MemoryDocumentBundle();
    if ( in != null ) {
      DocumentMetaData md = in.getMetaData();
      for ( String p : md.getManifestEntryNames() ) {
        if ( deleted.contains( p ) || put.containsKey( p ) || p.endsWith( "/" ) || !in.isEntryReadable( p ) ) {
          continue;
        }
        try ( InputStream i = in.getEntryAsStream( p ); OutputStream o = out.createEntry( p, mime( in, p ) ) ) {
          i.transferTo( o );
        }
        for ( String a : md.getEntryAttributeNames( p ) ) {
          out.getWriteableDocumentMetaData().setEntryAttribute( p, a, md.getEntryAttribute( p, a ) );
        }
      }
      BundleUtilities.copyMetaData( out, in );
    }
    for ( Map.Entry<String, byte[]> e : put.entrySet() ) {
      try ( OutputStream o = out.createEntry( e.getKey(), types.get( e.getKey() ) ) ) {
        o.write( e.getValue() );
      }
      out.getWriteableDocumentMetaData().setEntryAttribute( e.getKey(), BundleUtilities.STICKY_FLAG, "true" );
    }
    return out;
  }

  /** The first element that names a deleted file, or uses a resource bundle of which no file is left, as a message. */
  private static String user( Element e, Set<String> paths, Set<String> bases ) {
    for ( String ns : e.getAttributeNamespaces() ) {
      for ( String n : e.getAttributeNames( ns ) ) {
        Object v = e.getAttribute( ns, n );
        String s = v instanceof String ? (String) v
          : v instanceof ResourceKey && ( (ResourceKey) v ).getIdentifier() instanceof String ? (String) ( (ResourceKey) v ).getIdentifier() : null;
        if ( s == null ) {
          continue;
        }
        if ( paths.contains( s ) && s.endsWith( StyleSheets.EXTENSION ) ) {
          return "The report uses the style file " + s + "; choose another in Styles first, or keep the file";
        }
        if ( paths.contains( s ) ) {
          return label( e ) + " uses the file " + s + "; give it another image first, or keep the file";
        }
        if ( AttributeNames.Core.RESOURCE_IDENTIFIER.equals( n ) && bases.contains( s ) ) {
          return label( e ) + " reads the resource bundle " + s + "; keep one of its files, or change the element first";
        }
      }
    }
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        String u = user( s.getElement( i ), paths, bases );
        if ( u != null ) {
          return u;
        }
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) e;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        String u = user( rl.getSubReport( i ), paths, bases );
        if ( u != null ) {
          return u;
        }
      }
    }
    return null;
  }

  private static String label( Element e ) {
    String name = e.getName();
    String type = e.getElementType() == null ? "element" : e.getElementType().getMetaData().getName();
    return name == null || name.isEmpty() ? "A " + type + " element" : "The element " + name;
  }

  /** A resource bundle's name as a resource label gives it: the file name without locale and extension. */
  static String base( String path ) {
    String n = path.substring( 0, path.length() - PROPERTIES.length() );
    return LOCALE.matcher( n ).replaceFirst( "" );
  }

  private static boolean anotherLocale( DocumentBundle b, String base ) {
    if ( b == null ) {
      return false;
    }
    for ( String p : b.getMetaData().getManifestEntryNames() ) {
      if ( p.endsWith( PROPERTIES ) && base.equals( base( p ) ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean sticky( DocumentBundle b, String p ) {
    return "true".equals( b.getMetaData().getEntryAttribute( p, BundleUtilities.STICKY_FLAG ) );
  }

  private static String mime( DocumentBundle b, String p ) {
    String m = b.getEntryMimeType( p );
    return m == null || m.isEmpty() ? "application/octet-stream" : m;
  }

  private static long size( DocumentBundle b, String p ) {
    byte[] x = bytes( b, p );
    return x == null ? -1 : x.length;
  }

  private static byte[] bytes( DocumentBundle b, String p ) {
    if ( b == null || !b.isEntryExists( p ) || !b.isEntryReadable( p ) ) {
      return null;
    }
    try ( InputStream i = b.getEntryAsStream( p ) ) {
      return i.readAllBytes();
    } catch ( IOException ex ) {
      return null;
    }
  }
}
