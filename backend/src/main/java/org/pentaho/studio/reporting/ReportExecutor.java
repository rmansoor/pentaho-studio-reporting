package org.pentaho.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.pentaho.studio.reporting.meta.MetadataResource;
import org.pentaho.studio.reporting.prd.CalcColumns;
import org.pentaho.studio.render.Formats;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.render.TableData;

/**
 * Runs a saved report (.xtable with its {@code exec.query} snapshot) through the Metadata layer and lays
 * it out as display-ready {@link TableData}: group header rows, data rows and a grand total. Used by
 * server-side PDF/CSV export, scheduling and the {@code xtable.tableData} bean (dashboards).
 */
public class ReportExecutor {

  public TableData toTable( JsonNode file ) throws Exception {
    return toTable( file, StudioParams.none() );
  }

  // ------------------------------------------------------------------ report
  public TableData toTable( JsonNode f, StudioParams params ) {
    JsonNode query = f.path( "exec" ).path( "query" );
    if ( query.isMissingNode() || query.isNull() ) {
      throw new Json.BadRequest( "This report has no saved query yet. Open it in Studio Reporting and save it once." );
    }
    CalcColumns.Plan plan = CalcColumns.plan( f );
    query = CalcColumns.withRankSort( query, f, plan );
    Map<String, Object> res = new MetadataResource().runQuery( params.applyReport( query ) );
    @SuppressWarnings( "unchecked" )
    List<List<Object>> rows = (List<List<Object>>) res.get( "rows" );
    List<JsonNode> groups = new ArrayList<>();
    f.path( "groups" ).forEach( groups::add );
    List<JsonNode> cols = new ArrayList<>();
    f.path( "columns" ).forEach( c -> {
      if ( plan.keeps( c ) ) {
        cols.add( c );
      }
    } );
    // where each column's value is: a query field, or a calculated value (CWBA-96)
    List<Object[]> calc = CalcColumns.evaluate( plan, rows );
    int[] src = new int[ cols.size() ];
    {
      int g0 = groups.size();
      int next = g0;
      for ( int i = 0; i < cols.size(); i++ ) {
        JsonNode c = cols.get( i );
        if ( CalcColumns.isCalc( c ) ) {
          src[ i ] = -1 - plan.ordered.indexOf( plan.get( Json.text( c, "column", "" ) ) );
        } else {
          src[ i ] = next++;
        }
      }
    }

    TableData t = new TableData();
    t.title = Json.text( f, "title", "Report" );
    String sub = Json.text( f.path( "options" ), "subtitle", "" );
    List<String> overridden = params.describe( f.path( "exec" ).path( "params" ) );
    t.subtitle = overridden.isEmpty() ? sub : ( sub.isEmpty() ? "" : sub + "  ·  " ) + String.join( "; ", overridden );
    t.truncated = Boolean.TRUE.equals( res.get( "truncated" ) );
    for ( JsonNode c : cols ) {
      t.headers.add( Json.text( c, "caption", "" ) );
      t.numeric.add( "NUMERIC".equals( Json.text( c, "dataType", "" ) ) );
      t.keys.add( Json.text( c, "column", null ) );
    }
    int g = groups.size();
    String prevKey = null;
    double[] sums = new double[ cols.size() ];
    int[] counts = new int[ cols.size() ];
    Object[] prevShown = new Object[ cols.size() ];
    boolean[] hasPrev = new boolean[ cols.size() ];
    for ( int r = 0; r < rows.size(); r++ ) {
      List<Object> row = rows.get( r );
      if ( g > 0 ) {
        StringBuilder key = new StringBuilder();
        for ( int i = 0; i < g; i++ ) {
          key.append( i > 0 ? "  ·  " : "" ).append( Json.text( groups.get( i ), "caption", "" ) ).append( ": " )
            .append( row.get( i ) == null ? "(empty)" : row.get( i ) );
        }
        if ( !key.toString().equals( prevKey ) ) {
          List<String> head = new ArrayList<>();
          head.add( key.toString() );
          t.addRow( TableData.RowKind.GROUP, head, new ArrayList<>( head ) );
          prevKey = key.toString();
          java.util.Arrays.fill( hasPrev, false ); // repeated values show again in a new group (CWBA-97)
        }
      }
      List<String> cells = new ArrayList<>();
      List<Object> raw = new ArrayList<>();
      for ( int i = 0; i < cols.size(); i++ ) {
        Object v = src[ i ] >= 0 ? ( src[ i ] < row.size() ? row.get( src[ i ] ) : null ) : calc.get( r )[ -1 - src[ i ] ];
        boolean repeat = cols.get( i ).path( "hideRepeated" ).asBoolean( false ) && hasPrev[ i ] && java.util.Objects.equals( prevShown[ i ], v );
        prevShown[ i ] = v;
        hasPrev[ i ] = true;
        cells.add( repeat ? "" : Formats.format( v, CalcColumns.displayFormat( cols.get( i ) ) ) );
        raw.add( v );
        if ( v instanceof Number ) {
          sums[ i ] += ( (Number) v ).doubleValue();
        }
        if ( v != null ) {
          counts[ i ]++;
        }
      }
      t.addRow( TableData.RowKind.DATA, cells, raw );
    }
    boolean anySummary = false;
    List<String> total = new ArrayList<>();
    List<Object> totalRaw = new ArrayList<>();
    for ( int i = 0; i < cols.size(); i++ ) {
      String s = Json.text( cols.get( i ), "summary", "NONE" );
      Object v = null;
      if ( "SUM".equals( s ) ) {
        v = sums[ i ];
      } else if ( "AVERAGE".equals( s ) && counts[ i ] > 0 ) {
        v = sums[ i ] / counts[ i ];
      } else if ( "COUNT".equals( s ) ) {
        v = (double) counts[ i ];
      }
      anySummary |= v != null;
      total.add( v == null ? ( i == 0 ? "Grand total" : "" ) : Formats.format( v, CalcColumns.displayFormat( cols.get( i ) ) ) );
      totalRaw.add( v );
    }
    if ( anySummary && !rows.isEmpty() && f.path( "options" ).path( "showGrandTotal" ).asBoolean( true ) ) {
      t.addRow( TableData.RowKind.TOTAL, total, totalRaw );
    }
    return t;
  }
}
