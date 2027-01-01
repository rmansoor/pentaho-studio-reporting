/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory;
import com.crosswalkdata.studio.reporting.sources.Access;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;
import com.crosswalkdata.studio.reporting.sources.SourceRegistry;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Which connections and queries the web designer may run or save (RD-3.2, CWBA-246, and CWBA-298):
 * <ul>
 *   <li>embedded JDBC connections (SQL, Mondrian and olap4j sources) only as the server's {@link JdbcPolicy} allows,
 *   for every run (field list, preview, formula evaluation, top/bottom rows) and every save of an edited connection;</li>
 *   <li>queries with a script (per query or the data source's global script: Groovy or JavaScript run on the server)
 *   aren't run by the designer and their scripts can't be set or changed on the web;</li>
 *   <li>queries written on the web need the Write Report Queries permission and an approved connection (CWBA-104);
 *   the query guard applies to authors who aren't administrators.</li>
 * </ul>
 * The hooks are replaceable so tests run without a platform.
 */
final class ConnectionRules {
  private static final Log LOG = LogFactory.getLog( ConnectionRules.class );

  static Supplier<JdbcPolicy> policy = () -> {
    try {
      return new SourceRegistry().jdbcPolicy();
    } catch ( RuntimeException e ) {
      LOG.debug( "Reading the JDBC policy failed; using the default", e );
      return JdbcPolicy.defaults();
    }
  };
  static Predicate<String> approvedJndi = name -> {
    try {
      return new SourceRegistry().approved( "sql", name );
    } catch ( RuntimeException e ) {
      return false;
    }
  };
  static Supplier<Boolean> mayWriteQueries = Access::canWriteQueries;
  static Supplier<Boolean> admin = Access::isAdmin;

  private ConnectionRules() {
  }

  /**
   * CWBA-1414: a server connection picked by name, found as the platform finds the connection of a report it loads
   * (its data source service: repository connections, then JNDI). The engine's own JNDI provider does a plain JNDI
   * lookup, which finds only container data sources. Callers check the name is approved first; queries run on it
   * read-only ({@link ReadOnlyConnections}).
   */
  static PentahoJndiDatasourceConnectionProvider serverConnection( String name ) {
    PentahoJndiDatasourceConnectionProvider p = new PentahoJndiDatasourceConnectionProvider();
    p.setJndiName( name );
    return p;
  }

  /** Why the designer may not run a data source's queries (its embedded connection), or null. */
  static String runReason( DataFactory df ) {
    Object[] c = embedded( df );
    if ( c == null ) {
      return null;
    }
    @SuppressWarnings( "unchecked" )
    Map<String, String> props = (Map<String, String>) c[ 2 ];
    boolean administrator = Boolean.TRUE.equals( admin.get() );
    // olap4j connections are jdbc:mondrian / jdbc:xmla URLs (RD-3.4: the engine's olapReason, ported)
    String why = c.length > 3 && Boolean.TRUE.equals( c[ 3 ] )
      ? policy.get().olapReason( (String) c[ 0 ], (String) c[ 1 ], props, administrator )
      : policy.get().reason( (String) c[ 0 ], (String) c[ 1 ], props, administrator );
    // RD-13.3: an olap4j connection of the shape the server builds runs only on an approved catalog and its own data source
    if ( why == null && MdxSources.olap4jServerShaped( df ) && MdxSources.olap4jCatalog( df ) == null ) {
      why = "This olap4j connection names a catalog or data source that isn't approved for reports; an administrator approves catalogs";
    }
    if ( why != null && LOG.isDebugEnabled() ) {
      LOG.debug( "A report connection was refused: " + why );
    }
    return why;
  }

  /** Why the designer doesn't run a query: a script runs with it on the server. Null when it has none. */
  static String scriptReason( DataFactory df, String query ) {
    String global = (String) call( df, "getGlobalScript", null );
    if ( global != null && !global.isBlank() ) {
      return "The data source has a script, which the web designer doesn't run; preview it in Report Designer";
    }
    String script = (String) call( df, "getScript", query );
    if ( script != null && !script.isBlank() ) {
      return "The query " + query + " has a script, which the web designer doesn't run; preview it in Report Designer";
    }
    return null;
  }

  /** An embedded connection's {driver, url, properties}, or null for JNDI and other connections. */
  static Object[] embedded( DataFactory df ) {
    if ( df instanceof SimpleSQLReportDataFactory ) {
      ConnectionProvider p = ( (SimpleSQLReportDataFactory) df ).getConnectionProvider();
      if ( p instanceof DriverConnectionProvider ) {
        DriverConnectionProvider d = (DriverConnectionProvider) p;
        Map<String, String> props = new LinkedHashMap<>();
        for ( String k : d.getPropertyNames() ) {
          props.put( k, d.getProperty( k ) );
        }
        return new Object[] { d.getDriver(), d.getUrl(), props };
      }
      return null;
    }
    // Mondrian (DriverDataSourceProvider) and olap4j (DriverConnectionProvider): the same getters, by reflection
    for ( String getter : new String[] { "getDataSourceProvider", "getConnectionProvider" } ) {
      Object p = call( df, getter, null );
      if ( p != null && p.getClass().getSimpleName().startsWith( "Driver" ) ) {
        Map<String, String> props = new LinkedHashMap<>();
        Object names = call( p, "getPropertyNames", null );
        if ( names instanceof String[] ) {
          for ( String k : (String[]) names ) {
            Object v = call( p, "getProperty", k );
            props.put( k, v == null ? null : String.valueOf( v ) );
          }
        }
        boolean olap4j = p.getClass().getName().contains( ".olap4j." );
        return new Object[] { (String) call( p, "getDriver", null ), (String) call( p, "getUrl", null ), props, olap4j };
      }
    }
    return null;
  }

  /** Calls a public getter (with one String argument when arg is given); null when there is none. */
  static Object call( Object o, String name, String arg ) {
    try {
      Method m = arg == null ? o.getClass().getMethod( name ) : o.getClass().getMethod( name, String.class );
      return arg == null ? m.invoke( o ) : m.invoke( o, arg );
    } catch ( ReflectiveOperationException | RuntimeException e ) {
      return null;
    }
  }
}
