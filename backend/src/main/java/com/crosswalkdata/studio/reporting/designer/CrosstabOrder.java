/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.InvalidReportStateException;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.states.ReportStateKey;
import org.pentaho.reporting.engine.classic.core.states.crosstab.SortedMergeCrosstabSpecification;

import java.util.List;

/**
 * Whether the engine prints a crosstab's values under their own columns (CWBA-436). With empty cells, an engine without
 * the second fix can put the columns in an order that some rows don't have. It then fails without a reason, or prints
 * values under the next column without any error. The engine itself is asked for the order, with the keys of the data.
 */
final class CrosstabOrder {
  /** Whether this server's engine has the fault. */
  static volatile Boolean misplaces;

  private CrosstabOrder() {
  }

  /** Tried once, on the smallest crosstab known to go wrong. */
  static boolean misplaces() {
    Boolean m = misplaces;
    if ( m == null ) {
      misplaces = m = !fits( List.of( row( 4, 6 ), row( 3, 5, 6 ), row( 0, 1, 2, 4 ) ) );
    }
    return m;
  }

  private static List<List<Object>> row( Integer... columns ) {
    return java.util.Arrays.stream( columns ).map( c -> List.<Object>of( c ) ).toList();
  }

  /** @param rows for each row of one crosstab, the keys of its columns in the order of the data */
  static boolean fits( List<List<List<Object>>> rows ) {
    if ( rows.isEmpty() ) {
      return true;
    }
    String[] names = new String[ rows.get( 0 ).get( 0 ).size() ];
    java.util.Arrays.setAll( names, i -> "c" + i );
    SortedMergeCrosstabSpecification spec = new SortedMergeCrosstabSpecification( new ReportStateKey(), names, new String[ 0 ] );
    try {
      for ( List<List<Object>> row : rows ) {
        spec.startRow();
        for ( List<Object> column : row ) {
          spec.add( new StaticDataRow( names, column.toArray() ) );
        }
        spec.endRow();
      }
      spec.endCrosstab();
    } catch ( InvalidReportStateException e ) {
      return true; // the report fails with the engine's own reason
    }
    for ( List<List<Object>> row : rows ) {
      int at = 0;
      List<Object> last = null;
      for ( List<Object> column : row ) {
        if ( !column.equals( last ) ) {
          at = spec.indexOf( at, column.toArray() ) + 1;
          if ( at == 0 ) {
            return false;
          }
        }
        last = column;
      }
    }
    return true;
  }
}
