package org.pentaho.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks for queries written on approved sources (CWBA-104). These checks are a safeguard, not the security boundary:
 * <ul>
 *   <li>SQL: one statement that reads (SELECT or WITH ... SELECT); no statement separators, no comments that could
 *   hide a second statement, nothing that writes or calls procedures.</li>
 *   <li>MDX: one SELECT (or WITH ... SELECT) query.</li>
 *   <li>Parameters: in SQL only {@code ${name}} placeholders for declared parameters, which the engine binds as JDBC
 *   parameters (a prepared statement); in MDX only Mondrian's {@code Parameter("name", ...)}, which Mondrian binds.
 *   Never text pasted into the query.</li>
 * </ul>
 * <p>The SQL check is a deny-list over the statement's text: it can't see what a function called inside a SELECT
 * does, and databases have functions with side effects (PostgreSQL {@code pg_sleep}, {@code dblink_exec}; H2
 * {@code CSVWRITE}; HSQLDB's file functions). <b>The boundary is the connection's database account</b>: approve only
 * connections whose account is read-only and can see only what everyone with the Write Report Queries permission may
 * read. Studio also opens these connections read-only, with a row limit and a timeout.</p>
 */
public final class QueryGuard {
  static final int MAX_QUERY = 20_000;
  static final int MAX_PARAMS = 20;
  static final Pattern PLACEHOLDER = Pattern.compile( "\\$\\{([^}]*)}" );
  static final Pattern NAME = Pattern.compile( "[A-Za-z_][A-Za-z0-9_]{0,63}" );
  private static final Pattern WRITES = Pattern.compile(
    // writes that can hide inside a SELECT / WITH statement (CTE DML, SELECT INTO, procedure calls)
    "\\b(insert|update|delete|merge|upsert|create|alter|drop|truncate|grant|revoke|call|exec|execute|copy|into|lock)\\b",
    Pattern.CASE_INSENSITIVE );

  /**
   * Database functions that read or write server files, or run commands, even inside a SELECT (review of #57): H2
   * FILE_READ / FILE_WRITE / CSVREAD / CSVWRITE / LINK_SCHEMA, HSQLDB and MySQL LOAD_FILE, PostgreSQL
   * PG_READ_FILE / PG_READ_BINARY_FILE / PG_LS_DIR / LO_IMPORT / LO_EXPORT, Oracle DBMS_JAVA / UTL_FILE, SQL Server
   * XP_CMDSHELL / OPENROWSET. Matched as identifiers followed by "(" (quoted, bracketed or schema-qualified too).
   */
  static final Pattern FILE_FUNCTIONS = Pattern.compile(
    "(?<![A-Za-z0-9_$])(file_read|file_write|csvread|csvwrite|link_schema|load_file|pg_read_file|pg_read_binary_file|pg_ls_dir|lo_import"
      + "|lo_export|dbms_java|utl_file|xp_cmdshell|openrowset)\\s*(\\.|\\()", Pattern.CASE_INSENSITIVE );

  private QueryGuard() {
  }

  /** The declared parameter names, after checking them. */
  public static Set<String> params( JsonNode source ) {
    Set<String> out = new LinkedHashSet<>();
    JsonNode ps = source.path( "params" );
    if ( ps.size() > MAX_PARAMS ) {
      throw new Json.BadRequest( "A query has at most " + MAX_PARAMS + " parameters" );
    }
    for ( JsonNode p : ps ) {
      String n = Json.required( p, "name" );
      if ( !NAME.matcher( n ).matches() ) {
        throw new Json.BadRequest( "Parameter names are letters, digits and _ (" + n + ")" );
      }
      if ( !List.of( "STRING", "NUMERIC", "DATE" ).contains( Json.text( p, "type", "STRING" ) ) ) {
        throw new Json.BadRequest( "Parameter " + n + ": type must be STRING, NUMERIC or DATE" );
      }
      if ( !out.add( n ) ) {
        throw new Json.BadRequest( "Parameter " + n + " is declared twice" );
      }
    }
    return out;
  }

  /**
   * Quoting the guard and a database could read differently (review of #57, found by the Studio Models review): MySQL
   * (default sql_mode) and PostgreSQL E'...' strings take \' as a quote inside a string, so a string can end where the
   * guard doesn't see it end ('a\'' , LOAD_FILE(...) , ''). Report queries written on the web therefore can't use a
   * backslash anywhere, PostgreSQL's E'...' and U&'...' strings, or dollar quoting ($$...$$, $tag$...$tag$); ${name}
   * placeholders are kept. Checked outside '...' strings, which with no backslash only escape a quote as ''.
   */
  static void quoting( String q, boolean sql ) {
    if ( q.indexOf( '\\' ) >= 0 ) {
      throw new Json.BadRequest( "Backslashes aren't allowed in report queries (databases disagree about what they escape)" );
    }
    if ( !sql ) {
      return;
    }
    // with no backslash, '' is the only escape: outside '...' strings, a quote may not follow E or U& (PostgreSQL
    // escape and Unicode strings), and $$ / $tag$ may not appear (dollar quoting)
    boolean in = false;
    for ( int i = 0; i < q.length(); i++ ) {
      char c = q.charAt( i );
      if ( c == '\'' ) {
        if ( in && i + 1 < q.length() && q.charAt( i + 1 ) == '\'' ) {
          i++;
          continue;
        }
        if ( !in && prefixed( q, i ) ) {
          throw new Json.BadRequest( "E'...' and U&'...' strings aren't allowed in report queries; use '...' with '' for a quote" );
        }
        in = !in;
      } else if ( !in && c == '$' && dollarQuote( q, i ) ) {
        throw new Json.BadRequest( "Dollar-quoted strings ($$...$$) aren't allowed in report queries; use '...' with '' for a quote" );
      }
    }
  }

  /** Whether the quote at i opens an E'...' or U&'...' string (the prefix not part of a longer name). */
  private static boolean prefixed( String q, int i ) {
    int p = i - 1;
    if ( p >= 0 && ( q.charAt( p ) == 'e' || q.charAt( p ) == 'E' ) ) {
      return p == 0 || !identifier( q.charAt( p - 1 ) );
    }
    if ( p >= 1 && q.charAt( p ) == '&' && ( q.charAt( p - 1 ) == 'u' || q.charAt( p - 1 ) == 'U' ) ) {
      return p == 1 || !identifier( q.charAt( p - 2 ) );
    }
    return false;
  }

  /** $$ or $tag$ at i (a ${name} placeholder isn't one). */
  private static boolean dollarQuote( String q, int i ) {
    int j = i + 1;
    while ( j < q.length() && ( Character.isLetterOrDigit( q.charAt( j ) ) || q.charAt( j ) == '_' ) ) {
      j++;
    }
    return j < q.length() && q.charAt( j ) == '$' && ( j == i + 1 || !Character.isDigit( q.charAt( i + 1 ) ) );
  }

  private static boolean identifier( char c ) {
    return Character.isLetterOrDigit( c ) || c == '_' || c == '$';
  }

  public static void checkSql( String sql, Set<String> params ) {
    String s = common( sql, params );
    quoting( s, true );
    String body = withoutStrings( s ).trim();
    if ( body.contains( ";" ) ) {
      throw new Json.BadRequest( "One statement only: remove the ';'" );
    }
    if ( body.contains( "--" ) || body.contains( "/*" ) || body.contains( "#" ) ) {
      throw new Json.BadRequest( "Comments are not allowed in report queries" );
    }
    String lower = body.toLowerCase( Locale.ROOT );
    if ( !( lower.startsWith( "select" ) || lower.startsWith( "with" ) && lower.contains( "select" ) ) ) {
      throw new Json.BadRequest( "Report queries must be a SELECT (or WITH ... SELECT)" );
    }
    // quotes, backticks and brackets around identifiers don't hide a function: "FILE_READ"(, [xp_cmdshell](
    Matcher f = FILE_FUNCTIONS.matcher( withoutLiterals( s ).replaceAll( "[\"`\\[\\]]", "" ) );
    if ( f.find() ) {
      throw new Json.BadRequest( "Report queries can't use " + f.group( 1 ).toUpperCase( Locale.ROOT ) + ": it reads or writes files or runs commands on the server" );
    }
    Matcher w = WRITES.matcher( body );
    if ( w.find() ) {
      throw new Json.BadRequest( "Report queries only read data: '" + w.group( 1 ) + "' is not allowed" );
    }
  }

  /**
   * MDX: the engine fills ${...} by text substitution, so MDX uses Mondrian's own Parameter("name", ...) instead,
   * which Mondrian binds as a typed value; every Parameter must be declared.
   */
  public static void checkMdx( String mdx, Set<String> params ) {
    if ( mdx != null && mdx.contains( "${" ) ) {
      throw new Json.BadRequest( "In MDX use Parameter(\"name\", STRING, \"default\") instead of ${name}" );
    }
    String s = common( mdx, params );
    quoting( s, false );
    Matcher pm = Pattern.compile( "(?i)Parameter\\s*\\(\\s*\"([^\"]*)\"" ).matcher( s );
    while ( pm.find() ) {
      if ( !params.contains( pm.group( 1 ) ) ) {
        throw new Json.BadRequest( "Parameter(\"" + pm.group( 1 ) + "\") is not a declared parameter" );
      }
    }
    String lower = withoutStrings( s ).trim().toLowerCase( Locale.ROOT );
    if ( !( lower.startsWith( "select" ) || lower.startsWith( "with" ) && lower.contains( "select" ) ) ) {
      throw new Json.BadRequest( "MDX queries must be a SELECT (or WITH ... SELECT)" );
    }
    if ( lower.contains( "drillthrough" ) || lower.contains( "refresh cube" ) || lower.contains( "update cube" ) ) {
      throw new Json.BadRequest( "Only SELECT queries are allowed" );
    }
  }

  private static String common( String q, Set<String> params ) {
    if ( q == null || q.isBlank() ) {
      throw new Json.BadRequest( "Enter a query" );
    }
    if ( q.length() > MAX_QUERY ) {
      throw new Json.BadRequest( "The query is too long" );
    }
    Matcher m = PLACEHOLDER.matcher( q );
    while ( m.find() ) {
      if ( !params.contains( m.group( 1 ) ) ) {
        throw new Json.BadRequest( "${" + m.group( 1 ) + "} is not a declared parameter" );
      }
    }
    return q;
  }

  /** The query with string literals blanked, so their content is not mistaken for SQL. */
  /** The query without its '...' string literals (double-quoted identifiers stay: they can name functions). */
  static String withoutLiterals( String q ) {
    StringBuilder out = new StringBuilder();
    boolean in = false;
    for ( int i = 0; i < q.length(); i++ ) {
      char c = q.charAt( i );
      if ( c == '\'' ) {
        if ( in && i + 1 < q.length() && q.charAt( i + 1 ) == '\'' ) {
          i++;
          continue;
        }
        in = !in;
        out.append( c );
      } else if ( !in ) {
        out.append( c );
      }
    }
    return out.toString();
  }

  static String withoutStrings( String q ) {
    StringBuilder out = new StringBuilder();
    boolean in = false;
    char quote = 0;
    for ( int i = 0; i < q.length(); i++ ) {
      char c = q.charAt( i );
      if ( in ) {
        if ( c == quote ) {
          if ( i + 1 < q.length() && q.charAt( i + 1 ) == quote ) {
            i++;
            continue;
          }
          in = false;
          out.append( c );
        }
        continue;
      }
      if ( c == '\'' || c == '"' ) {
        in = true;
        quote = c;
      }
      out.append( c );
    }
    if ( in ) {
      throw new Json.BadRequest( "Unclosed quote in the query" );
    }
    return out.toString();
  }
}
