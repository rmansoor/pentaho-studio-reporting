/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.sql.SqlRules;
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
 *   <li>SQL: the rules every Studio plugin shares ({@link SqlRules}, CWBA-334): one statement that reads (SELECT or
 *   WITH ... SELECT); no statement separators, no comments that could hide a second statement, nothing that writes or
 *   calls procedures, no functions that read or write server files or run commands, and no quoting databases read
 *   differently.</li>
 *   <li>MDX: one SELECT (or WITH ... SELECT) query, with no backslashes.</li>
 *   <li>Parameters: in SQL only {@code ${name}} placeholders for declared parameters, which the engine binds as JDBC
 *   parameters (a prepared statement); in MDX only Mondrian's {@code Parameter("name", ...)}, which Mondrian binds.
 *   Never text pasted into the query.</li>
 * </ul>
 * <p>The SQL check is a deny-list over the statement's text: it can't see what every function called inside a SELECT
 * does. <b>The boundary is the connection's database account</b>: approve only connections whose account is read-only
 * and can see only what everyone with the Write Report Queries permission may read. Studio also opens these
 * connections read-only ({@link org.pentaho.studio.common.sql.ReadOnlyJdbc}), with a row limit and a timeout.</p>
 */
public final class QueryGuard {
  static final int MAX_QUERY = SqlRules.MAX_SQL;
  static final int MAX_PARAMS = 20;
  static final Pattern PLACEHOLDER = Pattern.compile( "\\$\\{([^}]*)}" );
  static final Pattern NAME = Pattern.compile( "[A-Za-z_][A-Za-z0-9_]{0,63}" );
  /** Report queries as the shared rules' messages name them. */
  static final String WHAT = "report queries";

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

  /** A report's SQL: declared ${name} placeholders only, then the shared rules ({@link SqlRules}). */
  public static void checkSql( String sql, Set<String> params ) {
    String problem = SqlRules.problem( common( sql, params ), true, WHAT );
    if ( problem != null ) {
      throw new Json.BadRequest( problem );
    }
  }

  /**
   * MDX: the engine fills ${...} by text substitution, so MDX uses Mondrian's own Parameter("name", ...) instead,
   * which Mondrian binds as a typed value; every Parameter must be declared. MDX isn't SQL, so the shared SQL rules
   * don't read it; backslashes are refused as in SQL.
   */
  public static void checkMdx( String mdx, Set<String> params ) {
    if ( mdx != null && mdx.contains( "${" ) ) {
      throw new Json.BadRequest( "In MDX use Parameter(\"name\", STRING, \"default\") instead of ${name}" );
    }
    String s = common( mdx, params );
    if ( s.indexOf( '\\' ) >= 0 ) {
      throw new Json.BadRequest( "Backslashes aren't allowed in " + WHAT + ": databases disagree about what they escape." );
    }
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

  /** MDX: the query with the contents of its '...' and "..." strings blanked, so they aren't read as keywords. */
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
