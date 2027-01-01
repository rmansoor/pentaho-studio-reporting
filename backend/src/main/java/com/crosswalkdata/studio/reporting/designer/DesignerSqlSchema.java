/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.studio.util.Json;
import com.crosswalkdata.studio.reporting.sources.QueryGuard;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The SQL helper's view of a stored SQL data source (CWBA-1010): the tables and views its connection shows, with their
 * columns (names and types only, never rows), read on a read-only connection; and the checks an assistant's query must
 * pass before it is offered: the shared read-only SQL rules (for administrators too) and only tables that were listed.
 */
public final class DesignerSqlSchema {
  static final int MAX_TABLES = 300;
  static final int MAX_COLUMNS = 4_000;
  static final int TIMEOUT_SECONDS = 20;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final org.apache.commons.logging.Log LOG = org.apache.commons.logging.LogFactory.getLog( DesignerSqlSchema.class );
  private static final Pattern SOURCE_ID = Pattern.compile( "d[0-9]{1,4}" );

  private DesignerSqlSchema() {
  }

  /** Why the helper can't work on the report or source: an HTTP status and a message for the author. */
  public static final class Unavailable extends Exception {
    private static final long serialVersionUID = 1L;
    public final int status;

    Unavailable( int status, String message ) {
      super( message );
      this.status = status;
    }
  }

  /** A stored report's SQL source as the helper sees it: its tables, the report's parameters, and the checks. */
  public record Opened( JsonNode tables, List<String> parameters, java.util.function.Function<String, String> checker ) {
  }

  /**
   * The SQL source {@code sourceId} of the report saved at {@code path}, read as the signed-in user: the repository's
   * read permission, the Write Report Queries permission and an approved connection all apply, as for a test query.
   */
  public static Opened open( String path, String sourceId ) throws Exception {
    org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
      org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
    org.pentaho.platform.api.repository2.unified.RepositoryFile f = repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      throw new Unavailable( 403, "You can't open that report." );
    }
    if ( f.getFileSize() > DocumentIO.MAX_BYTES ) {
      throw new Unavailable( 413, "The report is too large to open in the web designer" );
    }
    org.pentaho.platform.api.engine.IPentahoSession session = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    MasterReport report = QuickBase.report( repo, f, session == null || session.getName() == null ? "" : session.getName(), null );
    try {
      JsonNode tables = read( report, sourceId );
      return new Opened( tables, new ArrayList<>( parameters( report ) ), sql -> problem( sql, report, tables ) );
    } catch ( SecurityException e ) {
      throw new Unavailable( 403, e.getMessage() );
    } catch ( DocumentApplier.Refused e ) {
      throw new Unavailable( 400, e.getMessage() );
    } catch ( java.sql.SQLException e ) {
      String id = java.util.UUID.randomUUID().toString().substring( 0, 8 );
      LOG.debug( "Listing the tables of " + path + " " + sourceId + " failed [" + id + "]", e );
      throw new Unavailable( 400, "The connection couldn't list its tables (error " + id + ")" );
    }
  }

  /** The stored source's SQL data factory: Refused when it isn't one, or queries written on the web can't run on it. */
  static SQLReportDataFactory source( MasterReport stored, String sourceId ) {
    if ( !Boolean.TRUE.equals( ConnectionRules.mayWriteQueries.get() ) ) {
      throw new SecurityException( "The SQL helper needs the Write Report Queries permission" );
    }
    if ( sourceId == null || !SOURCE_ID.matcher( sourceId ).matches() ) {
      throw new DocumentApplier.Refused( "source must name one of the report's data sources" );
    }
    List<DataFactory> sources;
    synchronized ( stored ) {
      sources = ReportData.sources( stored.getDataFactory() );
    }
    int i = Integer.parseInt( sourceId.substring( 1 ) );
    if ( i >= sources.size() || !( sources.get( i ) instanceof SQLReportDataFactory ) ) {
      throw new DocumentApplier.Refused( "Save the report first: the SQL helper works on a saved SQL data source" );
    }
    SQLReportDataFactory df = (SQLReportDataFactory) sources.get( i );
    String why = SqlSources.runnable( df );
    if ( why != null ) {
      throw new DocumentApplier.Refused( why.substring( 0, 1 ).toUpperCase( Locale.ROOT ) + why.substring( 1 ) );
    }
    return df;
  }

  /**
   * {@code {tables: [{name, schema, view, columns: [{name, type}]}], truncated}} of the stored source's connection, read
   * on a read-only connection within {@link #TIMEOUT_SECONDS}. Tables in the database's own system schemas are left out.
   */
  public static ObjectNode read( MasterReport stored, String sourceId ) throws Exception {
    ConnectionProvider p = ReadOnlyConnections.wrap( source( stored, sourceId ).getConnectionProvider() );
    FutureTask<ObjectNode> f = new FutureTask<>( () -> {
      try ( Connection c = p.createConnection( null, null ) ) {
        return read( c.getMetaData() );
      }
    } );
    Thread t = new Thread( f, "studio-reporting-sql-schema" );
    t.setDaemon( true );
    t.start();
    try {
      return f.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );
    } catch ( TimeoutException e ) {
      f.cancel( true );
      throw new DocumentApplier.Refused( "The database took too long to list its tables" );
    } catch ( ExecutionException e ) {
      throw e.getCause() instanceof Exception ex ? ex : e;
    }
  }

  static final Set<String> SYSTEM_SCHEMAS = Set.of( "information_schema", "pg_catalog", "sys", "mysql", "performance_schema", "system_lobs" );

  static ObjectNode read( DatabaseMetaData md ) throws Exception {
    Map<String, ObjectNode> tables = new LinkedHashMap<>();
    boolean truncated = false;
    try ( ResultSet rs = md.getTables( null, null, "%", new String[] { "TABLE", "VIEW" } ) ) {
      while ( rs.next() ) {
        String schema = rs.getString( "TABLE_SCHEM" );
        if ( schema != null && SYSTEM_SCHEMAS.contains( schema.toLowerCase( Locale.ROOT ) ) ) {
          continue;
        }
        if ( tables.size() >= MAX_TABLES ) {
          truncated = true;
          break;
        }
        String name = rs.getString( "TABLE_NAME" );
        ObjectNode t = F.objectNode().put( "name", name );
        if ( schema != null ) {
          t.put( "schema", schema );
        }
        t.put( "view", "VIEW".equalsIgnoreCase( rs.getString( "TABLE_TYPE" ) ) );
        t.putArray( "columns" );
        tables.put( key( schema, name ), t );
      }
    }
    int columns = 0;
    try ( ResultSet rs = md.getColumns( null, null, "%", "%" ) ) {
      while ( rs.next() ) {
        ObjectNode t = tables.get( key( rs.getString( "TABLE_SCHEM" ), rs.getString( "TABLE_NAME" ) ) );
        if ( t == null ) {
          continue;
        }
        if ( ++columns > MAX_COLUMNS ) {
          truncated = true;
          break;
        }
        ( (ArrayNode) t.get( "columns" ) ).addObject().put( "name", rs.getString( "COLUMN_NAME" ) ).put( "type", rs.getString( "TYPE_NAME" ) );
      }
    }
    ObjectNode out = F.objectNode();
    out.putArray( "tables" ).addAll( tables.values() );
    return out.put( "truncated", truncated );
  }

  private static String key( String schema, String name ) {
    return ( schema == null ? "" : schema ) + "\u0000" + name;
  }

  /** The report's parameter names, which a query may use as ${name}. */
  static Set<String> parameters( MasterReport stored ) {
    Set<String> out = new LinkedHashSet<>();
    synchronized ( stored ) {
      if ( stored.getParameterDefinition() != null ) {
        for ( ParameterDefinitionEntry e : stored.getParameterDefinition().getParameterDefinitions() ) {
          out.add( e.getName() );
        }
      }
    }
    return out;
  }

  /**
   * Why an assistant's query can't be offered, or null: it must pass the shared read-only rules with the report's
   * parameters (administrators too: the query comes from a language model), and name only tables of the schema.
   */
  public static String problem( String sql, MasterReport stored, JsonNode schema ) {
    return problem( sql, parameters( stored ), schema );
  }

  /** {@link #problem(String, MasterReport, JsonNode)} with the report's parameter names. */
  public static String problem( String sql, Set<String> parameters, JsonNode schema ) {
    try {
      QueryGuard.checkSql( sql, parameters );
    } catch ( Json.BadRequest e ) {
      return e.getMessage();
    }
    List<String> unknown = unknownTables( sql, schema );
    return unknown.isEmpty() ? null : "Not a table of this connection: " + String.join( ", ", unknown );
  }

  private static final Pattern NOISE = Pattern.compile( "'(?:[^']|'')*'|--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL );
  private static final String IDENT = "(?:\"[^\"]+\"|`[^`]+`|\\[[^\\]]+]|[A-Za-z_][A-Za-z0-9_$#]*)";
  private static final Pattern FROM = Pattern.compile( "(?i)\\b(?:from|join)\\s+(" + IDENT + "(?:\\s*\\.\\s*" + IDENT + "){0,2})" );
  private static final Pattern NEXT = Pattern.compile( "(?i)\\G(?:\\s+(?:as\\s+)?(?!(?:where|join|inner|left|right|full|cross|on|group|order|having|union|limit|natural|outer|using|fetch|offset)\\b)" + IDENT + ")?\\s*,\\s*(" + IDENT + "(?:\\s*\\.\\s*" + IDENT + "){0,2})" );
  private static final Pattern CTE = Pattern.compile( "(?i)(?:\\bwith(?:\\s+recursive)?|,)\\s*(" + IDENT + ")\\s*(?:\\([^)]*\\)\\s*)?as\\s*\\(" );

  /** The tables the query names after FROM or JOIN (and in a FROM's comma list) that the schema doesn't list. */
  static List<String> unknownTables( String sql, JsonNode schema ) {
    String s = NOISE.matcher( sql ).replaceAll( " " );
    Set<String> ctes = new LinkedHashSet<>();
    Matcher cm = CTE.matcher( s );
    while ( cm.find() ) {
      ctes.add( bare( cm.group( 1 ) ) );
    }
    boolean[] inFunction = inFunction( s );
    List<String> named = new ArrayList<>();
    Matcher m = FROM.matcher( s );
    while ( m.find() ) {
      if ( inFunction[ m.start() ] ) {
        continue; // CWBA-1453: EXTRACT(MONTH FROM d), TRIM(x FROM y), SUBSTRING(s FROM 2)…: not a table
      }
      named.add( m.group( 1 ) );
      Matcher n = NEXT.matcher( s );
      int at = m.end();
      while ( n.find( at ) ) {
        named.add( n.group( 1 ) );
        at = n.end();
      }
    }
    List<String> unknown = new ArrayList<>();
    for ( String ref : named ) {
      String[] parts = ref.split( "\\s*\\.\\s*" );
      String table = bare( parts[ parts.length - 1 ] );
      String schemaName = parts.length > 1 ? bare( parts[ parts.length - 2 ] ) : null;
      if ( schemaName == null && ctes.contains( table ) ) {
        continue;
      }
      if ( !listed( schema, schemaName, table ) && !unknown.contains( ref ) ) {
        unknown.add( ref );
      }
    }
    return unknown;
  }

  /** Words before "(" that open a group or a subquery, not a function's arguments. */
  private static final Set<String> NOT_FUNCTIONS = Set.of( "from", "join", "as", "in", "exists", "on", "and", "or", "not", "where",
    "select", "with", "lateral", "any", "all", "some", "union", "intersect", "except", "minus", "having", "when", "then", "else",
    "by", "values", "using", "is", "like", "between", "case", "distinct", "recursive" );
  private static final Pattern QUERY_START = Pattern.compile( "(?i)\\s*(?:select|with)\\b" );

  /**
   * CWBA-1453: for each position of {@code s} (strings and comments already blanked), whether it is inside a function's
   * parentheses with no subquery in between. A "(" right after a word that isn't a keyword opens a function's arguments,
   * unless what follows is a SELECT or WITH; quoted names are skipped, so a "(" in them doesn't count.
   */
  static boolean[] inFunction( String s ) {
    boolean[] out = new boolean[ s.length() + 1 ];
    java.util.ArrayDeque<Boolean> open = new java.util.ArrayDeque<>();
    boolean hidden = false;
    for ( int i = 0; i < s.length(); i++ ) {
      char c = s.charAt( i );
      if ( c == '"' || c == '`' || c == '[' ) {
        int end = s.indexOf( c == '[' ? ']' : c, i + 1 );
        int to = end < 0 ? s.length() - 1 : end;
        for ( int j = i; j <= to; j++ ) {
          out[ j ] = hidden;
        }
        i = to;
        continue;
      }
      if ( c == '(' ) {
        open.push( hidden );
        hidden = !QUERY_START.matcher( s ).region( i + 1, s.length() ).lookingAt() && ( hidden || afterFunctionName( s, i ) );
      } else if ( c == ')' && !open.isEmpty() ) {
        out[ i ] = hidden;
        hidden = open.pop();
        continue;
      }
      out[ i ] = hidden;
    }
    out[ s.length() ] = hidden;
    return out;
  }

  private static boolean afterFunctionName( String s, int paren ) {
    int end = paren;
    while ( end > 0 && Character.isWhitespace( s.charAt( end - 1 ) ) ) {
      end--;
    }
    int start = end;
    while ( start > 0 && ( Character.isLetterOrDigit( s.charAt( start - 1 ) ) || s.charAt( start - 1 ) == '_' || s.charAt( start - 1 ) == '$' ) ) {
      start--;
    }
    return start < end && !Character.isDigit( s.charAt( start ) ) && !NOT_FUNCTIONS.contains( s.substring( start, end ).toLowerCase( Locale.ROOT ) );
  }

  private static boolean listed( JsonNode schema, String schemaName, String table ) {
    for ( JsonNode t : schema.path( "tables" ) ) {
      if ( Json.text( t, "name", "" ).equalsIgnoreCase( table )
        && ( schemaName == null || Json.text( t, "schema", "" ).equalsIgnoreCase( schemaName ) ) ) {
        return true;
      }
    }
    return false;
  }

  private static String bare( String ident ) {
    String i = ident.trim();
    if ( i.length() > 1 && ( i.charAt( 0 ) == '"' || i.charAt( 0 ) == '`' || i.charAt( 0 ) == '[' ) ) {
      i = i.substring( 1, i.length() - 1 );
    }
    return i.toLowerCase( Locale.ROOT );
  }
}
