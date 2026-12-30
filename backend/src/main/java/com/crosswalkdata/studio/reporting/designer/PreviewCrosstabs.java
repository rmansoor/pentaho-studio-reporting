/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.CrosstabCell;
import org.pentaho.reporting.engine.classic.core.CrosstabCellBody;
import org.pentaho.reporting.engine.classic.core.CrosstabColumnGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabOtherGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabRowGroup;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactoryContext;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.MetaTableModel;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData;
import org.pentaho.reporting.engine.classic.core.sorting.IndexedMetaTableModel;
import org.pentaho.reporting.engine.classic.core.sorting.MetaNormalizedTableModel;
import org.pentaho.reporting.engine.classic.core.sorting.SortConstraint;
import org.pentaho.reporting.engine.classic.core.sorting.TableSorter;
import org.pentaho.reporting.engine.classic.core.util.CloseableTableModel;

import javax.swing.table.TableModel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The width of the crosstabs in a preview (RD-9.1, CWBA-266). A crosstab has a column for each value of its column
 * fields, so a field with thousands of them (an order number) makes a page that neither the engine nor the browser can
 * lay out. A preview keeps the rows of the first {@value #MAX_COLUMNS} columns and says so in a note; a report that
 * runs has them all. The limit works on the crosstab's query result, for every crosstab in the report, also one made in
 * Report Designer.
 * <p>
 * With many empty cells, fewer columns may be shown, and an export refused, on a server whose engine can't put such
 * columns in order ({@link CrosstabPaths}). A crosstab that the server's engine would print with values under the wrong
 * column is refused in both ({@link CrosstabOrder}).
 */
final class PreviewCrosstabs {
  /** The most columns of values: values of the column fields, times the measures in a cell. */
  static final int MAX_COLUMNS = 100;

  /** For each crosstab that was cut: its columns, and those shown. */
  private final Map<String, int[]> wide = new LinkedHashMap<>();
  /** Every column has to be there (an export), so one that can't be laid out is refused. */
  private final boolean whole;
  private DocumentApplier.Refused refusal;

  PreviewCrosstabs( boolean whole ) {
    this.whole = whole;
  }

  /** After a run failed: the reason, when it is a crosstab's. */
  void check() {
    if ( refusal != null ) {
      throw refusal;
    }
  }

  List<String> notes() {
    List<String> out = new ArrayList<>();
    wide.forEach( ( what, n ) -> out.add( String.format( Locale.US, "%s has %,d columns in the preview's data; the preview shows the first %d. "
      + "Filter the query, or choose a column field with fewer values", what, n[ 0 ], n[ 1 ] ) ) );
    return out;
  }

  /**
   * Gives a crosstab data sources of its own that leave out the rows beyond the limit.
   *
   * @param usable the data sources it uses, already checked: its own, or those of the report around it
   */
  void limit( AbstractReportDefinition report, CompoundDataFactory usable ) {
    List<String> columns = new ArrayList<>();
    List<String> across = new ArrayList<>();
    int measures = 1;
    int others = 0; // each of their values makes a crosstab of its own
    for ( Group g = report.getRootGroup(); g != null; g = g.getBody().getGroup() ) {
      if ( g instanceof CrosstabColumnGroup && ( (CrosstabColumnGroup) g ).getField() != null ) {
        columns.add( ( (CrosstabColumnGroup) g ).getField() );
      } else if ( g instanceof CrosstabRowGroup && ( (CrosstabRowGroup) g ).getField() != null ) {
        across.add( ( (CrosstabRowGroup) g ).getField() );
      } else if ( g instanceof CrosstabOtherGroup && ( (CrosstabOtherGroup) g ).getField() != null ) {
        across.add( ( (CrosstabOtherGroup) g ).getField() );
        others++;
      }
      if ( g.getBody() instanceof CrosstabCellBody ) {
        CrosstabCell cell = ( (CrosstabCellBody) g.getBody() ).findElement( null, null );
        measures = cell == null ? 1 : Math.max( 1, cell.getElementCount() );
        break;
      }
    }
    if ( columns.isEmpty() || usable == null ) {
      return;
    }
    boolean computed = report.getAttributeExpression( AttributeNames.Internal.NAMESPACE, AttributeNames.Internal.QUERY ) != null;
    String name = report.getName() == null || report.getName().isBlank() || report.getName().startsWith( "anonymous" ) ? "A crosstab" : "The crosstab " + report.getName();
    CompoundDataFactory own = new CompoundDataFactory();
    // each source on its own: the engine takes a compound one apart
    for ( DataFactory d : DesignerFields.flatten( usable ) ) {
      own.add( new Narrow( d.derive(), computed ? null : report.getQuery(), columns, across, others, measures, !Boolean.FALSE.equals( report.getAutoSort() ), name, this ) );
    }
    report.setDataFactory( own );
  }

  private TableModel narrow( TableModel data, List<String> columns, List<String> across, int others, int measures, boolean sorted, String name ) {
    int[] index = index( data, columns );
    if ( index == null ) {
      return data; // not columns of the query: the crosstab shows no values for them
    }
    MetaTableModel rows = new MetaNormalizedTableModel( data );
    List<String> fields = new ArrayList<>( across );
    fields.addAll( columns );
    // the columns in the order they are first met, and which of them each row of the crosstab has
    Map<List<Object>, Integer> all = new LinkedHashMap<>();
    for ( int r : TableSorter.sort( rows, order( sorted, columns ) ) ) {
      all.putIfAbsent( key( data, r, index ), all.size() );
    }
    int[] rowIndex = index( data, across );
    Map<List<Object>, Set<Integer>> chains = new LinkedHashMap<>();
    for ( int r : TableSorter.sort( rows, order( sorted, fields ) ) ) {
      chains.computeIfAbsent( rowIndex == null ? List.of() : key( data, r, rowIndex ), k -> new LinkedHashSet<>() ).add( all.get( key( data, r, index ) ) );
    }
    int most = whole ? all.size() : Math.min( all.size(), Math.max( 1, MAX_COLUMNS / measures ) );
    while ( most > 1 && !CrosstabPaths.feasible( chains( chains, most ) ) ) {
      if ( whole ) {
        throw new DocumentApplier.Refused( String.format( Locale.US, "%s has %,d columns and many empty cells, more than this server's reporting engine can put in order. "
          + "Filter the query, or choose a column field with fewer values", name, all.size() * measures ) );
      }
      most = most * 3 / 4;
    }
    if ( CrosstabOrder.misplaces() ) {
      // also beyond the columns shown, as the finished report has them all
      int checked = CrosstabPaths.feasible( chains( chains, all.size() ) ) ? all.size() : most;
      for ( List<List<List<Object>>> crosstab : crosstabs( data, TableSorter.sort( rows, order( sorted, fields ) ), index, rowIndex, others, all, checked ) ) {
        if ( !CrosstabOrder.fits( crosstab ) ) {
          throw new DocumentApplier.Refused( name + " has empty cells that this server's reporting engine would print with values under the wrong column. "
            + "Make the query return a row for every combination of its row and column fields, or have the engine updated (CWBA-436)" );
        }
      }
    }
    if ( most == all.size() ) {
      return data;
    }
    int[] keep = new int[ data.getRowCount() ];
    int n = 0;
    for ( int r = 0; r < keep.length; r++ ) {
      if ( all.get( key( data, r, index ) ) < most ) {
        keep[ n++ ] = r;
      }
    }
    wide.put( name, new int[] { all.size() * measures, most * measures } );
    return new Rows( rows, data, Arrays.copyOf( keep, n ) );
  }

  /** Each row's columns among the first {@code most}. */
  private static List<int[]> chains( Map<List<Object>, Set<Integer>> rows, int most ) {
    List<int[]> out = new ArrayList<>();
    rows.values().forEach( r -> out.add( r.stream().mapToInt( Integer::intValue ).filter( c -> c < most ).toArray() ) );
    return out;
  }

  /** The crosstabs the engine makes of the data: each one's rows, as the keys of their columns, the first {@code most} only. */
  private static List<List<List<List<Object>>>> crosstabs( TableModel data, int[] sorted, int[] index, int[] rowIndex, int others, Map<List<Object>, Integer> all, int most ) {
    List<List<List<List<Object>>>> out = new ArrayList<>();
    List<Object> last = null;
    for ( int r : sorted ) {
      List<Object> column = key( data, r, index );
      if ( all.get( column ) >= most ) {
        continue;
      }
      List<Object> row = rowIndex == null ? List.of() : key( data, r, rowIndex );
      if ( last == null || ( rowIndex != null && !last.subList( 0, others ).equals( row.subList( 0, others ) ) ) ) {
        out.add( new ArrayList<>() );
      }
      List<List<List<Object>>> crosstab = out.get( out.size() - 1 );
      if ( !row.equals( last ) || crosstab.isEmpty() ) {
        crosstab.add( new ArrayList<>() );
      }
      crosstab.get( crosstab.size() - 1 ).add( column );
      last = row;
    }
    return out;
  }

  private static SortConstraint[] order( boolean sorted, List<String> fields ) {
    return sorted ? fields.stream().map( c -> new SortConstraint( c, true ) ).toArray( SortConstraint[]::new ) : new SortConstraint[ 0 ];
  }

  /** The fields' places in a query's result, or null when one isn't there. */
  private static int[] index( TableModel data, List<String> fields ) {
    int[] index = new int[ fields.size() ];
    for ( int i = 0; i < index.length; i++ ) {
      index[ i ] = -1;
      for ( int c = 0; c < data.getColumnCount(); c++ ) {
        index[ i ] = fields.get( i ).equals( data.getColumnName( c ) ) ? c : index[ i ];
      }
      if ( index[ i ] < 0 ) {
        return null;
      }
    }
    return index;
  }

  private static List<Object> key( TableModel data, int row, int[] index ) {
    List<Object> k = new ArrayList<>( index.length );
    for ( int c : index ) {
      k.add( data.getValueAt( row, c ) );
    }
    return k;
  }

  /** Some rows of a query's result, in their order. */
  private static final class Rows extends IndexedMetaTableModel implements CloseableTableModel {
    private final TableModel data;
    private final int[] keep;

    Rows( MetaTableModel rows, TableModel data, int[] keep ) {
      super( rows );
      this.data = data;
      this.keep = keep;
    }

    @Override
    protected int mapRow( int row ) {
      return keep[ row ];
    }

    @Override
    public int getRowCount() {
      return keep.length;
    }

    @Override
    public void close() {
      if ( data instanceof CloseableTableModel ) {
        ( (CloseableTableModel) data ).close();
      }
    }
  }

  /** A data source whose result for the crosstab's query is at most so wide. */
  private static final class Narrow implements DataFactory {
    private static final long serialVersionUID = 1L;
    private final DataFactory source;
    private final String query;
    private final List<String> columns;
    private final List<String> across;
    private final int others;
    private final int measures;
    private final boolean sorted;
    private final String name;
    private final transient PreviewCrosstabs all;

    /** @param query the crosstab's query, or null for any (a formula works it out) */
    Narrow( DataFactory source, String query, List<String> columns, List<String> across, int others, int measures, boolean sorted, String name, PreviewCrosstabs all ) {
      this.source = source;
      this.query = query;
      this.columns = columns;
      this.across = across;
      this.others = others;
      this.measures = measures;
      this.sorted = sorted;
      this.name = name;
      this.all = all;
    }

    @Override
    public TableModel queryData( String q, DataRow parameters ) throws ReportDataFactoryException {
      TableModel data = source.queryData( q, parameters );
      if ( data == null || ( query != null && !query.equals( q ) ) ) {
        return data;
      }
      try {
        return all.narrow( data, columns, across, others, measures, sorted, name );
      } catch ( DocumentApplier.Refused r ) {
        all.refusal = r; // the engine wraps what a data source throws
        throw r;
      }
    }

    @Override
    public DataFactory derive() {
      return new Narrow( source.derive(), query, columns, across, others, measures, sorted, name, all );
    }

    @Override
    public DataFactory clone() {
      return new Narrow( (DataFactory) source.clone(), query, columns, across, others, measures, sorted, name, all );
    }

    @Override
    public void close() {
      source.close();
    }

    @Override
    public boolean isQueryExecutable( String q, DataRow parameters ) {
      return source.isQueryExecutable( q, parameters );
    }

    @Override
    public String[] getQueryNames() {
      return source.getQueryNames();
    }

    @Override
    public void cancelRunningQuery() {
      source.cancelRunningQuery();
    }

    @Override
    public void initialize( DataFactoryContext context ) throws ReportDataFactoryException {
      source.initialize( context );
    }

    @Override
    public DataFactoryMetaData getMetaData() {
      return source.getMetaData();
    }
  }
}
