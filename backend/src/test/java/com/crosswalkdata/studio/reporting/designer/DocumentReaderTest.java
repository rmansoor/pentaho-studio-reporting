/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** RD-0.1 (CWBA-223): every Report Designer sample and template reads into the designer's JSON document. */
class DocumentReaderTest {
  static final File CORPUS = new File( "src/test/resources/prd-corpus" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static List<File> corpus() throws Exception {
    try ( Stream<java.nio.file.Path> s = Files.walk( CORPUS.toPath() ) ) {
      return s.map( java.nio.file.Path::toFile ).filter( f -> f.getName().endsWith( ".prpt" ) ).sorted().toList();
    }
  }

  static ObjectNode read( String relative ) throws Exception {
    return DocumentReader.read( DocumentIO.parse( Files.readAllBytes( new File( CORPUS, relative ).toPath() ) ), Locale.US );
  }

  static void walk( JsonNode n, Consumer<JsonNode> f ) {
    f.accept( n );
    n.path( "children" ).forEach( c -> walk( c, f ) );
    n.path( "subreports" ).forEach( c -> walk( c, f ) );
  }

  @Test
  void readsTheWholeCorpus() throws Exception {
    List<File> files = corpus();
    assertEquals( 40, files.size(), "36 samples and 4 templates" );
    Map<String, String> failures = new TreeMap<>();
    int elements = 0;
    for ( File f : files ) {
      try {
        ObjectNode doc = DocumentReader.read( DocumentIO.parse( Files.readAllBytes( f.toPath() ) ), Locale.US );
        assertEquals( DocumentReader.VERSION, doc.get( "version" ).asInt() );
        assertEquals( "master-report", doc.at( "/report/type" ).asText(), f.getName() );
        assertTrue( doc.at( "/report/children" ).size() > 0, f.getName() );
        assertTrue( doc.get( "bundle" ).size() > 0, f.getName() );
        int[] n = { 0 };
        walk( doc.get( "report" ), e -> {
          n[ 0 ]++;
          assertTrue( e.hasNonNull( "id" ) && e.hasNonNull( "type" ), f.getName() );
        } );
        elements += n[ 0 ];
      } catch ( Throwable t ) {
        failures.put( f.getName(), String.valueOf( t ) );
      }
    }
    // Every file reads. Order Status (a Metadata data source, whose parser module needs the Kettle module) reads since
    // the tests have the PDI engine (RD-13.1); before, only inside the server (CWBA-230).
    assertEquals( Map.of(), failures );
    assertEquals( 1398, elements, "elements in the 40 files" );
  }

  /** Values no converter knows are kept opaque (and written back untouched, RD-0.2); list them so growth shows. */
  @Test
  void opaqueValuesAreRareAndKnown() throws Exception {
    Map<String, Integer> byClass = new TreeMap<>();
    int total = 0;
    for ( File f : corpus() ) {
      if ( f.getName().equals( "Order Status.prpt" ) ) continue;
      ObjectNode doc = DocumentReader.read( DocumentIO.parse( Files.readAllBytes( f.toPath() ) ), Locale.US );
      total += doc.get( "opaqueValues" ).asInt();
      collectOpaque( doc, byClass );
    }
    System.out.println( "opaque values in the corpus: " + total + " " + byClass );
    assertEquals( total, byClass.values().stream().mapToInt( Integer::intValue ).sum() );
    // today: 8 chart legend positions (RectangleEdge), 8 report-wizard processors, 1 stylesheet object
    assertTrue( total <= 17, "opaque values grew: " + byClass );
  }

  static void collectOpaque( JsonNode n, Map<String, Integer> out ) {
    if ( n.isObject() && n.has( DocumentReader.OPAQUE ) ) out.merge( n.get( DocumentReader.OPAQUE ).asText(), 1, Integer::sum );
    n.forEach( c -> collectOpaque( c, out ) );
  }

  @Test
  void ids_are_tree_positions_and_stable() throws Exception {
    ObjectNode a = read( "Production Reports/Invoice Statements.prpt" );
    ObjectNode b = read( "Production Reports/Invoice Statements.prpt" );
    assertEquals( a, b, "reading the same file twice gives the same document" );
    assertEquals( "r", a.at( "/report/id" ).asText() );
    assertEquals( "r.0", a.at( "/report/children/0/id" ).asText() );
  }

  @Test
  void keepsStylesExpressionsGroupsAndSubreports() throws Exception {
    ObjectNode income = read( "Financial Reports/Income Statement.prpt" );
    int[] styleExpr = { 0 };
    walk( income.get( "report" ), e -> styleExpr[ 0 ] += e.path( "styleExpressions" ).size() );
    assertEquals( 22, styleExpr[ 0 ], "Income Statement's style expressions" );

    ObjectNode invoices = read( "Production Reports/Invoice Statements.prpt" );
    List<String> groups = new ArrayList<>();
    List<String> fontsizes = new ArrayList<>();
    walk( invoices.get( "report" ), e -> {
      if ( "relational-group".equals( e.path( "type" ).asText() ) ) groups.add( e.path( "fields" ).toString() );
      if ( e.at( "/styles/font-size" ).isTextual() ) fontsizes.add( e.at( "/styles/font-size" ).asText() );
    } );
    assertFalse( groups.isEmpty() );
    assertFalse( fontsizes.isEmpty(), "own styles are present as engine strings" );
    assertTrue( invoices.at( "/report/expressions" ).size() >= 5, "Invoice Statements' functions" );
    assertTrue( invoices.at( "/report/dataSources/0/queries" ).size() > 0 );

    ObjectNode sales = read( "Operational Reports/Sales Summary.prpt" );
    int[] subs = { 0 };
    walk( sales.get( "report" ), e -> {
      if ( "sub-report".equals( e.path( "type" ).asText() ) ) {
        subs[ 0 ]++;
        assertTrue( e.has( "dataSources" ) && e.has( "inputMappings" ), "a sub-report carries its own data and mappings" );
      }
    } );
    assertEquals( 2, subs[ 0 ], "Sales Summary's two sub-reports" );
  }

  @Test
  void listParametersAndAttributes() throws Exception {
    ObjectNode product = read( "Operational Reports/Product Sales.prpt" );
    JsonNode params = product.get( "parameters" );
    assertTrue( params.size() > 0 );
    boolean list = false;
    for ( JsonNode p : params ) {
      list |= p.has( "query" ) && p.has( "keyColumn" );
      assertTrue( p.at( "/attributes" ).isObject() );
    }
    assertTrue( list, "list parameters carry their query and columns" );
  }

  @Test
  void refusesHugeFiles() {
    assertThrows( IllegalArgumentException.class, () -> DocumentIO.parse( new byte[ DocumentIO.MAX_BYTES + 1 ] ) );
  }
}
