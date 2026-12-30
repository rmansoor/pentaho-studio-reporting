/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.pentaho.studio.util.Json;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds Pentaho Metadata (MQL / libformula) constraint formulas from a structured filter.
 * Values are always emitted as literals, never spliced as formula text, so filter
 * input from the browser cannot inject formula functions.
 */
public final class MqlFormula {
  private static final Pattern NUMBER = Pattern.compile( "-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?" );
  private static final Pattern DATE = Pattern.compile( "\\d{4}-\\d{2}-\\d{2}" );
  /**
   * Category / column ids inside an MQL reference [category.column]. Wizard-made models use the
   * display name as category id ("UI sales"), so spaces and other characters are allowed; only the
   * characters that would end or split the reference, quotes and control characters are refused.
   */
  private static final Pattern ID = Pattern.compile( "[^\\[\\]\\.\"\\p{Cntrl}]+" );

  public enum Kind { STRING, NUMERIC, DATE, BOOLEAN }

  private MqlFormula() {
  }

  public static String ref( String categoryId, String columnId ) {
    if ( !ID.matcher( categoryId ).matches() || !ID.matcher( columnId ).matches() ) {
      throw new Json.BadRequest( "Illegal column reference" );
    }
    return "[" + categoryId + "." + columnId + "]";
  }

  /**
   * A reference to an aggregated value, {@code [cat.col.SUM]} (CWBA-175). A condition on it filters groups, not rows:
   * the metadata layer puts it in SQL HAVING, with the query grouped by the other selected columns.
   */
  public static String ref( String categoryId, String columnId, String aggregation ) {
    return ref( categoryId, columnId, aggregation, false );
  }

  /** @param nameNone whether NONE is written out ({@code [cat.col.NONE]}, each row's value: CWBA-529) or left off */
  public static String ref( String categoryId, String columnId, String aggregation, boolean nameNone ) {
    String plain = ref( categoryId, columnId );
    if ( aggregation == null || "NONE".equals( aggregation ) && !nameNone ) {
      return plain;
    }
    return plain.substring( 0, plain.length() - 1 ) + "." + aggregation + "]";
  }

  /** A real calendar date (2024-02-30 is not). */
  public static boolean validDate( String d ) {
    try {
      java.time.LocalDate.parse( d, java.time.format.DateTimeFormatter.ofPattern( "uuuu-MM-dd" )
        .withResolverStyle( java.time.format.ResolverStyle.STRICT ) );
      return true;
    } catch ( java.time.format.DateTimeParseException e ) {
      return false;
    }
  }

  static String literal( String v, Kind kind ) {
    if ( v == null ) {
      throw new Json.BadRequest( "Filter value must not be null" );
    }
    switch ( kind ) {
      case NUMERIC:
        if ( !NUMBER.matcher( v.trim() ).matches() ) {
          throw new Json.BadRequest( "Not a number: " + v );
        }
        return v.trim();
      case DATE:
        String d = v.length() >= 10 ? v.substring( 0, 10 ) : v;
        if ( !DATE.matcher( d ).matches() || !validDate( d ) ) {
          throw new Json.BadRequest( "Not a valid date (yyyy-mm-dd): " + v );
        }
        return "DATEVALUE(\"" + d + "\")";
      case BOOLEAN:
        return Boolean.parseBoolean( v ) ? "TRUE()" : "FALSE()";
      default:
        return "\"" + v.replace( "\"", "\"\"" ) + "\"";
    }
  }

  private static final Pattern PARAM = Pattern.compile( "[A-Za-z_][A-Za-z0-9_\\-]{0,63}" );

  /**
   * Formula that reads its values from an MQL parameter ({@code [param:name]}) instead of literals, so a
   * compiled PRD report can prompt for them. Returns null for operators that can't take a parameter
   * (BETWEEN, text matching, null checks); callers then fall back to {@link #build}.
   */
  public static String buildParam( String ref, String op, String param ) {
    if ( param == null || !PARAM.matcher( param ).matches() ) {
      return null;
    }
    String p = "[param:" + param + "]";
    switch ( op == null ? "EQUAL" : op.toUpperCase( Locale.ROOT ) ) {
      case "EQUAL":
      case "IN":
        return "IN(" + ref + ";" + p + ")";
      case "NOT_EQUAL":
      case "NOT_IN":
        return "NOT(IN(" + ref + ";" + p + "))";
      case "GT":
        return ref + " > " + p;
      case "GTE":
        return ref + " >= " + p;
      case "LT":
        return ref + " < " + p;
      case "LTE":
        return ref + " <= " + p;
      default:
        return null;
    }
  }

  /** True for operators whose parameter takes several values. */
  public static boolean multiValued( String op ) {
    String o = op == null ? "" : op.toUpperCase( Locale.ROOT );
    return o.equals( "IN" ) || o.equals( "NOT_IN" ) || o.equals( "EQUAL" ) || o.equals( "NOT_EQUAL" );
  }

  /** @return formula, e.g. IN([BC_ORDERS.STATUS];"Shipped";"On Hold") */
  public static String build( String ref, String op, List<String> values, Kind kind ) {
    String o = op == null ? "EQUAL" : op.toUpperCase( Locale.ROOT );
    switch ( o ) {
      case "IS_NULL":
        return "ISNA(" + ref + ")";
      case "NOT_NULL":
        return "NOT(ISNA(" + ref + "))";
      default:
        break;
    }
    if ( values == null || values.isEmpty() ) {
      throw new Json.BadRequest( "Operator " + o + " requires at least one value" );
    }
    String first = literal( values.get( 0 ), kind );
    switch ( o ) {
      case "EQUAL":
      case "IN":
        if ( values.size() == 1 ) {
          return ref + " = " + first;
        }
        return "IN(" + ref + ";" + values.stream().map( v -> literal( v, kind ) ).collect( Collectors.joining( ";" ) ) + ")";
      case "NOT_EQUAL":
      case "NOT_IN":
        if ( values.size() == 1 ) {
          return ref + " <> " + first;
        }
        return "NOT(IN(" + ref + ";" + values.stream().map( v -> literal( v, kind ) ).collect( Collectors.joining( ";" ) )
          + "))";
      case "GT":
        return ref + " > " + first;
      case "GTE":
        return ref + " >= " + first;
      case "LT":
        return ref + " < " + first;
      case "LTE":
        return ref + " <= " + first;
      case "BETWEEN":
        if ( values.size() < 2 ) {
          throw new Json.BadRequest( "BETWEEN requires two values" );
        }
        return "AND(" + ref + " >= " + first + ";" + ref + " <= " + literal( values.get( 1 ), kind ) + ")";
      case "CONTAINS":
        return "CONTAINS(" + ref + ";" + literal( values.get( 0 ), Kind.STRING ) + ")";
      case "NOT_CONTAINS":
        return "NOT(CONTAINS(" + ref + ";" + literal( values.get( 0 ), Kind.STRING ) + "))";
      case "BEGINS_WITH":
        return "BEGINSWITH(" + ref + ";" + literal( values.get( 0 ), Kind.STRING ) + ")";
      case "ENDS_WITH":
        return "ENDSWITH(" + ref + ";" + literal( values.get( 0 ), Kind.STRING ) + ")";
      default:
        throw new Json.BadRequest( "Unsupported operator " + o );
    }
  }
}
