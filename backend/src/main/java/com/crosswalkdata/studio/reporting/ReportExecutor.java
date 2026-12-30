/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import com.crosswalkdata.studio.reporting.prd.CalcColumns;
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
    // CWBA-103: prompts' formula defaults, as in engine runs (values given for this run still win: applyReport)
    query = com.crosswalkdata.studio.reporting.prd.ReportCompiler.withRunValues( query,
      com.crosswalkdata.studio.reporting.prd.PromptRules.resolve( f, java.util.Collections.emptyMap() ) );
    if ( com.crosswalkdata.studio.reporting.prd.ReportCrosstab.isCrosstab( f ) ) {
      return crosstab( f, com.crosswalkdata.studio.reporting.prd.ReportCrosstab.withCrosstabSort( query, f ), params );
    }
    CalcColumns.Plan plan = CalcColumns.plan( f );
    query = CalcColumns.withRankSort( query, f, plan );
    boolean fromSource = com.crosswalkdata.studio.reporting.sources.SourceQuery.has( f );
    Map<String, Object> res;
    JsonNode applied = null;
    if ( fromSource ) {
      // CWBA-104: the approved SQL / MDX source, its parameters from this run (schedules) or their defaults
      try {
        res = com.crosswalkdata.studio.reporting.sources.SourceQuery.run( f.path( "source" ),
          com.crosswalkdata.studio.reporting.prd.PromptRules.resolve( f, params.asMap() ), f.path( "options" ).path( "rowLimit" ).asInt( 0 ),
          new com.crosswalkdata.studio.reporting.sources.SourceRegistry() );
      } catch ( RuntimeException e ) {
        throw e;
      } catch ( Exception e ) {
        throw new IllegalStateException( e );
      }
    } else {
      applied = params.applyReport( query );
      res = new MetadataResource().runQuery( applied );
    }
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
    // where each column's value is: a query field, or a calculated value (CWBA-96); a query source's fields are in
    // its SELECT order, so they are found by name
    List<Object[]> calc = CalcColumns.evaluate( plan, rows );
    List<String> resultFields = new ArrayList<>();
    if ( fromSource ) {
      @SuppressWarnings( "unchecked" )
      List<Map<String, Object>> rc = (List<Map<String, Object>>) res.get( "columns" );
      rc.forEach( c -> resultFields.add( String.valueOf( c.get( "name" ) ) ) );
    }
    int[] src = new int[ cols.size() ];
    {
      int g0 = groups.size();
      int next = g0;
      for ( int i = 0; i < cols.size(); i++ ) {
        JsonNode c = cols.get( i );
        if ( CalcColumns.isCalc( c ) ) {
          src[ i ] = -1 - plan.ordered.indexOf( plan.get( Json.text( c, "column", "" ) ) );
        } else {
          src[ i ] = fromSource ? resultFields.indexOf( Json.text( c, "column", "" ) ) : next++;
        }
      }
    }
    int[] groupSrc = new int[ groups.size() ];
    for ( int i = 0; i < groups.size(); i++ ) {
      groupSrc[ i ] = fromSource ? resultFields.indexOf( Json.text( groups.get( i ), "column", "" ) ) : i;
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
            .append( groupSrc[ i ] < 0 || row.get( groupSrc[ i ] ) == null ? "(empty)" : row.get( groupSrc[ i ] ) );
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
    boolean showTotal = !rows.isEmpty() && f.path( "options" ).path( "showGrandTotal" ).asBoolean( true );
    Map<String, Object> exact = showTotal && !t.truncated ? exactTotals( cols, applied ) : Map.of();
    for ( int i = 0; i < cols.size(); i++ ) {
      String s = com.crosswalkdata.studio.reporting.prd.ReportCompiler.shownSummary( cols.get( i ) );
      Object v = null;
      if ( com.crosswalkdata.studio.reporting.prd.ReportCompiler.exactTotal( cols.get( i ) ) ) {
        v = exact.get( exactKey( cols.get( i ) ) );
        anySummary = true; // its total row shows, empty when the database's figure can't be had
      } else if ( "SUM".equals( s ) ) {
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
    if ( anySummary && showTotal ) {
      t.addRow( TableData.RowKind.TOTAL, total, totalRaw );
    }
    return t;
  }

  private static String exactKey( JsonNode c ) {
    return Json.text( c, "column", "" ) + "|" + Json.text( c, "aggregation", "NONE" );
  }

  /**
   * The grand total of each average and distinct count, as the database works it out over all the report's rows
   * (CWBA-522; totalsQueries in pentaho-studio-common does the same for the browser): the report's query with its
   * filters and values, selecting only those columns. None for a source query, or with a filter on an aggregated
   * value, whose rows a query without groups would choose differently.
   */
  static Map<String, Object> exactTotals( List<JsonNode> cols, JsonNode applied ) {
    if ( applied == null ) {
      return Map.of();
    }
    for ( JsonNode fl : applied.path( "filters" ) ) {
      if ( !"NONE".equals( Json.text( fl, "aggregation", "NONE" ) ) ) {
        return Map.of();
      }
    }
    List<String> keys = new ArrayList<>();
    com.fasterxml.jackson.databind.node.ObjectNode q = applied.deepCopy();
    com.fasterxml.jackson.databind.node.ArrayNode sel = q.putArray( "columns" );
    for ( JsonNode c : cols ) {
      if ( com.crosswalkdata.studio.reporting.prd.ReportCompiler.exactTotal( c ) && !keys.contains( exactKey( c ) ) ) {
        keys.add( exactKey( c ) );
        sel.addObject().put( "column", Json.text( c, "column", "" ) ).put( "aggregation", Json.text( c, "aggregation", "NONE" ) );
      }
    }
    if ( keys.isEmpty() ) {
      return Map.of();
    }
    q.putArray( "sorts" );
    q.put( "distinct", false ).put( "limit", 1 );
    Map<String, Object> res = runTotals.apply( q );
    @SuppressWarnings( "unchecked" )
    List<List<Object>> rows = (List<List<Object>>) res.get( "rows" );
    Map<String, Object> out = new java.util.HashMap<>();
    if ( rows != null && !rows.isEmpty() ) {
      for ( int i = 0; i < keys.size() && i < rows.get( 0 ).size(); i++ ) {
        out.put( keys.get( i ), rows.get( 0 ).get( i ) );
      }
    }
    return out;
  }

  /** Runs a totals query; a test can stand in for the database. */
  static java.util.function.Function<JsonNode, Map<String, Object>> runTotals = q -> new MetadataResource().runQuery( q );

  // ------------------------------------------------------------------ crosstab (CWBA-100)

  /**
   * A crosstab as a table: a row per row-field combination, a column per column-field combination and measure, and a
   * total column per measure (as the engine crosstab; it prints no total row for the outermost row level).
   */
  TableData crosstab( JsonNode f, JsonNode query, StudioParams params ) {
    com.crosswalkdata.studio.reporting.prd.ReportCrosstab.check( f );
    JsonNode x = f.path( "crosstab" );
    List<String> rowF = com.crosswalkdata.studio.reporting.prd.ReportCrosstab.list( x, "rows" );
    List<String> colF = com.crosswalkdata.studio.reporting.prd.ReportCrosstab.list( x, "columns" );
    List<String> meas = com.crosswalkdata.studio.reporting.prd.ReportCrosstab.list( x, "measures" );
    boolean totals = x.path( "totals" ).asBoolean( true );
    Map<String, Object> res = new MetadataResource().runQuery( params.applyReport( query ) );
    @SuppressWarnings( "unchecked" )
    List<List<Object>> rows = (List<List<Object>>) res.get( "rows" );
    List<String> fields = new ArrayList<>();
    query.path( "columns" ).forEach( c -> fields.add( Json.text( c, "column", "" ) ) );
    java.util.function.Function<List<Object>, List<Object>> key = r -> {
      List<Object> k = new ArrayList<>();
      rowF.forEach( n -> k.add( r.get( fields.indexOf( n ) ) ) );
      return k;
    };
    java.util.function.Function<List<Object>, List<Object>> ckey = r -> {
      List<Object> k = new ArrayList<>();
      colF.forEach( n -> k.add( r.get( fields.indexOf( n ) ) ) );
      return k;
    };
    java.util.LinkedHashSet<List<Object>> rowKeys = new java.util.LinkedHashSet<>();
    java.util.TreeSet<List<Object>> colKeys = new java.util.TreeSet<>( ReportExecutor::compareKeys );
    Map<List<Object>, double[]> cells = new java.util.HashMap<>();
    for ( List<Object> r : rows ) {
      List<Object> rk = key.apply( r );
      List<Object> ck = ckey.apply( r );
      rowKeys.add( rk );
      colKeys.add( ck );
      double[] v = cells.computeIfAbsent( List.of( rk, ck ), k -> new double[ meas.size() ] );
      for ( int m = 0; m < meas.size(); m++ ) {
        Object o = r.get( fields.indexOf( meas.get( m ) ) );
        if ( o instanceof Number ) {
          v[ m ] += ( (Number) o ).doubleValue();
        }
      }
    }
    TableData t = new TableData();
    t.title = Json.text( f, "title", "Report" );
    t.subtitle = Json.text( f.path( "options" ), "subtitle", "" );
    t.truncated = Boolean.TRUE.equals( res.get( "truncated" ) );
    for ( String n : rowF ) {
      t.headers.add( caption( f, n ) );
      t.numeric.add( false );
      t.keys.add( n );
    }
    for ( List<Object> ck : colKeys ) {
      for ( String m : meas ) {
        t.headers.add( label( ck ) + ( meas.size() > 1 ? " · " + caption( f, m ) : "" ) );
        t.numeric.add( true );
        t.keys.add( m );
      }
    }
    if ( totals ) {
      for ( String m : meas ) {
        t.headers.add( "Total" + ( meas.size() > 1 ? " · " + caption( f, m ) : "" ) );
        t.numeric.add( true );
        t.keys.add( m );
      }
    }
    for ( List<Object> rk : rowKeys ) {
      List<String> cellsOut = new ArrayList<>();
      List<Object> raw = new ArrayList<>();
      for ( Object o : rk ) {
        cellsOut.add( o == null ? "(empty)" : String.valueOf( o ) );
        raw.add( o );
      }
      double[] sum = new double[ meas.size() ];
      for ( List<Object> ck : colKeys ) {
        double[] v = cells.get( List.of( rk, ck ) );
        for ( int m = 0; m < meas.size(); m++ ) {
          Double d = v == null ? null : v[ m ];
          cellsOut.add( d == null ? "" : Formats.format( d, column( f, meas.get( m ) ).path( "format" ) ) );
          raw.add( d );
          sum[ m ] += d == null ? 0 : d;
        }
      }
      if ( totals ) {
        for ( int m = 0; m < meas.size(); m++ ) {
          cellsOut.add( Formats.format( sum[ m ], column( f, meas.get( m ) ).path( "format" ) ) );
          raw.add( sum[ m ] );
        }
      }
      t.addRow( TableData.RowKind.DATA, cellsOut, raw );
    }
    return t;
  }

  @SuppressWarnings( { "unchecked", "rawtypes" } )
  static int compareKeys( List<Object> a, List<Object> b ) {
    for ( int i = 0; i < a.size(); i++ ) {
      Object x = a.get( i );
      Object y = b.get( i );
      if ( x == null || y == null ) {
        int c = x == null ? ( y == null ? 0 : -1 ) : 1;
        if ( c != 0 ) {
          return c;
        }
        continue;
      }
      int c = x instanceof Comparable && x.getClass().isInstance( y ) ? ( (Comparable) x ).compareTo( y ) : String.valueOf( x ).compareTo( String.valueOf( y ) );
      if ( c != 0 ) {
        return c;
      }
    }
    return 0;
  }

  static String label( List<Object> key ) {
    List<String> out = new ArrayList<>();
    for ( Object o : key ) {
      out.add( o instanceof Number && ( (Number) o ).doubleValue() == Math.rint( ( (Number) o ).doubleValue() )
        ? String.valueOf( ( (Number) o ).longValue() ) : String.valueOf( o ) );
    }
    return String.join( " · ", out );
  }

  static JsonNode column( JsonNode f, String field ) {
    for ( String k : new String[] { "columns", "groups" } ) {
      for ( JsonNode c : f.path( k ) ) {
        if ( field.equals( Json.text( c, "column", "" ) ) ) {
          return c;
        }
      }
    }
    return Json.MAPPER.createObjectNode();
  }

  static String caption( JsonNode f, String field ) {
    return Json.text( column( f, field ), "caption", field );
  }
}
