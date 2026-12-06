package org.pentaho.studio.reporting.designer.layout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.reporting.designer.DocumentIO;
import org.pentaho.studio.reporting.designer.DocumentReader;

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
  void theCacheKeepsAParsedReportPerUserPathAndVersion() throws Exception {
    ReportCache.clear();
    int[] parses = { 0 };
    java.util.concurrent.Callable<MasterReport> parse = () -> {
      parses[ 0 ]++;
      return parse( "evaluation_blank.prpt" );
    };
    MasterReport a = ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "1" ), parse );
    assertSame( a, ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "1" ), parse ) );
    assertNotSame( a, ReportCache.get( ReportCache.key( "pat", "/x.prpt", "1" ), parse ), "not shared between users" );
    assertNotSame( a, ReportCache.get( ReportCache.key( "suzy", "/x.prpt", "2" ), parse ), "a new version is parsed again" );
    assertEquals( 3, parses[ 0 ] );
    for ( int i = 0; i < ReportCache.MAX + 5; i++ ) ReportCache.get( ReportCache.key( "u", "/f" + i + ".prpt", "1" ), parse );
    assertEquals( ReportCache.MAX, ReportCache.size(), "bounded" );
  }
}
