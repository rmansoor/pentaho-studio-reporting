/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;
import com.crosswalkdata.studio.reporting.designer.DocumentIO;
import com.crosswalkdata.studio.reporting.designer.DocumentReader;
import com.crosswalkdata.studio.reporting.designer.SubReports;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Golden files for the designer layout: for every report in the repository, where the design-mode layout puts each
 * band and element ({@link DesignLayout#layout}), and each banded sub-report laid out on its own
 * ({@link DesignLayout#layoutOf}). Keys are the designer document's ids (r, r.0, r.0.3, r.2.s0 ...); values are
 * points. A box may move by at most {@link #TOLERANCE} points; no box may appear or disappear.
 * <p>
 * The goldens are in src/test/resources/designer-layout-goldens. To record them again (on the CI runner, whose fonts
 * the goldens are made with): run with -Ddesigner.goldens.record=true, or delete the folder. The test then writes them to
 * target/designer-layout-goldens and fails, so the CI job's "designer-layout-goldens" artifact holds them to commit.
 */
class DesignerLayoutGoldenTest {
  static final double TOLERANCE = 0.01;
  static final File GOLDENS = new File( "src/test/resources/designer-layout-goldens" );
  static final File RECORDED = new File( "target/designer-layout-goldens" );
  /** Folders with reports, relative to the backend module, and the prefix their golden names get. */
  static final String[][] ROOTS = {
    { "src/test/resources/prd-corpus", "prd-corpus" },
    { "src/test/resources/crosstabs", "crosstabs" },
    { "src/main/resources/com/crosswalkdata/studio/reporting/designer/templates", "templates" },
    { "../samples", "samples" },
    { "../docs/examples", "docs-examples" },
  };
  static final ObjectMapper JSON = new ObjectMapper()
    .enable( SerializationFeature.INDENT_OUTPUT )
    .enable( SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** Every report, by golden name (sorted), with its file. */
  static Map<String, File> reports() throws IOException {
    Map<String, File> out = new TreeMap<>();
    for ( String[] root : ROOTS ) {
      Path base = new File( root[ 0 ] ).toPath();
      if ( !Files.isDirectory( base ) ) {
        continue;
      }
      try ( Stream<Path> s = Files.walk( base ) ) {
        s.filter( p -> p.toString().endsWith( ".prpt" ) ).forEach( p -> {
          String rel = root[ 1 ] + "/" + base.relativize( p ).toString().replace( File.separatorChar, '/' );
          out.put( rel.replaceAll( "[^A-Za-z0-9._-]+", "_" ) + ".json", p.toFile() );
        } );
      }
    }
    return out;
  }

  /** The layout of one report and of each of its banded sub-reports, or the error it gives. */
  static ObjectNode capture( File prpt ) {
    ObjectNode out = JsonNodeFactory.instance.objectNode();
    try {
      MasterReport report = DocumentIO.parse( Files.readAllBytes( prpt.toPath() ) );
      out.set( "layout", boxes( DesignLayout.layout( report ) ) );
      ObjectNode subs = out.putObject( "subreports" );
      List<String> ids = new ArrayList<>();
      subreportIds( DocumentReader.read( report, Locale.US ).path( "report" ), ids );
      for ( String id : ids ) {
        SubReport sub = SubReports.find( report, id, null );
        if ( sub == null ) {
          continue;
        }
        try {
          subs.set( id, boxes( DesignLayout.layoutOf( SubReports.asReport( sub, report ), sub, id, null ) ) );
        } catch ( Exception e ) {
          subs.putObject( id ).put( "error", e.getClass().getName() );
        }
      }
    } catch ( Exception e ) {
      out.removeAll();
      out.put( "error", e.getClass().getName() );
    }
    return out;
  }

  static void subreportIds( JsonNode n, List<String> out ) {
    for ( JsonNode s : n.path( "subreports" ) ) {
      out.add( s.path( "id" ).asText() );
      subreportIds( s, out );
    }
    for ( JsonNode c : n.path( "children" ) ) {
      subreportIds( c, out );
    }
  }

  /** Only the boxes: bands and elements, numbers rounded to 0.0001 pt (no timing, no style rules). */
  static ObjectNode boxes( ObjectNode layout ) {
    ObjectNode out = JsonNodeFactory.instance.objectNode();
    for ( String part : new String[] { "bands", "elements" } ) {
      ObjectNode to = out.putObject( part );
      JsonNode from = layout.path( part );
      for ( Iterator<String> it = from.fieldNames(); it.hasNext(); ) {
        String id = it.next();
        ObjectNode box = to.putObject( id );
        from.get( id ).fields().forEachRemaining( f -> {
          if ( f.getValue().isNumber() ) {
            box.put( f.getKey(), Math.round( f.getValue().asDouble() * 10000.0 ) / 10000.0 );
          } else {
            box.set( f.getKey(), f.getValue() );
          }
        } );
      }
    }
    return out;
  }

  @Test
  void theLayoutMatchesTheGoldens() throws Exception {
    Map<String, File> reports = reports();
    assertTrue( reports.size() >= 40, "reports found: " + reports.size() );
    boolean record = Boolean.getBoolean( "designer.goldens.record" ) || !GOLDENS.isDirectory();
    if ( record ) {
      RECORDED.mkdirs();
      for ( Map.Entry<String, File> r : reports.entrySet() ) {
        JSON.writeValue( new File( RECORDED, r.getKey() ), JSON.readTree( JSON.writeValueAsString( capture( r.getValue() ) ) ) );
      }
      fail( "Recorded " + reports.size() + " goldens in " + RECORDED + "; copy them to " + GOLDENS + " and commit them" );
    }
    List<String> problems = new ArrayList<>();
    TreeSet<String> goldenNames = new TreeSet<>( List.of( GOLDENS.list( ( d, n ) -> n.endsWith( ".json" ) ) ) );
    for ( String name : goldenNames ) {
      if ( !reports.containsKey( name ) ) {
        problems.add( name + ": golden without a report" );
      }
    }
    for ( Map.Entry<String, File> r : reports.entrySet() ) {
      File golden = new File( GOLDENS, r.getKey() );
      if ( !golden.isFile() ) {
        problems.add( r.getKey() + ": no golden" );
        continue;
      }
      compare( r.getKey(), JSON.readTree( golden ), JSON.readTree( JSON.writeValueAsString( capture( r.getValue() ) ) ), problems );
    }
    if ( !problems.isEmpty() ) {
      fail( problems.size() + " differences from the goldens:\n" + String.join( "\n", problems.subList( 0, Math.min( 200, problems.size() ) ) ) );
    }
  }

  /** Same keys at every level; numbers within the tolerance; everything else equal. */
  static void compare( String where, JsonNode expected, JsonNode actual, List<String> problems ) {
    if ( expected.isNumber() && actual.isNumber() ) {
      if ( Math.abs( expected.asDouble() - actual.asDouble() ) > TOLERANCE ) {
        problems.add( where + ": " + expected.asDouble() + " -> " + actual.asDouble() );
      }
      return;
    }
    if ( expected.isObject() && actual.isObject() ) {
      TreeSet<String> keys = new TreeSet<>();
      expected.fieldNames().forEachRemaining( keys::add );
      actual.fieldNames().forEachRemaining( keys::add );
      for ( String k : keys ) {
        if ( !expected.has( k ) ) {
          problems.add( where + "/" + k + ": new" );
        } else if ( !actual.has( k ) ) {
          problems.add( where + "/" + k + ": gone" );
        } else {
          compare( where + "/" + k, expected.get( k ), actual.get( k ), problems );
        }
      }
      return;
    }
    if ( !expected.equals( actual ) ) {
      problems.add( where + ": " + expected + " -> " + actual );
    }
  }
}
