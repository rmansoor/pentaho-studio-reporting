/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-0.7 (CWBA-229): every Report Designer sample and template, opened and saved with no edits, reopens with no
 * difference in the report model (the designer's JSON document), and its embedded images still resolve.
 * <p>
 * One normalisation is the engine's bundle writer's own, as in Report Designer's save: embedded JPEG entries are named
 * {@code .jpeg} and typed {@code image/jpeg} (some samples say {@code .jpg} or {@code image/jpeger}); references follow.
 */
class RoundTripConformanceTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** Paths in the JSON where the two documents differ. */
  static void diff( String path, JsonNode a, JsonNode b, List<String> out ) {
    if ( a == null || b == null || a.getNodeType() != b.getNodeType() ) {
      out.add( path + ": " + a + " -> " + b );
      return;
    }
    if ( a.isObject() ) {
      for ( Iterator<String> it = a.fieldNames(); it.hasNext(); ) {
        String k = it.next();
        diff( path + "/" + k, a.get( k ), b.get( k ), out );
      }
      for ( Iterator<String> it = b.fieldNames(); it.hasNext(); ) {
        String k = it.next();
        if ( !a.has( k ) ) {
          out.add( path + "/" + k + ": (absent) -> " + b.get( k ) );
        }
      }
    } else if ( a.isArray() ) {
      if ( a.size() != b.size() ) {
        out.add( path + ": " + a.size() + " items -> " + b.size() );
      }
      for ( int i = 0; i < Math.min( a.size(), b.size() ); i++ ) {
        diff( path + "/" + i, a.get( i ), b.get( i ), out );
      }
    } else if ( !a.equals( b ) ) {
      out.add( path + ": " + a + " -> " + b );
    }
  }

  /** The bundle writer's JPEG naming (see the class comment). */
  static ObjectNode normalised( ObjectNode doc ) {
    ObjectNode d = doc.deepCopy();
    for ( JsonNode e : d.get( "bundle" ) ) {
      ObjectNode o = (ObjectNode) e;
      o.put( "path", o.get( "path" ).asText().replaceAll( "\\.jpg$", ".jpeg" ) );
      if ( "image/jpeger".equals( o.path( "mimeType" ).asText() ) ) {
        o.put( "mimeType", "image/jpeg" );
      }
    }
    return d;
  }

  /** Bundle entries the report's elements reference (images, embedded resources), and whether each exists. */
  static Map<String, Boolean> references( MasterReport r ) {
    Map<String, Boolean> out = new TreeMap<>();
    collect( r, r.getBundle(), out );
    return out;
  }

  private static void collect( Section s, DocumentBundle b, Map<String, Boolean> out ) {
    check( s, b, out );
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      if ( e instanceof Section ) {
        collect( (Section) e, b, out );
      } else {
        check( e, b, out );
      }
    }
    if ( s instanceof RootLevelBand ) {
      for ( int i = 0; i < ( (RootLevelBand) s ).getSubReportCount(); i++ ) {
        collect( ( (RootLevelBand) s ).getSubReport( i ), b, out );
      }
    }
  }

  private static void check( Element e, DocumentBundle b, Map<String, Boolean> out ) {
    for ( String ns : e.getAttributeNamespaces() ) {
      for ( String n : e.getAttributeNames( ns ) ) {
        Object v = e.getAttribute( ns, n );
        if ( v instanceof ResourceKey && ( (ResourceKey) v ).getParent() != null && ( (ResourceKey) v ).getIdentifier() instanceof String ) {
          String path = (String) ( (ResourceKey) v ).getIdentifier();
          out.put( path, entry( b, path ) );
        }
      }
    }
  }

  private static boolean entry( DocumentBundle b, String path ) {
    try {
      return b.isEntryExists( path.startsWith( "/" ) ? path.substring( 1 ) : path );
    } catch ( Exception e ) {
      return false;
    }
  }

  @Test
  void everyFileRoundTripsWithoutModelDifference() throws Exception {
    Map<String, List<String>> differences = new TreeMap<>();
    int files = 0;
    int images = 0;
    for ( File f : DocumentReaderTest.corpus() ) {
      if ( f.getName().equals( "Order Status.prpt" ) ) {
        continue; // its PMD module needs the platform (see DocumentReaderTest)
      }
      files++;
      MasterReport original = DocumentIO.parse( Files.readAllBytes( f.toPath() ) );
      ObjectNode before = normalised( DocumentReader.read( original, Locale.US ) );
      MasterReport reopened = DocumentIO.parse( DocumentWriter.write( original ) );
      ObjectNode after = normalised( DocumentReader.read( reopened, Locale.US ) );
      List<String> d = new ArrayList<>();
      diff( "", before, after, d );
      Map<String, Boolean> refs = references( reopened );
      refs.forEach( ( path, ok ) -> {
        if ( !ok ) {
          d.add( "missing bundle entry " + path );
        }
      } );
      images += refs.size();
      if ( !d.isEmpty() ) {
        differences.put( f.getName(), d.subList( 0, Math.min( 8, d.size() ) ) );
      }
    }
    assertEquals( 39, files );
    assertEquals( Map.of(), differences );
    assertTrue( images > 0, "embedded resources were checked" );
  }

  @Test
  void savingKeepsTheLegacyOutputType() throws Exception {
    MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() ) );
    assertEquals( "html", r.getAttribute( "http://reporting.pentaho.org/namespaces/engine/attributes/core", "preferred-output-type" ) );
    MasterReport again = DocumentIO.parse( DocumentWriter.write( r ) );
    assertEquals( "html", again.getAttribute( "http://reporting.pentaho.org/namespaces/engine/attributes/core", "preferred-output-type" ) );
  }

  @Test
  void mondrianReportsSaveWithStandardJndiProviders() throws Exception {
    for ( String f : new String[] { "Operational Reports/Top N Analysis.prpt", "Operational Reports/Buyer Product Analysis.prpt" } ) {
      byte[] saved = DocumentWriter.write( DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, f ).toPath() ) ) );
      String all = new String( saved, java.nio.charset.StandardCharsets.ISO_8859_1 );
      assertFalse( all.contains( "org.pentaho.reporting.platform" ), f + ": no platform class in the saved file" );
      assertNotNull( DocumentIO.parse( saved ) );
    }
  }
}
