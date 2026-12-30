/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SimplePageDefinition;

import java.awt.print.PageFormat;
import java.awt.print.Paper;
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
    CrosstabOrder.misplaces = null;
  }

  /** A crosstab with a value where a row has a column; the value says where it belongs. */
  static byte[] placed( int[][] rows, String definition ) throws Exception {
    List<Object[]> data = new ArrayList<>();
    for ( int r = 0; r < rows.length; r++ ) {
      for ( int c : rows[ r ] ) {
        data.add( new Object[] { "A", "R" + r, "C" + c, c * 100 + r + 1 } );
      }
    }
    MasterReport report = CrosstabTest.report( new String[] { "G", "R", "C", "V" }, data.toArray( new Object[ 0 ][] ) );
    // Wide paper. In a crosstab wider than the page the engine writes ".." for the texts of the column at the page's edge
    // (CWBA-473); whether one of these gets that wide depends on the machine's fonts.
    PageFormat page = report.getPageDefinition().getPageFormat( 0 );
    Paper paper = new Paper();
    paper.setSize( 3000, 792 );
    paper.setImageableArea( 72, 72, 2856, 648 );
    page.setPaper( paper );
    page.setOrientation( PageFormat.PORTRAIT );
    report.setPageDefinition( new SimplePageDefinition( page ) );
    return CrosstabTest.with( report, definition );
  }

  static final String PLACED = "{'rows': [{'field': 'R'}], 'columns': [{'field': 'C'}], 'measures': [{'field': 'V', 'aggregation': 'SUM', 'format': '0'}]}";

  /** On an engine that puts R0's value for C6 under another column, or fails, the reason is given; on others it is right. */
  @Test
  void valuesAreUnderTheirOwnColumnOrRefused() throws Exception {
    int[][][] wrong = { { { 4, 6 }, { 3, 5, 6 }, { 0, 1, 2, 4 } }, { { 4, 6 }, { 3, 5, 6 }, { 0, 1, 2, 4 }, { 4, 7, 8 } } };
    for ( int[][] rows : wrong ) {
      for ( String definition : new String[] { PLACED, PLACED.replace( "'measures'", "'others': ['G'], 'measures'" ) } ) {
        byte[] prpt = placed( rows, definition );
        if ( CrosstabOrder.misplaces() ) {
          for ( org.junit.jupiter.api.function.Executable run : List.<org.junit.jupiter.api.function.Executable>of( () -> CrosstabTest.export( prpt ), () -> ReportPreviewTest.render( prpt, null, 0 ) ) ) {
            String why = assertThrows( DocumentApplier.Refused.class, run ).getMessage();
            assertTrue( why.contains( "wrong column" ) && why.contains( "every combination" ), why );
          }
        } else {
          right( CrosstabTest.export( prpt ), rows );
        }
      }
    }
    // the way around it, and empty cells that go well
    for ( int[][] rows : new int[][][] { { { 4, 6 }, { 3, 5, 6 }, { 0, 1, 2, 4 }, { 0, 1, 2, 3, 4, 5, 6 } }, { { 0, 2 }, { 1, 2 }, { 0, 3 } } } ) {
      right( CrosstabTest.export( placed( rows, PLACED ) ), rows );
    }
  }

  /** Whatever the engine: what isn't refused is right, and what is refused would have been wrong or failed. */
  @Test
  void exactlyTheWrongOnesAreRefused() throws Exception {
    boolean misplaces = CrosstabOrder.misplaces();
    Random random = new Random( 11 );
    int refused = 0;
    for ( int n = 0; n < 60; n++ ) {
      int columns = 6 + random.nextInt( 15 );
      int[][] rows = new int[ 3 + random.nextInt( 6 ) ][];
      for ( int r = 0; r < rows.length; r++ ) {
        int always = random.nextInt( columns );
        rows[ r ] = java.util.stream.IntStream.range( 0, columns ).filter( c -> c == always || random.nextInt( 3 ) == 0 ).toArray();
      }
      byte[] prpt = placed( rows, PLACED );
      String csv = null;
      CrosstabOrder.misplaces = misplaces;
      try {
        csv = CrosstabTest.export( prpt );
      } catch ( DocumentApplier.Refused e ) {
        assertTrue( e.getMessage().contains( "wrong column" ), e.getMessage() );
      }
      if ( csv != null ) {
        right( csv, rows );
      } else {
        refused++;
        CrosstabOrder.misplaces = false;
        assertThrows( Throwable.class, () -> right( CrosstabTest.export( prpt ), rows ), () -> "refused without need: " + Arrays.deepToString( rows ) );
      }
    }
    assertEquals( misplaces, refused > 0 );
  }

  /** Each value in the CSV is under the column it was made for. */
  private static void right( String csv, int[][] rows ) {
    String[] columns = null;
    int values = 0;
    for ( String line : csv.split( "\r?\n" ) ) {
      // a value too wide for its cell wraps, "20 2" for 202: which ones depends on the machine's fonts
      String[] cells = line.replaceAll( "[\" ]", "" ).split( ",", -1 );
      if ( Arrays.stream( cells ).filter( c -> c.matches( "C\\d+" ) ).count() > 1 ) {
        columns = cells;
      }
      for ( int i = 0; i < cells.length; i++ ) {
        if ( cells[ i ].matches( "[1-9]\\d*" ) ) {
          assertEquals( "C" + Integer.parseInt( cells[ i ] ) / 100, columns[ i ], csv );
          values++;
        }
      }
    }
    assertEquals( Arrays.stream( rows ).mapToInt( x -> x.length ).sum(), values, csv );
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
      ObjectNode out;
      try {
        out = assertTimeoutPreemptively( Duration.ofSeconds( 50 ), () -> ReportPreviewTest.render( prpt, null, 0 ) );
      } catch ( DocumentApplier.Refused refused ) {
        assertTrue( CrosstabOrder.misplaces() && refused.getMessage().contains( "wrong column" ), refused.getMessage() );
        continue;
      }
      assertTrue( out.get( "notes" ).toString().contains( "400 columns" ), out.get( "notes" ).toString() );
      List<String> table = CrosstabTest.rows( out );
      assertTrue( table.get( table.size() - 2 ).startsWith( "Line6|" ), table.get( table.size() - 2 ) );
    }
  }

  @Test
  void onAnEngineWithoutTheFixThePreviewShowsFewerColumns() throws Exception {
    CrosstabPaths.walksPaths = true;
    CrosstabOrder.misplaces = false;
    ObjectNode out = assertTimeoutPreemptively( Duration.ofSeconds( 50 ), () -> ReportPreviewTest.render( orders( 400, 2 ), null, 0 ) );
    String note = out.get( "notes" ).toString();
    int shown = Integer.parseInt( note.replaceAll( ".*shows the first (\\d+).*", "$1" ) );
    assertTrue( shown >= 30 && shown < PreviewCrosstabs.MAX_COLUMNS, note );
  }

  @Test
  void anExportIsRefusedRatherThanStarted() throws Exception {
    CrosstabPaths.walksPaths = true;
    CrosstabOrder.misplaces = false;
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
