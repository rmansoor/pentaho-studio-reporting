/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Which embedded JDBC connections reports may open on the server (CWBA-298). Engine-independent (java.* only): the
 * same class and rules as the engine's (pentaho-reporting helix/11.1, classic-core's datafactory.sql.JdbcPolicy), which
 * checks every connection a report opens on the server; the web designer checks them on save and on its own runs.
 *
 * <p>Some JDBC driver URL options do more than connect: H2 {@code INIT=RUNSCRIPT}, PostgreSQL {@code socketFactory}
 * and {@code sslfactory} (class loading), MySQL {@code allowLoadLocalInfile} and {@code autoDeserialize}. A report
 * author could use them to run code or read files on the server. The policy is either:
 * <ul>
 *   <li>{@link Mode#JNDI_ONLY}: no embedded JDBC connection at all (only the server's JNDI connections); or</li>
 *   <li>{@link Mode#ALLOW_LIST} (the default): the URL's scheme is on the allow-list, the driver class (if any) is one
 *   known for that scheme, no option on the URL or in the connection's properties is on the scheme's deny-list, and
 *   no option of any driver names a class, factory, callback, interceptor or plugin.</li>
 * </ul>
 * In both modes the engine's {@code SQL_CONNECT} property (SQL statements run on connect) is refused.
 */
public final class JdbcPolicy {
  public enum Mode { JNDI_ONLY, ALLOW_LIST }

  /** Driver classes known for each scheme (the second part of jdbc:scheme:…). */
  public static final Map<String, Set<String>> DRIVERS = Map.ofEntries(
    Map.entry( "postgresql", Set.of( "org.postgresql.Driver" ) ),
    Map.entry( "mysql", Set.of( "com.mysql.cj.jdbc.Driver", "com.mysql.jdbc.Driver" ) ),
    Map.entry( "mariadb", Set.of( "org.mariadb.jdbc.Driver" ) ),
    Map.entry( "sqlserver", Set.of( "com.microsoft.sqlserver.jdbc.SQLServerDriver" ) ),
    Map.entry( "oracle", Set.of( "oracle.jdbc.OracleDriver", "oracle.jdbc.driver.OracleDriver" ) ),
    Map.entry( "db2", Set.of( "com.ibm.db2.jcc.DB2Driver" ) ),
    Map.entry( "hsqldb", Set.of( "org.hsqldb.jdbcDriver", "org.hsqldb.jdbc.JDBCDriver" ) ),
    Map.entry( "h2", Set.of( "org.h2.Driver" ) ),
    Map.entry( "snowflake", Set.of( "net.snowflake.client.jdbc.SnowflakeDriver" ) ),
    Map.entry( "redshift", Set.of( "com.amazon.redshift.jdbc.Driver", "com.amazon.redshift.jdbc42.Driver" ) ),
    Map.entry( "vertica", Set.of( "com.vertica.jdbc.Driver" ) ) );

  /** The schemes allowed by default. */
  public static final Set<String> DEFAULT_SCHEMES = DRIVERS.keySet();

  /** Options refused per scheme (case-insensitive), besides the generic class/factory/callback rule. */
  public static final Map<String, Set<String>> DENIED = Map.ofEntries(
    Map.entry( "h2", Set.of( "init", "runscript", "trace_level_file", "trace_level_system_out", "auto_server", "auto_server_port",
      "init_script", "java_object_serializer", "database_event_listener", "authenticator", "user_password_hash" ) ),
    Map.entry( "postgresql", Set.of( "socketfactory", "socketfactoryarg", "sslfactory", "sslfactoryarg", "sslhostnameverifier",
      "sslpasswordcallback", "authenticationpluginclassname", "loggerfile", "loggerlevel", "xmlfactoryfactory" ) ),
    Map.entry( "mysql", Set.of( "allowloadlocalinfile", "allowloadlocalinfileinpath", "allowurlinlocalinfile", "autodeserialize",
      "queryinterceptors", "statementinterceptors", "exceptioninterceptors", "connectionlifecycleinterceptors", "socketfactory",
      "propertiestransform", "loadbalanceexceptionchecker", "authenticationplugins", "defaultauthenticationplugin", "logger",
      "profilereventhandler", "clientinfoprovider" ) ),
    Map.entry( "mariadb", Set.of( "allowlocalinfile", "allowloadlocalinfile", "socketfactory", "credentialtype", "tlssocketfactory",
      "codecs", "geometrydefaulttype" ) ),
    Map.entry( "sqlserver", Set.of( "socketfactoryclass", "socketfactoryconstructorarg", "trustmanagerclass", "trustmanagerconstructorarg",
      "accesstokencallbackclass", "keystoreauthentication" ) ),
    Map.entry( "oracle", Set.of( "oracle.net.wallet_location", "javax.net.ssl.keystore", "javax.net.ssl.truststore" ) ),
    Map.entry( "db2", Set.of( "pluginname", "plugin", "tracefile", "tracedirectory" ) ),
    Map.entry( "hsqldb", Set.of( "hsqldb.log_data", "crypt_provider", "fileaccess_class_name", "storage_class_name", "textdb.allow_full_path" ) ),
    Map.entry( "snowflake", Set.of( "tracing", "client_config_file" ) ),
    Map.entry( "redshift", Set.of( "loglevel", "logpath", "plugin_name", "socketfactory", "sslfactory" ) ),
    Map.entry( "vertica", Set.of( "logpath", "loglevel" ) ) );

  /** Option names that name code, for any driver: classes, factories, callbacks, interceptors, plugins. */
  static final java.util.regex.Pattern CODE_OPTION = java.util.regex.Pattern.compile(
    ".*(class|classname|factory|callback|interceptor|interceptors|plugin|plugins|handler|deserializ.*)$", java.util.regex.Pattern.CASE_INSENSITIVE );

  /** The engine's property whose SQL runs when the connection opens. */
  public static final String SQL_CONNECT = "SQL_CONNECT";

  private final Mode mode;
  private final Set<String> schemes;

  public JdbcPolicy( Mode mode, Set<String> schemes ) {
    this.mode = mode == null ? Mode.ALLOW_LIST : mode;
    this.schemes = schemes == null ? DEFAULT_SCHEMES : Set.copyOf( lower( schemes ) );
  }

  /** The default for new installs: the allow-list with the deny-lists on. */
  public static JdbcPolicy defaults() {
    return new JdbcPolicy( Mode.ALLOW_LIST, DEFAULT_SCHEMES );
  }

  public Mode mode() {
    return mode;
  }

  public Set<String> schemes() {
    return schemes;
  }

  /**
   * Why an embedded JDBC connection may not be opened, or null when it may.
   *
   * @param driver     the driver class (null: found by the URL)
   * @param url        the JDBC URL
   * @param properties the connection's properties (user and password included; their values aren't looked at)
   */
  public String reason( String driver, String url, Map<String, String> properties ) {
    return reason( driver, url, properties, false );
  }

  /**
   * @param administrator whether the connection is an administrator's (review of #57: embedded H2 and HSQLDB
   *                      databases, even in memory, make their user the database's administrator, who can read server
   *                      files with FILE_READ, CSVREAD, LOAD_FILE…; only administrators may use them embedded, others
   *                      reach those engines through an administrator's approved JNDI connection)
   */
  public String reason( String driver, String url, Map<String, String> properties, boolean administrator ) {
    if ( mode == Mode.JNDI_ONLY ) {
      return "This server only allows the server's JNDI connections in reports; ask an administrator";
    }
    if ( url == null || url.isBlank() ) {
      return "The connection has no JDBC URL";
    }
    String u = url.trim();
    if ( u.chars().anyMatch( c -> c < 0x20 || c == 0x7f ) ) {
      return "The JDBC URL has control characters";
    }
    if ( !u.regionMatches( true, 0, "jdbc:", 0, 5 ) ) {
      return "A JDBC URL starts with jdbc:";
    }
    int colon = u.indexOf( ':', 5 );
    String scheme = ( colon < 0 ? u.substring( 5 ) : u.substring( 5, colon ) ).toLowerCase( Locale.ROOT );
    if ( !schemes.contains( scheme ) ) {
      return "jdbc:" + scheme + " connections aren't allowed on this server; allowed: " + String.join( ", ", new java.util.TreeSet<>( schemes ) );
    }
    if ( driver != null && !driver.isBlank() && !DRIVERS.getOrDefault( scheme, Set.of() ).contains( driver.trim() ) ) {
      return "The driver class " + driver.trim() + " isn't a known driver for jdbc:" + scheme;
    }
    Map<String, String> options = new LinkedHashMap<>( options( scheme, u ) );
    if ( properties != null ) {
      for ( Map.Entry<String, String> e : properties.entrySet() ) {
        if ( SQL_CONNECT.equalsIgnoreCase( e.getKey() ) && e.getValue() != null && !e.getValue().isBlank() ) {
          return "Running SQL when a connection opens (SQL_CONNECT) isn't allowed";
        }
        options.put( e.getKey(), e.getValue() );
      }
    }
    Set<String> denied = DENIED.getOrDefault( scheme, Set.of() );
    for ( String key : options.keySet() ) {
      String k = key.trim().toLowerCase( Locale.ROOT );
      if ( k.equals( "user" ) || k.equals( "password" ) || k.equals( "::pentaho-reporting::name" ) ) {
        continue;
      }
      if ( denied.contains( k ) || CODE_OPTION.matcher( k ).matches() ) {
        return "The connection option " + key.trim() + " isn't allowed for jdbc:" + scheme + " (it can run code or read files on the server)";
      }
    }
    // H2: the database path must not open files outside the server's own (only in-memory and tcp databases)
    if ( "h2".equals( scheme ) ) {
      String rest = colon < 0 ? "" : u.substring( colon + 1 ).toLowerCase( Locale.ROOT );
      if ( !( rest.startsWith( "mem:" ) || rest.startsWith( "tcp:" ) || rest.startsWith( "ssl:" ) ) ) {
        return "jdbc:h2 connections must be to an H2 server (tcp: or ssl:) or in memory (mem:)";
      }
      if ( !administrator && !( rest.startsWith( "tcp:" ) || rest.startsWith( "ssl:" ) ) ) {
        return "Embedded H2 databases (mem:) are for administrators: their user can read server files; use an approved JNDI connection";
      }
    }
    if ( "hsqldb".equals( scheme ) ) {
      String rest = colon < 0 ? "" : u.substring( colon + 1 ).toLowerCase( Locale.ROOT );
      if ( !( rest.startsWith( "hsql:" ) || rest.startsWith( "hsqls:" ) || rest.startsWith( "http:" ) || rest.startsWith( "https:" ) || rest.startsWith( "mem:" ) ) ) {
        return "jdbc:hsqldb connections must be to an HSQLDB server (hsql:, hsqls:, http:, https:) or in memory (mem:)";
      }
      if ( !administrator && rest.startsWith( "mem:" ) ) {
        return "Embedded HSQLDB databases (mem:) are for administrators: their user can read server files; use an approved JNDI connection";
      }
    }
    return null;
  }

  /** Driver classes known for olap4j URLs (jdbc:mondrian:, jdbc:xmla:). */
  public static final Map<String, Set<String>> OLAP_DRIVERS = Map.of(
    "mondrian", Set.of( "mondrian.olap4j.MondrianOlap4jDriver" ),
    "xmla", Set.of( "org.olap4j.driver.xmla.XmlaOlap4jDriver" ) );

  /**
   * Why an olap4j connection may not be opened, or null (the olap4j data sources' embedded connections). Mondrian:
   * its inner JDBC connection (Jdbc=, JdbcDrivers=) follows {@link #reason}; options naming classes (for example
   * DynamicSchemaProcessor, DataSourceChangeListener) are refused, and the catalog may not be a server file. XMLA:
   * an http(s) server.
   */
  public String olapReason( String driver, String url, Map<String, String> properties, boolean administrator ) {
    if ( mode == Mode.JNDI_ONLY ) {
      return "This server only allows the server's JNDI connections in reports; ask an administrator";
    }
    if ( url == null || !url.trim().regionMatches( true, 0, "jdbc:", 0, 5 ) ) {
      return "An olap4j URL starts with jdbc:";
    }
    String u = url.trim();
    if ( u.chars().anyMatch( c -> c < 0x20 || c == 0x7f ) ) {
      return "The olap4j URL has control characters";
    }
    int colon = u.indexOf( ':', 5 );
    String scheme = ( colon < 0 ? u.substring( 5 ) : u.substring( 5, colon ) ).toLowerCase( Locale.ROOT );
    if ( !OLAP_DRIVERS.containsKey( scheme ) ) {
      return "jdbc:" + scheme + " olap4j connections aren't allowed; allowed: jdbc:mondrian, jdbc:xmla";
    }
    if ( driver != null && !driver.isBlank() && !OLAP_DRIVERS.get( scheme ).contains( driver.trim() ) ) {
      return "The driver class " + driver.trim() + " isn't a known driver for jdbc:" + scheme;
    }
    // jdbc:mondrian:Jdbc=…;Catalog=…;…  (values may be quoted: Jdbc='jdbc:…;x=y')
    Map<String, String> options = new LinkedHashMap<>();
    String rest = colon < 0 ? "" : u.substring( colon + 1 );
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "([^=;]+)=('(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"|[^;]*)" ).matcher( rest );
    while ( m.find() ) {
      String v = m.group( 2 );
      if ( v.length() >= 2 && ( v.startsWith( "'" ) || v.startsWith( "\"" ) ) ) {
        v = v.substring( 1, v.length() - 1 ).replace( v.substring( 0, 1 ) + v.substring( 0, 1 ), v.substring( 0, 1 ) );
      }
      options.put( decode( m.group( 1 ).trim() ), v );
    }
    if ( properties != null ) {
      properties.forEach( options::put );
    }
    for ( Map.Entry<String, String> e : options.entrySet() ) {
      String k = e.getKey().toLowerCase( Locale.ROOT );
      String v = e.getValue() == null ? "" : e.getValue().trim();
      if ( k.equals( "user" ) || k.equals( "password" ) || k.equals( "jdbcuser" ) || k.equals( "jdbcpassword" ) || k.startsWith( "::" ) ) {
        continue;
      }
      if ( SQL_CONNECT.equalsIgnoreCase( e.getKey() ) && !v.isEmpty() ) {
        return "Running SQL when a connection opens (SQL_CONNECT) isn't allowed";
      }
      if ( CODE_OPTION.matcher( k ).matches() || k.endsWith( "processor" ) || k.endsWith( "listener" ) || k.equals( "jdbcdrivers" ) && !knownDrivers( v ) ) {
        return "The connection option " + e.getKey() + " isn't allowed for jdbc:" + scheme + " (it loads code on the server)";
      }
      if ( k.equals( "catalog" ) && ( v.regionMatches( true, 0, "file:", 0, 5 ) || v.startsWith( "/" ) || v.startsWith( "\\" ) || v.contains( ".." ) || v.matches( "^[A-Za-z]:.*" ) ) ) {
        return "The catalog can't be a file on the server; use a published Mondrian schema";
      }
      if ( k.equals( "jdbc" ) ) {
        String inner = reason( null, v, Map.of(), administrator );
        if ( inner != null ) {
          return "The Mondrian connection's database: " + inner;
        }
      }
      if ( "xmla".equals( scheme ) && k.equals( "server" ) && !( v.regionMatches( true, 0, "http://", 0, 7 ) || v.regionMatches( true, 0, "https://", 0, 8 ) ) ) {
        return "An XMLA server is an http or https address";
      }
    }
    return null;
  }

  private static boolean knownDrivers( String list ) {
    Set<String> known = new java.util.HashSet<>();
    DRIVERS.values().forEach( known::addAll );
    for ( String d : list.split( "," ) ) {
      if ( !d.isBlank() && !known.contains( d.trim() ) ) {
        return false;
      }
    }
    return true;
  }

  /** The options written on a URL: ?a=b&c=d, ;a=b;c=d (H2, SQL Server, HSQLDB, DB2), each name URL-decoded. */
  static Map<String, String> options( String scheme, String url ) {
    Map<String, String> out = new LinkedHashMap<>();
    List<String> parts = new ArrayList<>();
    int q = url.indexOf( '?' );
    if ( q >= 0 ) {
      for ( String p : url.substring( q + 1 ).split( "[&;]" ) ) {
        parts.add( p );
      }
    }
    String head = q >= 0 ? url.substring( 0, q ) : url;
    String[] semi = head.split( ";" );
    for ( int i = 1; i < semi.length; i++ ) {
      parts.add( semi[ i ] );
    }
    // Oracle and others: (KEY=VALUE) descriptors; the names are checked as options too
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "\\(\\s*([A-Za-z0-9_.]+)\\s*=" ).matcher( head );
    while ( m.find() ) {
      parts.add( m.group( 1 ) + "=" );
    }
    for ( String p : parts ) {
      if ( p.isBlank() ) {
        continue;
      }
      int eq = p.indexOf( '=' );
      String k = decode( eq < 0 ? p : p.substring( 0, eq ) );
      String v = eq < 0 ? "" : decode( p.substring( eq + 1 ) );
      out.put( k, v );
    }
    return out;
  }

  private static String decode( String s ) {
    try {
      // decoded twice: %2549 is %49 is I
      return URLDecoder.decode( URLDecoder.decode( s, StandardCharsets.UTF_8 ), StandardCharsets.UTF_8 );
    } catch ( IllegalArgumentException e ) {
      return s;
    }
  }

  private static List<String> lower( Set<String> s ) {
    List<String> out = new ArrayList<>();
    for ( String x : s ) {
      out.add( x.trim().toLowerCase( Locale.ROOT ) );
    }
    return out;
  }
}
