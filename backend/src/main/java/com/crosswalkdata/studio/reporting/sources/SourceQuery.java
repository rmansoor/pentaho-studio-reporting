/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JndiConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory;
import org.pentaho.reporting.platform.plugin.connection.PentahoCubeFileProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoMondrianConnectionProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoMondrianDataSourceProvider;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.common.sql.ReadOnlyJdbc;
import org.pentaho.studio.util.Json;

import javax.swing.table.TableModel;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Report data from an approved SQL connection or Mondrian catalog (CWBA-104), defined in a report's {@code source}:
 * <pre>
 * {"type": "sql", "name": "SampleData", "query": "SELECT ... WHERE TERRITORY = ${region}",
 *  "params": [{"name": "region", "label": "Region", "type": "STRING", "default": ["EMEA"], "multi": false}]}
 * {"type": "olap", "name": "SteelWheels", "query": "SELECT ... WHERE [Markets].[Parameter(\"region\", ...)]", "params": [...]}
 * </pre>
 * The engine's own data factories run them (SQLReportDataFactory: ${name} becomes a bound JDBC parameter;
 * BandedMDXDataFactory with the platform's Mondrian connection), on a read-only connection and with a row limit.
 */
public final class SourceQuery {
  public static final String QUERY = "default";
  public static final int MAX_ROWS = 100_000;
  public static final int TIMEOUT_SECONDS = 120;

  private SourceQuery() {
  }

  public static boolean has( JsonNode file ) {
    return file.path( "source" ).isObject();
  }

  /** The engine data factory for a report's source, after the allow-list and query checks. */
  public static DataFactory factory( JsonNode source, SourceRegistry registry ) {
    String type = Json.text( source, "type", "" );
    String name = Json.required( source, "name" );
    registry.requireApproved( type, name );
    Set<String> params = QueryGuard.params( source );
    String query = Json.required( source, "query" );
    if ( "sql".equals( type ) ) {
      QueryGuard.checkSql( query, params );
      SQLReportDataFactory f = new SQLReportDataFactory( new ReadOnlyJndi( name ) );
      f.setQuery( QUERY, query, null, null );
      return f;
    }
    QueryGuard.checkMdx( query, params );
    BandedMDXDataFactory f = new BandedMDXDataFactory();
    f.setCubeFileProvider( new PentahoCubeFileProvider( null, name ) );
    f.setDataSourceProvider( new PentahoMondrianDataSourceProvider( catalogDataSource( name ) ) );
    f.setMondrianConnectionProvider( new PentahoMondrianConnectionProvider() );
    f.setQuery( QUERY, query, null, null );
    return f;
  }

  /**
   * The DataSource of a catalog's connect string, read as Mondrian reads it (quoted values, a ';' inside quotes), with
   * the platform's {@link org.pentaho.platform.api.util.ConnectString} (CWBA-892); null when it has none or can't be read.
   */
  public static String dataSourceOf( String info ) {
    if ( info == null || info.isBlank() ) {
      return null;
    }
    try {
      String name = org.pentaho.platform.api.util.ConnectString.parse( info ).get( "DataSource" );
      return name == null || name.isBlank() ? null : name.trim();
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }

  /** The JNDI data source a published Mondrian catalog reads from ("DataSource=SampleData;..." in its info). */
  static String catalogDataSource( String catalog ) {
    org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService svc = org.pentaho.platform.engine.core.system.PentahoSystem.get(
      org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService.class, "IMondrianCatalogService",
      org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
    org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalog c =
      svc == null ? null : svc.getCatalog( catalog, org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
    if ( c == null ) {
      throw new Json.BadRequest( "Mondrian catalog " + catalog + " not found" );
    }
    String jndi = dataSourceOf( c.getDataSourceInfo() );
    if ( jndi == null ) {
      throw new Json.BadRequest( "Mondrian catalog " + catalog + " has no JNDI data source" );
    }
    return jndi;
  }

  /** For a .prpt: the same SQL data source on the plain JNDI connection Report Designer knows. */
  public static DataFactory forExport( DataFactory df ) {
    if ( df instanceof SQLReportDataFactory && ( (SQLReportDataFactory) df ).getConnectionProvider() instanceof ReadOnlyJndi ) {
      SQLReportDataFactory in = (SQLReportDataFactory) df;
      SQLReportDataFactory out = new SQLReportDataFactory( new JndiConnectionProvider( ( (ReadOnlyJndi) in.getConnectionProvider() ).getJndiName(), null, null ) );
      for ( String q : in.getQueryNames() ) {
        out.setQuery( q, in.getQuery( q ), null, null );
      }
      return out;
    }
    return df;
  }

  /** The source's parameter values for this run (given, else declared defaults), typed for binding. */
  public static DataRow parameters( JsonNode source, Map<String, List<String>> given, int limit ) {
    List<String> names = new ArrayList<>();
    List<Object> values = new ArrayList<>();
    for ( JsonNode p : source.path( "params" ) ) {
      String n = Json.required( p, "name" );
      List<String> vs = given.get( n );
      if ( vs == null ) {
        vs = new ArrayList<>();
        for ( JsonNode d : p.path( "default" ) ) {
          vs.add( d.asText() );
        }
      }
      names.add( n );
      values.add( typed( p, vs ) );
    }
    names.add( DataFactory.QUERY_LIMIT );
    values.add( limit <= 0 ? MAX_ROWS : Math.min( limit, MAX_ROWS ) );
    names.add( DataFactory.QUERY_TIMEOUT );
    values.add( TIMEOUT_SECONDS );
    return new StaticDataRow( names.toArray( new String[ 0 ] ), values.toArray() );
  }

  static Object typed( JsonNode p, List<String> vs ) {
    String type = Json.text( p, "type", "STRING" );
    String label = Json.text( p, "label", Json.text( p, "name", "" ) );
    List<Object> out = new ArrayList<>();
    for ( String v : vs ) {
      if ( v == null || v.isBlank() ) {
        continue;
      }
      switch ( type ) {
        case "NUMERIC":
          try {
            out.add( new BigDecimal( v.trim() ) );
          } catch ( NumberFormatException e ) {
            throw new Json.BadRequest( label + ": '" + v + "' is not a number" );
          }
          break;
        case "DATE":
          String d = v.length() >= 10 ? v.substring( 0, 10 ) : v;
          if ( !MqlFormula.validDate( d ) ) {
            throw new Json.BadRequest( label + ": '" + v + "' is not a valid date (yyyy-mm-dd)" );
          }
          out.add( java.sql.Date.valueOf( d ) );
          break;
        default:
          out.add( v );
      }
    }
    if ( p.path( "multi" ).asBoolean( false ) ) {
      return out.toArray();
    }
    return out.isEmpty() ? null : out.get( 0 );
  }

  /** Runs the source's query for the editor: {columns: [{name, dataType}], rows, truncated}. */
  public static Map<String, Object> run( JsonNode source, Map<String, List<String>> given, int limit, SourceRegistry registry ) throws Exception {
    DataFactory df = factory( source, registry );
    int max = limit <= 0 ? 1000 : Math.min( limit, MAX_ROWS );
    df.initialize( new DesignTimeDataFactoryContext() );
    try {
      TableModel tm = df.queryData( QUERY, parameters( source, given, max + 1 ) );
      List<Map<String, Object>> cols = new ArrayList<>();
      for ( int c = 0; c < tm.getColumnCount(); c++ ) {
        Map<String, Object> col = new LinkedHashMap<>();
        Class<?> k = tm.getColumnClass( c );
        col.put( "name", tm.getColumnName( c ) );
        col.put( "dataType", Number.class.isAssignableFrom( k ) ? "NUMERIC" : java.util.Date.class.isAssignableFrom( k ) ? "DATE" : "STRING" );
        cols.add( col );
      }
      List<List<Object>> rows = new ArrayList<>();
      for ( int r = 0; r < tm.getRowCount() && r < max; r++ ) {
        List<Object> row = new ArrayList<>();
        for ( int c = 0; c < tm.getColumnCount(); c++ ) {
          Object v = tm.getValueAt( r, c );
          row.add( v instanceof java.util.Date ? new java.sql.Date( ( (java.util.Date) v ).getTime() ).toString() : Json.value( v ) );
        }
        rows.add( row );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "columns", cols );
      out.put( "rows", rows );
      out.put( "truncated", tm.getRowCount() > max );
      return out;
    } finally {
      df.close();
    }
  }

  /**
   * The approved server connection, made read-only before any query runs on it. CWBA-1414: looked up as the platform
   * looks up a report's connection (repository connections, then JNDI), not by a plain JNDI lookup, which finds only
   * container data sources; the connection is read-only and rolled back when closed ({@link ReadOnlyJdbc}).
   */
  public static final class ReadOnlyJndi extends PentahoJndiDatasourceConnectionProvider {
    private static final long serialVersionUID = 1L;

    public ReadOnlyJndi( String name ) {
      setJndiName( name );
    }

    @Override
    public Connection createConnection( String user, String password ) throws SQLException {
      return ReadOnlyJdbc.connection( super.createConnection( user, password ) );
    }
  }
}
