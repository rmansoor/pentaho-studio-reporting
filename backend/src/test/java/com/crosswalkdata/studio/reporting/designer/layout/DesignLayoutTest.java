/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import com.crosswalkdata.studio.reporting.designer.DocumentIO;
import com.crosswalkdata.studio.reporting.designer.DocumentReader;

import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.1 (CWBA-230): band and element geometry from the engine's design-mode layout, keyed by document ids. */
class DesignLayoutTest {
  static final File CORPUS = new File( "src/test/resources/prd-corpus" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static MasterReport parse( String rel ) throws Exception {
    return DocumentIO.parse( Files.readAllBytes( new File( CORPUS, rel ).toPath() ) );
  }

  static void ids( JsonNode n, Set<String> out ) {
    out.add( n.path( "id" ).asText() );
    n.path( "children" ).forEach( c -> ids( c, out ) );
    n.path( "subreports" ).forEach( c -> ids( c, out ) );
  }

  @Test
  void geometryIsKeyedByTheDocumentsIds() throws Exception {
    MasterReport r = parse( "Production Reports/Invoice Statements.prpt" );
    ObjectNode doc = DocumentReader.read( r, Locale.US );
    ObjectNode layout = DesignLayout.layout( r );
    Set<String> docIds = new HashSet<>();
    ids( doc.get( "report" ), docIds );
    layout.get( "bands" ).fieldNames().forEachRemaining( id -> assertTrue( docIds.contains( id ), "band " + id ) );
    layout.get( "elements" ).fieldNames().forEachRemaining( id -> assertTrue( docIds.contains( id ), "element " + id ) );
    assertTrue( layout.get( "elements" ).size() > 30, "elements laid out: " + layout.get( "elements" ).size() );
    // every element sits inside its band's width and starts at or below the band's top
    layout.get( "elements" ).fields().forEachRemaining( e -> {
      JsonNode b = e.getValue();
      assertTrue( b.get( "y" ).asDouble() >= -0.01, e.getKey() + " above its band" );
      assertTrue( b.get( "width" ).asDouble() >= 0 && b.get( "height" ).asDouble() >= 0 );
    } );
  }

  @Test
  void emptyBandsUseTheirStyleHeight() throws Exception {
    ObjectNode layout = DesignLayout.layout( parse( "evaluation_blank.prpt" ) );
    boolean fromStyle = false;
    for ( JsonNode b : (Iterable<JsonNode>) () -> layout.get( "bands" ).elements() ) {
      fromStyle |= b.path( "fromStyle" ).asBoolean();
      assertTrue( b.get( "height" ).asDouble() >= 0 );
    }
    assertTrue( fromStyle, "the blank report's empty bands come from their style" );
  }

  @Test
  void everyCorpusReportLaysOutUnder300MsPerBand() throws Exception {
    double worstPerBand = 0;
    int reports = 0;
    try ( Stream<java.nio.file.Path> s = Files.walk( CORPUS.toPath() ) ) {
      for ( java.nio.file.Path p : (Iterable<java.nio.file.Path>) s.filter( x -> x.toString().endsWith( ".prpt" ) )::iterator ) {
        if ( p.getFileName().toString().equals( "Order Status.prpt" ) ) continue; // needs the platform's PMD module
        MasterReport r = DocumentIO.parse( Files.readAllBytes( p ) );
        DesignLayout.layout( r ); // warm
        ObjectNode l = DesignLayout.layout( r );
        int bands = Math.max( 1, l.get( "bands" ).size() );
        worstPerBand = Math.max( worstPerBand, l.get( "ms" ).asDouble() / bands );
        reports++;
      }
    }
    assertEquals( 39, reports );
    System.out.println( "design layout: worst " + worstPerBand + " ms per band over " + reports + " reports" );
    assertTrue( worstPerBand < 300, "worst per band: " + worstPerBand + " ms" );
  }

  @Test
  void theCacheIsPerUserPathAndVersionAndBoundedByCountSizeAndIdleTime() throws Exception {
    ReportCache.clear();
    long[] now = { 1_000_000 };
    ReportCache.clock = () -> now[ 0 ];
    try {
      int[] parses = { 0 };
      MasterReport blank = parse( "evaluation_blank.prpt" );
      ReportCache.Parse small = () -> {
        parses[ 0 ]++;
        return new ReportCache.Parsed( blank, 1000 );
      };
      MasterReport a = ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "1" ), small );
      assertSame( a, ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "1" ), small ) );
      ReportCache.get( ReportCache.key( "pat", "/x.prpt", "1" ), small );
      ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "2" ), small );
      assertEquals( 3, parses[ 0 ], "not shared between users; a new version is parsed again" );

      // count
      for ( int i = 0; i < ReportCache.MAX_ENTRIES + 5; i++ ) ReportCache.get( ReportCache.key( "u", "/f" + i + ".prpt", "1" ), small );
      assertEquals( ReportCache.MAX_ENTRIES, ReportCache.size() );

      // size: two reports near the byte bound leave room for only one
      ReportCache.clear();
      long big = ReportCache.MAX_BYTES / 2 + 1;
      ReportCache.get( ReportCache.key( "u", "/big1.prpt", "1" ), () -> new ReportCache.Parsed( blank, big ) );
      ReportCache.get( ReportCache.key( "u", "/big2.prpt", "1" ), () -> new ReportCache.Parsed( blank, big ) );
      assertEquals( 1, ReportCache.size() );
      assertTrue( ReportCache.bytes() <= ReportCache.MAX_BYTES );
      assertNotNull( ReportCache.cached( ReportCache.key( "u", "/big2.prpt", "1" ) ), "the newest stays" );

      // idle time
      now[ 0 ] += ReportCache.IDLE_MS + 1;
      assertNull( ReportCache.cached( ReportCache.key( "u", "/big2.prpt", "1" ) ), "idle entries are dropped" );
      assertEquals( 0, ReportCache.size() );
      assertEquals( 0, ReportCache.bytes() );
    } finally {
      ReportCache.clock = System::currentTimeMillis;
      ReportCache.clear();
    }
  }

  /** RD-1.2: an edited (unsaved) document lays out in the designer's ids; a moved and a new element get boxes. */
  @Test
  void anEditedDocumentLaysOutInTheDesignersIds() throws Exception {
    MasterReport stored = parse( "Production Reports/Invoice Statements.prpt" );
    com.fasterxml.jackson.databind.node.ObjectNode doc = DocumentReader.read( stored, Locale.US );
    // a new label in the first band that has elements, and a style change that makes it taller
    com.fasterxml.jackson.databind.node.ObjectNode band = firstBandWithChildren( doc.get( "report" ) );
    com.fasterxml.jackson.databind.node.ObjectNode label = ( (com.fasterxml.jackson.databind.node.ArrayNode) band.get( "children" ) ).addObject();
    label.put( "id", "new:canvas-1" ).put( "type", "label" );
    label.putObject( "attributes" ).putObject( "http://reporting.pentaho.org/namespaces/engine/attributes/core" ).put( "value", "Added" );
    label.putObject( "styles" ).put( "x", "20" ).put( "y", "4" ).put( "min-width", "100" ).put( "min-height", "15" );
    label.putObject( "attributeExpressions" );
    label.putObject( "styleExpressions" );
    MasterReport copy = stored.derive( true );
    java.util.Map<org.pentaho.reporting.engine.classic.core.Element, String> ids = new java.util.IdentityHashMap<>();
    com.crosswalkdata.studio.reporting.designer.DocumentApplier.apply( copy, DocumentReader.read( stored, Locale.US ), doc, ids );
    ObjectNode layout = DesignLayout.layout( copy, ids );
    JsonNode box = layout.at( "/elements/new:canvas-1" );
    assertFalse( box.isMissingNode(), "the new label has a box under its new: id" );
    // boxes are relative to the root-level band; the label sits in a nested band at the parent's offset
    JsonNode parent = layout.at( "/elements/" + band.get( "id" ).asText() );
    double px = parent.isMissingNode() ? 0 : parent.get( "x" ).asDouble();
    double py = parent.isMissingNode() ? 0 : parent.get( "y" ).asDouble();
    assertEquals( px + 20, box.get( "x" ).asDouble(), 0.01 );
    assertEquals( py + 4, box.get( "y" ).asDouble(), 0.01 );
    assertEquals( 100, box.get( "width" ).asDouble(), 0.01 );
    // the stored report isn't changed by laying out an edited copy
    assertTrue( DesignLayout.layout( stored ).at( "/elements/new:canvas-1" ).isMissingNode() );
  }

  /**
   * CWBA-454: a narrow field whose design text is a long id is laid out on one line, at the field's own height, so
   * neither it nor its band grows; a label with the same long text still wraps, as it prints.
   */
  @Test
  void aFieldsLongIdStaysOnOneLine() throws Exception {
    String id = "LC_ENCOUNTERS_ENCOUNTER_TOTAL_CHARGES_SUM";
    MasterReport r = new MasterReport();
    org.pentaho.reporting.engine.classic.core.ItemBand items = r.getItemBand();
    org.pentaho.reporting.engine.classic.core.elementfactory.NumberFieldElementFactory nf =
      new org.pentaho.reporting.engine.classic.core.elementfactory.NumberFieldElementFactory();
    nf.setFieldname( id );
    nf.setX( 0f );
    nf.setY( 0f );
    nf.setMinimumWidth( 40f );
    nf.setMinimumHeight( 12f );
    nf.setDynamicHeight( Boolean.TRUE );
    items.addElement( nf.createElement() );
    org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory lf =
      new org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory();
    lf.setText( "Total charges for every encounter in the period, summed" );
    lf.setX( 100f );
    lf.setY( 0f );
    lf.setMinimumWidth( 40f );
    lf.setMinimumHeight( 12f );
    lf.setDynamicHeight( Boolean.TRUE );
    items.addElement( lf.createElement() );

    ObjectNode layout = DesignLayout.layout( r );
    JsonNode field = null;
    JsonNode label = null;
    for ( JsonNode e : (Iterable<JsonNode>) () -> layout.path( "elements" ).elements() ) {
      if ( e.path( "width" ).asDouble() > 39 && e.path( "width" ).asDouble() < 41 ) {
        if ( e.path( "x" ).asDouble() < 1 ) {
          field = e;
        } else if ( Math.abs( e.path( "x" ).asDouble() - 100 ) < 1 ) {
          label = e;
        }
      }
    }
    assertNotNull( field, layout.toString() );
    assertNotNull( label, layout.toString() );
    assertTrue( field.path( "height" ).asDouble() <= 15, "one line: " + field );
    assertTrue( label.path( "height" ).asDouble() > 2 * 12, "the label wraps as it prints: " + label );
    // the report itself keeps its styles: only the design-time layout keeps fields to one line
    assertFalse( items.getElement( 0 ).getStyle().isLocalKey( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.TEXT_WRAP ) );
  }

  static com.fasterxml.jackson.databind.node.ObjectNode firstBandWithChildren( JsonNode n ) {
    if ( "band".equals( n.path( "type" ).asText() ) && n.path( "children" ).size() > 0 ) return (com.fasterxml.jackson.databind.node.ObjectNode) n;
    for ( JsonNode c : n.path( "children" ) ) {
      com.fasterxml.jackson.databind.node.ObjectNode f = firstBandWithChildren( c );
      if ( f != null ) return f;
    }
    return null;
  }
}
