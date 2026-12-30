/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.states.crosstab.DimensionNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Whether the engine can put a crosstab's columns in order in reasonable time (CWBA-436). It links the columns of each
 * row in a chain, and an engine without the fix then follows every path back through the links each time it adds one.
 * Rows that have different columns (empty cells) make those paths double with nearly every column: 8 rows and 100
 * columns can take hours, and nothing stops it, neither the preview's clock nor closing the report.
 * <p>
 * This counts the paths the way the engine would walk them, without walking them.
 */
final class CrosstabPaths {
  /** The steps the engine may take: about a second. */
  static final double MAX_STEPS = 20_000_000;
  /** Whether this server's engine visits every path. */
  static volatile Boolean walksPaths;

  private CrosstabPaths() {
  }

  /** @param rows for each row of the crosstab, its columns in order, as numbers */
  static boolean feasible( List<int[]> rows ) {
    return !walksPaths() || steps( rows ) <= MAX_STEPS;
  }

  /** How many columns the engine looks at to put these rows' columns in order; it stops counting past the limit. */
  static double steps( List<int[]> rows ) {
    Map<Integer, Set<Integer>> parents = new HashMap<>();
    double steps = 0;
    for ( int[] row : rows ) {
      boolean linked = false;
      for ( int i = 0; i < row.length; i++ ) {
        parents.computeIfAbsent( row[ i ], c -> new HashSet<>() );
      }
      Map<Integer, Double> paths = new HashMap<>();
      for ( int i = 1; i < row.length; i++ ) {
        steps += paths( row[ i - 1 ], parents, paths );
        if ( steps > MAX_STEPS ) {
          return steps;
        }
        if ( parents.get( row[ i ] ).add( row[ i - 1 ] ) ) {
          linked = true;
          paths.clear();
        }
      }
      if ( linked ) {
        prune( parents );
      }
    }
    return steps;
  }

  /** The paths that end in a column: itself, and those of each column linked before it. */
  private static double paths( int column, Map<Integer, Set<Integer>> parents, Map<Integer, Double> known ) {
    for ( int c : before( column, parents, known.keySet() ) ) {
      double n = 1;
      for ( int p : parents.get( c ) ) {
        n += known.get( p );
      }
      known.put( c, n );
    }
    return known.get( column );
  }

  /** As the engine after each row: a column keeps only the links from the columns farthest from the first. */
  private static void prune( Map<Integer, Set<Integer>> parents ) {
    Map<Integer, Integer> depth = new HashMap<>();
    for ( int start : new ArrayList<>( parents.keySet() ) ) {
      for ( int c : before( start, parents, depth.keySet() ) ) {
        int deepest = -1;
        for ( int p : parents.get( c ) ) {
          deepest = Math.max( deepest, depth.get( p ) );
        }
        int most = deepest;
        parents.get( c ).removeIf( p -> depth.get( p ) < most );
        depth.put( c, deepest + 1 );
      }
    }
  }

  /** The columns a column depends on that aren't known yet, and itself, each after the ones before it (no recursion: chains are long). */
  private static List<Integer> before( int column, Map<Integer, Set<Integer>> parents, Set<Integer> known ) {
    List<Integer> out = new ArrayList<>();
    if ( known.contains( column ) ) {
      return out;
    }
    Set<Integer> seen = new HashSet<>();
    Set<Integer> ready = new HashSet<>();
    ArrayList<Integer> open = new ArrayList<>( List.of( column ) );
    while ( !open.isEmpty() ) {
      int c = open.get( open.size() - 1 );
      if ( ready.contains( c ) ) {
        open.remove( open.size() - 1 );
      } else if ( seen.add( c ) ) {
        for ( int p : parents.get( c ) ) {
          if ( !known.contains( p ) && !ready.contains( p ) ) {
            if ( seen.contains( p ) ) {
              throw new DocumentApplier.Refused( "The rows of a crosstab have its columns in different orders; sort the query by its column fields" );
            }
            open.add( p );
          }
        }
      } else {
        ready.add( c );
        out.add( c );
        open.remove( open.size() - 1 );
      }
    }
    return out;
  }

  /** Tried once, on a net of columns with 65,536 paths: how often the engine looks at one tells which engine it is. */
  static boolean walksPaths() {
    Boolean w = walksPaths;
    if ( w == null ) {
      int[] looks = new int[ 1 ];
      DimensionNode a = null;
      DimensionNode b = null;
      for ( int level = 0; level < 16; level++ ) {
        DimensionNode c = new DimensionNode( new Object[] { new Counted( 2 * level, looks ) }, level );
        DimensionNode d = new DimensionNode( new Object[] { new Counted( 2 * level + 1, looks ) }, level );
        if ( a != null ) {
          c.addParent( a );
          c.addParent( b );
          d.addParent( a );
          d.addParent( b );
        }
        a = c;
        b = d;
      }
      walksPaths = w = looks[ 0 ] > 20_000;
    }
    return w;
  }

  /** A column value that counts how often it is compared. */
  private static final class Counted {
    private final int id;
    private final int[] looks;

    Counted( int id, int[] looks ) {
      this.id = id;
      this.looks = looks;
    }

    @Override
    public boolean equals( Object o ) {
      looks[ 0 ]++;
      return o instanceof Counted && ( (Counted) o ).id == id;
    }

    @Override
    public int hashCode() {
      return id;
    }
  }
}
