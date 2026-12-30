/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JndiConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;
import com.crosswalkdata.studio.reporting.sources.QueryGuard;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SQL / JNDI editor's part of the document (RD-3.2, CWBA-246): an SQL data source's connection, its queries' text
 * and their scripts, as {"sql": {"connection": {...}, "texts": {name: sql}, "scripts": {name: language},
 * "globalScript": language}}.
 * <ul>
 *   <li>Connection: {kind: "jndi", name} (a JNDI connection on the server), {kind: "jdbc", driver, url, user,
 *   passwordSaved} (embedded) or {kind: "other", class}. Passwords never go to the browser: "passwordSaved" says one
 *   is kept, and a "password" sent back replaces it. Secrets written in a URL (password=…, user:pass@) are shown as
 *   {@value #HIDDEN}; the URL is kept as it was unless it is changed, and a changed URL may not keep the mask.</li>
 *   <li>Changing a connection or a query's text needs the Write Report Queries permission, an approved JNDI connection
 *   (CWBA-104) or an embedded one the server's JDBC policy allows (CWBA-298); the query guard applies to authors who
 *   aren't administrators.</li>
 *   <li>Scripts (Groovy, JavaScript run on the server) are shown, never set or changed from the web.</li>
 * </ul>
 */
final class SqlSources {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final String HIDDEN = "********";
  static final int MAX_TEXT = 20_000;
  static final Pattern SECRET_KEY = Pattern.compile( "(?i).*(pass|pwd|secret|token|credential|apikey|api_key|private).*" );
  private static final Pattern USERINFO = Pattern.compile( "(//[^/@:?;]*:)([^@/]*)(@)" );
  private static final Pattern ORACLE_CREDENTIALS = Pattern.compile( "(?i)(jdbc:oracle:[a-z0-9]+:)([^/@:;?]+)/[^@]+@" );

  private SqlSources() {
  }

  static boolean handles( Object df ) {
    return df instanceof SQLReportDataFactory;
  }

  static ObjectNode read( SQLReportDataFactory df ) {
    ObjectNode n = F.objectNode();
    n.set( "connection", connection( df.getConnectionProvider() ) );
    ObjectNode texts = n.putObject( "texts" );
    ObjectNode scripts = n.putObject( "scripts" );
    for ( String q : df.getQueryNames() ) {
      texts.put( q, df.getQuery( q ) );
      String script = df.getScript( q );
      if ( script != null && !script.isBlank() ) {
        scripts.put( q, df.getScriptingLanguage( q ) == null ? "script" : df.getScriptingLanguage( q ) );
      }
    }
    String global = df.getGlobalScript();
    n.put( "globalScript", global == null || global.isBlank() ? null : df.getGlobalScriptLanguage() == null ? "script" : df.getGlobalScriptLanguage() );
    return n;
  }

  static ObjectNode connection( ConnectionProvider p ) {
    ObjectNode c = F.objectNode();
    if ( p instanceof PentahoJndiDatasourceConnectionProvider ) {
      return c.put( "kind", "jndi" ).put( "name", ( (PentahoJndiDatasourceConnectionProvider) p ).getJndiName() );
    }
    if ( p instanceof JndiConnectionProvider ) {
      return c.put( "kind", "jndi" ).put( "name", ( (JndiConnectionProvider) p ).getConnectionPath() );
    }
    if ( p instanceof DriverConnectionProvider ) {
      DriverConnectionProvider d = (DriverConnectionProvider) p;
      String url = d.getUrl();
      String shown = redact( url );
      c.put( "kind", "jdbc" ).put( "driver", d.getDriver() ).put( "url", shown ).put( "urlHidden", !Objects.equals( url, shown ) )
        .put( "user", d.getProperty( "user" ) );
      String pw = d.getProperty( "password" );
      c.put( "passwordSaved", pw != null && !pw.isEmpty() );
      return c;
    }
    return c.put( "kind", "other" ).put( "class", p == null ? null : p.getClass().getName() );
  }

  /** A URL with its secrets masked: password-like options and user:password@. */
  static String redact( String url ) {
    if ( url == null ) {
      return null;
    }
    String s = USERINFO.matcher( url ).replaceAll( "$1" + Matcher.quoteReplacement( HIDDEN ) + "$3" );
    // Oracle's thin and OCI URLs carry user/password@host (RD-3.6 review)
    s = ORACLE_CREDENTIALS.matcher( s ).replaceAll( "$1$2/" + Matcher.quoteReplacement( HIDDEN ) + "@" );
    StringBuilder out = new StringBuilder();
    Matcher m = Pattern.compile( "([?;&(])([^=?;&()]*)=([^?;&()]*)" ).matcher( s );
    int last = 0;
    while ( m.find() ) {
      out.append( s, last, m.start() );
      boolean secret = SECRET_KEY.matcher( m.group( 2 ) ).matches();
      out.append( m.group( 1 ) ).append( m.group( 2 ) ).append( '=' ).append( secret ? HIDDEN : m.group( 3 ) );
      last = m.end();
    }
    out.append( s.substring( last ) );
    return out.toString();
  }

  /** Applies a stored SQL source's edits (after its queries were added, renamed or deleted). */
  static int apply( AbstractReportDefinition report, String id, SQLReportDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return 0;
    }
    int changes = 0;
    String where = id + ": " + "SQL data source";
    if ( !Objects.equals( before.path( "globalScript" ), after.path( "globalScript" ) ) ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
    }
    JsonNode bc = before.path( "connection" );
    JsonNode ac = after.path( "connection" );
    if ( !Objects.equals( bc, ac ) ) {
      df.setConnectionProvider( provider( where, df.getConnectionProvider(), bc, ac ) );
      changes++;
    }
    // scripts: a query keeps its own; none can be added or changed
    JsonNode as = after.path( "scripts" );
    for ( String q : df.getQueryNames() ) {
      String now = as.path( q ).isTextual() ? as.get( q ).asText() : null;
      String had = df.getScript( q ) == null || df.getScript( q ).isBlank() ? null : df.getScriptingLanguage( q ) == null ? "script" : df.getScriptingLanguage( q );
      if ( !Objects.equals( now, had ) ) {
        throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
      }
    }
    changes += texts( report, where, df, after.path( "texts" ) );
    return changes;
  }

  /** A new SQL data source (from the SQL editor): its connection and queries, under the same rules. */
  static SQLReportDataFactory create( AbstractReportDefinition report, String id, JsonNode a ) {
    String where = id + ": new SQL data source";
    JsonNode sql = a.path( "sql" );
    if ( sql.has( "globalScript" ) && !sql.get( "globalScript" ).isNull() || sql.path( "scripts" ).size() > 0 ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set on the web" );
    }
    SQLReportDataFactory df = new SQLReportDataFactory( provider( where, null, F.objectNode(), sql.path( "connection" ) ) );
    for ( JsonNode q : a.path( "queries" ) ) {
      ReportData.name( q.asText(), where );
      df.setQuery( q.asText(), "" );
    }
    texts( report, where, df, sql.path( "texts" ) );
    return df;
  }

  private static int texts( AbstractReportDefinition report, String where, SQLReportDataFactory df, JsonNode texts ) {
    int changes = 0;
    for ( String q : df.getQueryNames() ) {
      JsonNode t = texts.get( q );
      if ( t == null || t.isNull() ) {
        continue;
      }
      if ( !t.isTextual() ) {
        throw new DocumentApplier.Refused( where + ": a query's text must be text" );
      }
      String text = t.asText();
      if ( Objects.equals( text, df.getQuery( q ) ) ) {
        continue;
      }
      mayWrite( where );
      if ( text.length() > MAX_TEXT ) {
        throw new DocumentApplier.Refused( where + ": a query is at most " + MAX_TEXT + " characters" );
      }
      String why = runnable( df );
      if ( why != null ) {
        throw new DocumentApplier.Refused( where + ": " + why );
      }
      guard( where + ": query " + q, text, report );
      df.setQuery( q, text, df.getScriptingLanguage( q ), df.getScript( q ) );
      changes++;
    }
    return changes;
  }

  /** The query guard (CWBA-104) for authors who aren't administrators: one SELECT, ${…} only for the report's parameters. */
  static void guard( String where, String text, AbstractReportDefinition report ) {
    Set<String> params = new LinkedHashSet<>();
    MasterReport m = report instanceof MasterReport ? (MasterReport) report
      : report.getMasterReport() instanceof MasterReport ? (MasterReport) report.getMasterReport() : null;
    if ( m != null && m.getParameterDefinition() != null ) {
      for ( ParameterDefinitionEntry p : m.getParameterDefinition().getParameterDefinitions() ) {
        params.add( p.getName() );
      }
    }
    guard( where, text, params );
  }

  static void guard( String where, String text, Set<String> params ) {
    if ( Boolean.TRUE.equals( ConnectionRules.admin.get() ) || text.isBlank() ) {
      return;
    }
    try {
      QueryGuard.checkSql( text, params );
    } catch ( Json.BadRequest e ) {
      throw new DocumentApplier.Refused( where + ": " + e.getMessage() );
    }
  }

  /** Why queries written on the web may not run on this source's connection, or null. */
  static String runnable( SQLReportDataFactory df ) {
    ConnectionProvider p = df.getConnectionProvider();
    String jndi = p instanceof PentahoJndiDatasourceConnectionProvider ? ( (PentahoJndiDatasourceConnectionProvider) p ).getJndiName()
      : p instanceof JndiConnectionProvider ? ( (JndiConnectionProvider) p ).getConnectionPath() : null;
    if ( jndi != null ) {
      return ConnectionRules.approvedJndi.test( jndi ) ? null
        : "the connection " + jndi + " isn't approved for report queries; an administrator approves connections (Manage report data sources)";
    }
    if ( p instanceof DriverConnectionProvider ) {
      return ConnectionRules.runReason( df );
    }
    return "queries on this kind of connection are edited in Report Designer";
  }

  static void mayWrite( String where ) {
    if ( !Boolean.TRUE.equals( ConnectionRules.mayWriteQueries.get() ) ) {
      throw new DocumentApplier.Refused( where + ": writing report queries needs the Write Report Queries permission" );
    }
  }

  private static ConnectionProvider provider( String where, ConnectionProvider stored, JsonNode before, JsonNode after ) {
    mayWrite( where );
    String kind = after.path( "kind" ).asText( "" );
    if ( "jndi".equals( kind ) ) {
      String name = after.path( "name" ).asText( "" ).trim();
      if ( name.isEmpty() || name.length() > 200 || !ConnectionRules.approvedJndi.test( name ) ) {
        throw new DocumentApplier.Refused( where + ": the connection " + name + " isn't approved for reports; an administrator approves connections" );
      }
      return new JndiConnectionProvider( name, null, null );
    }
    if ( "jdbc".equals( kind ) ) {
      DriverConnectionProvider d = new DriverConnectionProvider();
      DriverConnectionProvider old = stored instanceof DriverConnectionProvider ? (DriverConnectionProvider) stored : null;
      String url = after.path( "url" ).asText( "" ).trim();
      if ( old != null && url.equals( before.path( "url" ).asText( null ) ) ) {
        url = old.getUrl(); // unchanged: the stored URL, with its secrets
      } else if ( url.contains( HIDDEN ) ) {
        throw new DocumentApplier.Refused( where + ": type the URL's hidden part again (" + HIDDEN + ") or remove it" );
      }
      String driver = after.path( "driver" ).isTextual() && !after.get( "driver" ).asText().isBlank() ? after.get( "driver" ).asText().trim() : null;
      d.setUrl( url );
      d.setDriver( driver );
      String user = after.path( "user" ).isTextual() ? after.get( "user" ).asText() : null;
      if ( user != null && !user.isEmpty() ) {
        d.setProperty( "user", user );
      }
      // the password: replaced when one is sent, else kept (it never comes back from the browser)
      String pw = after.path( "password" ).isTextual() ? after.get( "password" ).asText()
        : old == null ? null : old.getProperty( "password" );
      if ( pw != null && !pw.isEmpty() ) {
        d.setProperty( "password", pw );
      }
      // the stored connection's other properties are kept as they were (and checked by the policy)
      if ( old != null ) {
        for ( String k : old.getPropertyNames() ) {
          if ( !"user".equals( k ) && !"password".equals( k ) ) {
            d.setProperty( k, old.getProperty( k ) );
          }
        }
      }
      Map<String, String> props = new LinkedHashMap<>();
      for ( String k : d.getPropertyNames() ) {
        props.put( k, d.getProperty( k ) );
      }
      String why = ConnectionRules.policy.get().reason( driver, url, props, Boolean.TRUE.equals( ConnectionRules.admin.get() ) );
      if ( why != null ) {
        throw new DocumentApplier.Refused( where + ": " + why );
      }
      return d;
    }
    throw new DocumentApplier.Refused( where + ": this kind of connection is edited in Report Designer" );
  }
}
