package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-436: an engine without the fix takes hours for a crosstab with empty cells and about 100 columns, and nothing
 * stops it. The tests take the engine as it is, and as one without the fix, whichever the build has.
 */
class SparseCrosstabTest {
  static final String XTAB = "{'rows': [{'field': 'LINE', 'totals': true}], 'columns': [{'field': 'YR', 'totals': true, 'kind': 'number'}, {'field': 'ORD', 'totals': true, 'kind': 'number'}],"
    + " 'measures': [{'field': 'V', 'aggregation': 'SUM', 'format': '0'}]}";

  @BeforeAll
  static void boot() throws Exception {
    CrosstabTest.boot();
  }

  @BeforeEach
  void author() {
    new ReportPreviewTest().author();
  }

  @AfterEach
  void engine() {
    CrosstabPaths.walksPaths = null;
  }

  /** Orders with some of 7 product lines each, over 3 years: the case this was found with. */
  static byte[] orders( int orders, int oneIn ) throws Exception {
    Random random = new Random( 1 );
    List<Object[]> rows = new ArrayList<>();
    for ( int o = 0; o < orders; o++ ) {
      for ( int l = 0; l < 7; l++ ) {
        if ( l == o % 7 || random.nextInt( oneIn ) == 0 ) {
          rows.add( new Object[] { "Line" + l, 2003 + o * 3 / orders, 10000 + o, 5 } );
        }
      }
    }
    return CrosstabTest.with( CrosstabTest.report( new String[] { "LINE", "YR", "ORD", "V" }, rows.toArray( new Object[ 0 ][] ) ), XTAB );
  }

  @Test
  void aPreviewOfManyEmptyCellsEnds() throws Exception {
    for ( int oneIn : new int[] { 2, 3 } ) {
      byte[] prpt = orders( 400, oneIn );
      ObjectNode out = assertTimeoutPreemptively( Duration.ofSeconds( 50 ), () -> ReportPreviewTest.render( prpt, null, 0 ) );
      assertTrue( out.get( "notes" ).toString().contains( "400 columns" ), out.get( "notes" ).toString() );
      List<String> table = CrosstabTest.rows( out );
      assertTrue( table.get( table.size() - 2 ).startsWith( "Line6|" ), table.get( table.size() - 2 ) );
    }
  }

  @Test
  void onAnEngineWithoutTheFixThePreviewShowsFewerColumns() throws Exception {
    CrosstabPaths.walksPaths = true;
    ObjectNode out = assertTimeoutPreemptively( Duration.ofSeconds( 50 ), () -> ReportPreviewTest.render( orders( 400, 2 ), null, 0 ) );
    String note = out.get( "notes" ).toString();
    int shown = Integer.parseInt( note.replaceAll( ".*shows the first (\\d+).*", "$1" ) );
    assertTrue( shown >= 30 && shown < PreviewCrosstabs.MAX_COLUMNS, note );
  }

  @Test
  void anExportIsRefusedRatherThanStarted() throws Exception {
    CrosstabPaths.walksPaths = true;
    byte[] prpt = orders( 200, 2 );
    String why = assertTimeoutPreemptively( Duration.ofSeconds( 50 ), () -> assertThrows( DocumentApplier.Refused.class, () -> CrosstabTest.export( prpt ) ).getMessage() );
    assertTrue( why.contains( "200 columns" ) && why.contains( "empty cells" ), why );
    // few columns, or no empty cells: as before
    assertTrue( CrosstabTest.export( orders( 30, 2 ) ).contains( "10029" ) );
    assertTrue( CrosstabTest.export( orders( 200, 1 ) ).contains( "10199" ) );
  }

  /** The count is what the engine's loop check does: every path back from each column that gets a new one after it. */
  @Test
  void theStepsAreThoseOfTheEngine() {
    Random random = new Random( 3 );
    for ( int n = 0; n < 60; n++ ) {
      List<int[]> rows = new ArrayList<>();
      int columns = 4 + random.nextInt( 14 );
      for ( int r = 0; r < 6; r++ ) {
        rows.add( java.util.stream.IntStream.range( 0, columns ).filter( c -> random.nextInt( 3 ) > 0 ).toArray() );
      }
      assertEquals( walked( rows ), CrosstabPaths.steps( rows ), () -> rows.stream().map( Arrays::toString ).toList().toString() );
    }
    int[] all = java.util.stream.IntStream.range( 0, 400 ).toArray();
    assertEquals( 399 * 400 / 2 * 3, CrosstabPaths.steps( List.of( all, all, all ) ), "no empty cells: one path" );
  }

  private static long walked( List<int[]> rows ) {
    Map<Integer, Set<Integer>> parents = new HashMap<>();
    long steps = 0;
    for ( int[] row : rows ) {
      for ( int i = 0; i < row.length; i++ ) {
        parents.computeIfAbsent( row[ i ], c -> new TreeSet<>() );
        if ( i > 0 ) {
          steps += walk( row[ i - 1 ], parents );
          parents.get( row[ i ] ).add( row[ i - 1 ] );
        }
      }
      Map<Integer, Integer> depth = new HashMap<>();
      parents.keySet().stream().sorted().forEach( c -> {
        int most = parents.get( c ).stream().mapToInt( depth::get ).max().orElse( -1 );
        parents.get( c ).removeIf( p -> depth.get( p ) < most );
        depth.put( c, most + 1 );
      } );
    }
    return steps;
  }

  private static long walk( int c, Map<Integer, Set<Integer>> parents ) {
    long n = 1;
    for ( int p : parents.get( c ) ) {
      n += walk( p, parents );
    }
    return n;
  }

  @Test
  void theEngineIsRecognised() {
    long t = System.nanoTime();
    boolean slow = CrosstabPaths.walksPaths();
    assertTrue( System.nanoTime() - t < 5_000_000_000L );
    if ( !slow ) {
      assertTrue( CrosstabPaths.feasible( List.of( new int[ 0 ] ) ) );
    }
    CrosstabPaths.walksPaths = false;
    List<int[]> sparse = new ArrayList<>();
    Random random = new Random( 5 );
    for ( int r = 0; r < 8; r++ ) {
      sparse.add( java.util.stream.IntStream.range( 0, 100 ).filter( c -> random.nextBoolean() ).toArray() );
    }
    assertTrue( CrosstabPaths.feasible( sparse ), "an engine with the fix takes it" );
    CrosstabPaths.walksPaths = true;
    assertFalse( CrosstabPaths.feasible( sparse ) );
  }
}
