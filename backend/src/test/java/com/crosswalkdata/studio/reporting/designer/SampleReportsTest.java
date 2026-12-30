/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-379: the example reports in {@code samples/}, made in the web designer, open the way the desktop Report Designer
 * opens a file: a default {@link ResourceManager} reading the {@code .prpt} by its file name, and save again with the
 * engine's own bundle writer. No database is needed: the reports are read, not run.
 */
class SampleReportsTest {
  static final File SAMPLES = new File( "../samples" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static List<File> samples() throws Exception {
    try ( Stream<java.nio.file.Path> s = Files.walk( SAMPLES.toPath() ) ) {
      return s.map( java.nio.file.Path::toFile ).filter( f -> f.getName().endsWith( ".prpt" ) ).sorted().toList();
    }
  }

  @org.junit.jupiter.api.Test
  void theSevenSamplesAreThere() throws Exception {
    assertEquals( List.of(
        "Chart Gallery.prpt", "Customer Health.prpt", "MRR Review.prpt", "Support Tickets.prpt",
        "Encounter Summary.prpt", "Lab Results Review.prpt", "Patient Sheet.prpt" ),
      samples().stream().map( File::getName ).toList() );
  }

  static MasterReport openLikeTheDesktop( File f ) throws Exception {
    ResourceManager rm = new ResourceManager();
    rm.registerDefaults();
    return (MasterReport) rm.createDirectly( f, MasterReport.class ).getResource();
  }

  static void walk( Section s, Consumer<Element> each ) {
    each.accept( s );
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      if ( e instanceof Section sub ) {
        walk( sub, each );
      } else {
        each.accept( e );
      }
    }
  }

  static int count( MasterReport r ) {
    int[] n = { 0 };
    walk( r, e -> n[ 0 ]++ );
    return n[ 0 ];
  }

  /** The data sources of a report, inside the compound source the designer wraps them in. */
  static List<DataFactory> factories( DataFactory f ) {
    List<DataFactory> all = new ArrayList<>();
    if ( f instanceof CompoundDataFactory c ) {
      for ( int i = 0; i < c.size(); i++ ) {
        all.addAll( factories( c.getReference( i ) ) );
      }
    } else if ( f != null ) {
      all.add( f );
    }
    return all;
  }

  static List<String> queryNames( DataFactory f ) {
    List<String> names = new ArrayList<>( Arrays.asList( f.getQueryNames() ) );
    if ( f instanceof CompoundDataFactory c ) {
      for ( int i = 0; i < c.size(); i++ ) {
        names.addAll( queryNames( c.getReference( i ) ) );
      }
    }
    return names;
  }

  @ParameterizedTest( name = "{0}" )
  @MethodSource( "samples" )
  void opensAndSavesLikeTheDesktopDesigner( File f ) throws Exception {
    MasterReport r = openLikeTheDesktop( f );

    // Data: a Metadata (MQL) source on the dataset's own model, and the report's query is one of its queries.
    String domain = f.getParentFile().getName().equals( "Meridian Health" ) ? "healthcare.xmi" : "saas.xmi";
    List<String> sources = new ArrayList<>();
    for ( DataFactory d : factories( r.getDataFactory() ) ) {
      sources.add( d.getClass().getSimpleName().equals( "PmdDataFactory" )
        ? "Metadata " + d.getClass().getMethod( "getDomainId" ).invoke( d ) : d.getClass().getSimpleName() );
    }
    assertTrue( sources.contains( "Metadata " + domain ), "a Metadata source on " + domain + " among " + sources );
    assertTrue( queryNames( r.getDataFactory() ).contains( r.getQuery() ),
      "query '" + r.getQuery() + "' among " + queryNames( r.getDataFactory() ) );

    // Every element has a type the engine knows, and none the desktop designer marks as deprecated.
    List<String> problems = new ArrayList<>();
    walk( r, e -> {
      if ( e.getElementType() == null || e.getElementType().getMetaData() == null ) {
        problems.add( "no type: " + e.getName() );
      } else if ( e.getElementType().getMetaData().isDeprecated() ) {
        problems.add( "deprecated type " + e.getElementTypeName() + ": " + e.getName() );
      }
    } );
    // Every function has the metadata the desktop designer needs to list and edit it.
    for ( Expression x : r.getExpressions().getExpressions() ) {
      if ( !ExpressionRegistry.getInstance().isExpressionRegistered( x.getClass().getName() ) ) {
        problems.add( "unknown function " + x.getClass().getName() + ": " + x.getName() );
      }
    }
    assertEquals( List.of(), problems );

    // Saving the way the desktop designer saves, and opening the result, keeps every element.
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( r, out );
    MasterReport back = (MasterReport) new ResourceManager().createDirectly( out.toByteArray(), MasterReport.class )
      .getResource();
    assertEquals( count( r ), count( back ) );
    assertEquals( r.getExpressions().size(), back.getExpressions().size() );

    // And the web designer still opens it for editing, with no part read-only.
    JsonNode doc = DocumentReader.read( DocumentIO.parse( Files.readAllBytes( f.toPath() ) ), Locale.US );
    List<String> readOnly = new ArrayList<>();
    // (a data source always has the field, null when it can be edited)
    doc.findParents( "readOnly" ).stream()
      .filter( n -> !n.get( "readOnly" ).isNull() || n.path( "editable" ).isBoolean() && !n.get( "editable" ).asBoolean() )
      .forEach( n -> readOnly.add( n.path( "type" ).asText() + ": " + n.get( "readOnly" ) ) );
    assertEquals( List.of(), readOnly );
  }
}
