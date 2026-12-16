package org.pentaho.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.CrosstabCell;
import org.pentaho.reporting.engine.classic.core.CrosstabCellBody;
import org.pentaho.reporting.engine.classic.core.CrosstabColumnGroup;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 */
final class PreviewCrosstabs {
  /** The most columns of values: values of the column fields, times the measures in a cell. */
  static final int MAX_COLUMNS = 100;

  private final Map<String, Integer> wide = new LinkedHashMap<>();

  List<String> notes() {
    List<String> out = new ArrayList<>();
    wide.forEach( ( what, n ) -> out.add( String.format( Locale.US, "%s has %,d columns in the preview's data; the preview shows the first %d. "
      + "Filter the query, or choose a column field with fewer values", what, n, MAX_COLUMNS ) ) );
    return out;
  }

  /**
   * Gives a crosstab data sources of its own that leave out the rows beyond the limit.
   *
   * @param usable the data sources it uses, already checked: its own, or those of the report around it
   */
  void limit( AbstractReportDefinition report, CompoundDataFactory usable ) {
    List<String> columns = new ArrayList<>();
    int measures = 1;
    for ( Group g = report.getRootGroup(); g != null; g = g.getBody().getGroup() ) {
      if ( g instanceof CrosstabColumnGroup && ( (CrosstabColumnGroup) g ).getField() != null ) {
        columns.add( ( (CrosstabColumnGroup) g ).getField() );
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
      own.add( new Narrow( d.derive(), computed ? null : report.getQuery(), columns, measures, !Boolean.FALSE.equals( report.getAutoSort() ), name, this ) );
    }
    report.setDataFactory( own );
  }

  private TableModel narrow( TableModel data, List<String> columns, int measures, boolean sorted, String name ) {
    int[] index = new int[ columns.size() ];
    for ( int i = 0; i < index.length; i++ ) {
      index[ i ] = -1;
      for ( int c = 0; c < data.getColumnCount(); c++ ) {
        index[ i ] = columns.get( i ).equals( data.getColumnName( c ) ) ? c : index[ i ];
      }
      if ( index[ i ] < 0 ) {
        return data; // not a column of the query: the crosstab shows no values for it
      }
    }
    int most = Math.max( 1, MAX_COLUMNS / measures );
    Set<List<Object>> all = new HashSet<>();
    for ( int r = 0; r < data.getRowCount(); r++ ) {
      all.add( key( data, r, index ) );
    }
    if ( all.size() <= most ) {
      return data;
    }
    MetaTableModel rows = new MetaNormalizedTableModel( data );
    SortConstraint[] order = sorted ? columns.stream().map( c -> new SortConstraint( c, true ) ).toArray( SortConstraint[]::new ) : new SortConstraint[ 0 ];
    Set<List<Object>> first = new HashSet<>();
    for ( int r : TableSorter.sort( rows, order ) ) {
      if ( first.size() == most ) {
        break;
      }
      first.add( key( data, r, index ) );
    }
    int[] keep = new int[ data.getRowCount() ];
    int n = 0;
    for ( int r = 0; r < keep.length; r++ ) {
      if ( first.contains( key( data, r, index ) ) ) {
        keep[ n++ ] = r;
      }
    }
    wide.merge( name, all.size() * measures, Math::max );
    return new Rows( rows, data, Arrays.copyOf( keep, n ) );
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
    private final int measures;
    private final boolean sorted;
    private final String name;
    private final transient PreviewCrosstabs all;

    /** @param query the crosstab's query, or null for any (a formula works it out) */
    Narrow( DataFactory source, String query, List<String> columns, int measures, boolean sorted, String name, PreviewCrosstabs all ) {
      this.source = source;
      this.query = query;
      this.columns = columns;
      this.measures = measures;
      this.sorted = sorted;
      this.name = name;
      this.all = all;
    }

    @Override
    public TableModel queryData( String q, DataRow parameters ) throws ReportDataFactoryException {
      TableModel data = source.queryData( q, parameters );
      return data == null || ( query != null && !query.equals( q ) ) ? data : all.narrow( data, columns, measures, sorted, name );
    }

    @Override
    public DataFactory derive() {
      return new Narrow( source.derive(), query, columns, measures, sorted, name, all );
    }

    @Override
    public DataFactory clone() {
      return new Narrow( (DataFactory) source.clone(), query, columns, measures, sorted, name, all );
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
