/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.FormulaFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemPercentageFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.libraries.formula.DefaultFormulaContext;
import org.pentaho.reporting.libraries.formula.ErrorValue;
import org.pentaho.reporting.libraries.formula.Formula;
import org.pentaho.reporting.libraries.formula.FormulaContext;
import org.pentaho.reporting.libraries.formula.function.FunctionCategory;
import org.pentaho.reporting.libraries.formula.function.FunctionDescription;
import org.pentaho.reporting.libraries.formula.function.FunctionRegistry;
import org.pentaho.reporting.libraries.formula.lvalues.ContextLookup;
import org.pentaho.reporting.libraries.formula.lvalues.LValue;
import org.pentaho.reporting.libraries.formula.lvalues.ParsePosition;
import org.pentaho.reporting.libraries.formula.parser.FormulaParseException;
import org.pentaho.reporting.libraries.formula.parser.ParseException;
import org.pentaho.reporting.libraries.formula.parser.Token;
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;

/**
 * Calculated columns (CWBA-96): report columns whose values are computed instead of read from the Metadata query.
 * A column is calculated when it has {@code calc}:
 * <pre>
 * {"kind": "formula", "formula": "([BC_ORDERDETAILS_TOTAL] - [BC_COST]) / [BC_ORDERDETAILS_TOTAL]"}
 * {"kind": "pctTotal", "source": "BC_ORDERDETAILS_TOTAL"}          // share of the report total
 * {"kind": "pctGroup", "source": "...", "level": 1}               // share of that group's total (0 = outermost)
 * {"kind": "running",  "source": "...", "level": -1}              // running total; resets at that group, -1 never
 * {"kind": "rank",     "source": "...", "dir": "desc"}            // rank within the innermost group
 * {"kind": "diffPrev", "source": "..."}                           // minus the previous row's value, per innermost group
 * </pre>
 * The column's {@code column} is its field name (unique, {@code calc_...}); formulas are OpenFormula and reference
 * query fields and other calculated columns as {@code [name]}.
 *
 * <p>The same definitions compile to standard engine expressions (so a .prpt stays live in Report Designer) and are
 * evaluated here in Java for the editor's live table, dashboards and data checks; both follow the rows in query
 * order. Rank needs the rows sorted by its source within the innermost group: {@link #withRankSort} adds that sort to
 * the query. Rank and difference from the previous row use one row-latched state formula ({@code <name>_state}), as
 * the engine evaluates functions several times per row.</p>
 *
 * <p>An invalid definition (bad formula, unknown field, cycle) is reported with its position and the column is left
 * out, along with columns that depend on it; the rest of the report still runs.</p>
 */
public final class CalcColumns {
  static final List<String> KINDS = List.of( "formula", "pctTotal", "pctGroup", "running", "rank", "diffPrev" );
  static final String ROW = "studio_calc_row";
  static final int MAX_CALCS = 50;
  public static final int MAX_FORMULA = 4000;

  private CalcColumns() {
  }

  public static boolean isCalc( JsonNode column ) {
    return column.path( "calc" ).isObject();
  }

  /** A checked calculated column. */
  public static final class Calc {
    final JsonNode column;
    final String id;
    final String name;
    final String kind;
    final String formula; // formula kind: without the leading '='
    final String source;
    final int level;
    final boolean desc;
    final Set<String> deps = new LinkedHashSet<>();

    Calc( JsonNode column ) {
      this.column = column;
      this.id = Json.text( column, "id", "" );
      this.name = Json.required( column, "column" );
      JsonNode c = column.path( "calc" );
      this.kind = Json.text( c, "kind", "formula" );
      String f = Json.text( c, "formula", "" ).trim();
      this.formula = f.startsWith( "=" ) ? f.substring( 1 ).trim() : f;
      this.source = Json.text( c, "source", null );
      this.level = c.path( "level" ).asInt( Integer.MIN_VALUE );
      this.desc = !"asc".equals( Json.text( c, "dir", "desc" ) );
    }
  }

  /** The valid calculated columns in evaluation order, and the errors of the others (by column id). */
  public static final class Plan {
    public final List<Calc> ordered = new ArrayList<>();
    final Map<String, Map<String, Object>> errors = new LinkedHashMap<>();
    final Set<String> invalid = new HashSet<>();
    final List<String> fields;
    final List<String> groups = new ArrayList<>();

    Plan( List<String> fields ) {
      this.fields = fields;
    }

    public boolean isEmpty() {
      return ordered.isEmpty();
    }

    /** False for a calculated column that is left out (invalid). */
    public boolean keeps( JsonNode column ) {
      return !isCalc( column ) || !invalid.contains( Json.text( column, "column", "" ) );
    }

    public Calc get( String name ) {
      return ordered.stream().filter( c -> c.name.equals( name ) ).findFirst().orElse( null );
    }
  }

  /** The query's field names, in row order (group fields first). */
  static List<String> fields( JsonNode query ) {
    List<String> out = new ArrayList<>();
    query.path( "columns" ).forEach( c -> out.add( Json.text( c, "column", "" ) ) );
    return out;
  }

  public static Plan plan( JsonNode file ) {
    return plan( file, fields( file.path( "exec" ).path( "query" ) ) );
  }

  /** Every field a report element may use: the query's fields and the valid calculated columns. */
  static java.util.Set<String> allFields( JsonNode file ) {
    Plan p = plan( file );
    java.util.Set<String> out = new java.util.HashSet<>( p.fields );
    p.ordered.forEach( c -> out.add( c.name ) );
    return out;
  }

  static Plan plan( JsonNode file, List<String> fields ) {
    Plan p = new Plan( fields );
    file.path( "groups" ).forEach( g -> p.groups.add( Json.text( g, "column", "" ) ) );
    Map<String, Calc> calcs = new LinkedHashMap<>();
    for ( JsonNode c : file.path( "columns" ) ) {
      if ( isCalc( c ) ) {
        Calc calc = new Calc( c );
        if ( calcs.containsKey( calc.name ) || fields.contains( calc.name ) ) {
          fail( p, calc, "Another field is already called " + calc.name, null );
        }
        calcs.put( calc.name, calc );
      }
    }
    if ( calcs.size() > MAX_CALCS ) {
      throw new Json.BadRequest( "A report can have at most " + MAX_CALCS + " calculated columns" );
    }
    boolean rankSeen = false;
    for ( Calc c : calcs.values() ) {
      if ( p.invalid.contains( c.name ) ) {
        continue;
      }
      if ( !KINDS.contains( c.kind ) ) {
        fail( p, c, "Unknown calculation '" + c.kind + "'", null );
      } else if ( "formula".equals( c.kind ) ) {
        Map<String, Object> err = check( c.formula, name -> fields.contains( name ) || calcs.containsKey( name ), c.deps );
        if ( err != null ) {
          p.errors.put( c.id, err );
          p.invalid.add( c.name );
        }
        c.deps.retainAll( calcs.keySet() );
      } else if ( c.source == null || !fields.contains( c.source ) ) {
        fail( p, c, "Choose the column to calculate from", null );
      } else if ( ( "pctGroup".equals( c.kind ) || "running".equals( c.kind ) ) && c.level != Integer.MIN_VALUE
        && ( c.level >= p.groups.size() || c.level < ( "running".equals( c.kind ) ? -1 : 0 ) ) ) {
        fail( p, c, "The report has no such group level", null );
      } else if ( "pctGroup".equals( c.kind ) && p.groups.isEmpty() ) {
        fail( p, c, "% of group needs the report to be grouped", null );
      } else if ( "rank".equals( c.kind ) ) {
        if ( rankSeen ) {
          fail( p, c, "A report can have one rank column (rank sorts the rows by its column)", null );
        }
        rankSeen = true;
      }
    }
    // evaluation order: dependencies first; cycles and columns depending on invalid ones are left out
    Map<String, Integer> state = new HashMap<>();
    for ( Calc c : calcs.values() ) {
      visit( c, calcs, state, p );
    }
    return p;
  }

  private static boolean visit( Calc c, Map<String, Calc> calcs, Map<String, Integer> state, Plan p ) {
    Integer s = state.get( c.name );
    if ( s != null ) {
      if ( s == 1 ) {
        fail( p, c, "Circular reference: " + c.name + " depends on itself", null );
        return false;
      }
      return !p.invalid.contains( c.name );
    }
    state.put( c.name, 1 );
    boolean ok = !p.invalid.contains( c.name );
    for ( String d : c.deps ) {
      if ( !visit( calcs.get( d ), calcs, state, p ) && ok ) {
        fail( p, c, "Uses " + Json.text( calcs.get( d ).column, "caption", d ) + ", which has an error", null );
        ok = false;
      }
    }
    state.put( c.name, 2 );
    if ( ok ) {
      p.ordered.add( c );
    }
    return ok;
  }

  private static void fail( Plan p, Calc c, String message, Integer column ) {
    Map<String, Object> e = new LinkedHashMap<>();
    e.put( "message", message );
    if ( column != null ) {
      e.put( "column", column );
    }
    p.errors.putIfAbsent( c.id, e );
    p.invalid.add( c.name );
  }

  // ------------------------------------------------------------------------------------- validation

  interface Known {
    boolean test( String name );
  }

  /**
   * Parses a formula and checks its functions and field references. Returns null when valid, else
   * {"message", "column"} with the 1-based column of the problem in the formula text; collects the references.
   */
  static Map<String, Object> check( String formula, Known known, Set<String> refs ) {
    Map<String, Object> e = new LinkedHashMap<>();
    if ( formula == null || formula.isBlank() ) {
      e.put( "message", "Enter a formula" );
      return e;
    }
    if ( formula.length() > MAX_FORMULA ) {
      e.put( "message", "The formula is too long (at most " + MAX_FORMULA + " characters)" );
      return e;
    }
    Formula f;
    try {
      f = new Formula( formula );
    } catch ( ParseException ex ) {
      Token t = ex.currentToken != null && ex.currentToken.next != null ? ex.currentToken.next : ex.currentToken;
      Integer col = t != null && t.beginColumn > 0 ? t.beginColumn : null;
      if ( col == null && ex instanceof FormulaParseException && ( (FormulaParseException) ex ).getParsePosition() != null ) {
        col = ( (FormulaParseException) ex ).getParsePosition().getStartColumn();
      }
      String near = t != null && t.image != null && !t.image.isEmpty() ? " near '" + t.image + "'" : " at the end";
      e.put( "message", "Syntax error" + ( t != null && t.kind == 0 ? " at the end of the formula" : near ) );
      if ( col != null ) {
        e.put( "column", col );
      }
      return e;
    } catch ( RuntimeException ex ) {
      e.put( "message", "Syntax error: " + ex.getMessage() );
      return e;
    }
    FunctionRegistry reg = context().getFunctionRegistry();
    List<LValue> stack = new ArrayList<>();
    stack.add( f.getRootReference() );
    while ( !stack.isEmpty() ) {
      LValue v = stack.remove( stack.size() - 1 );
      if ( v == null ) {
        continue;
      }
      if ( v instanceof ContextLookup ) {
        String name = ( (ContextLookup) v ).getName();
        if ( !known.test( name ) ) {
          e.put( "message", "Unknown field [" + name + "]" );
          put( e, v.getParsePosition(), formula.indexOf( "[" + name + "]" ) );
          return e;
        }
        refs.add( name );
      } else if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction ) {
        String fn = ( (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) v ).getFunctionName();
        if ( reg.getMetaData( fn ) == null ) {
          e.put( "message", "Unknown function " + fn + "()" );
          put( e, v.getParsePosition(), formula.toUpperCase( Locale.ROOT ).indexOf( fn.toUpperCase( Locale.ROOT ) + "(" ) );
          return e;
        }
      }
      LValue[] kids = v.getChildValues();
      if ( kids != null ) {
        for ( LValue k : kids ) {
          stack.add( k );
        }
      }
    }
    return null;
  }

  private static void put( Map<String, Object> e, ParsePosition pos, int index ) {
    if ( pos != null && pos.getStartColumn() > 0 ) {
      e.put( "column", pos.getStartColumn() );
    } else if ( index >= 0 ) {
      e.put( "column", index + 1 );
    }
  }

  private static volatile FormulaContext context;

  /** The engine's formula context: libformula's functions plus the reporting ones. */
  static FormulaContext context() {
    if ( context == null ) {
      ClassicEngineBoot.getInstance().start();
      // the default context reads the booted global configuration: libformula's functions plus the reporting ones
      context = new DefaultFormulaContext();
    }
    return context;
  }

  /**
   * CWBA-1015: a quick report formula checked for the assistant, as {@code {ok}} or {@code {ok: false, error: {message,
   * start, end}}} (positions from 0 in the formula as given, with its '=' if any). Only {@code fields} may be named.
   */
  public static JsonNode assistantCheck( String formula, Set<String> fields ) {
    com.fasterxml.jackson.databind.node.ObjectNode out = Json.MAPPER.createObjectNode();
    String f = formula == null ? "" : formula.trim();
    int lead = f.startsWith( "=" ) ? 1 : 0;
    Map<String, Object> err = check( f.substring( lead ), fields::contains, new HashSet<>() );
    out.put( "ok", err == null );
    if ( err != null ) {
      com.fasterxml.jackson.databind.node.ObjectNode e = out.putObject( "error" );
      e.put( "message", String.valueOf( err.get( "message" ) ) );
      if ( err.get( "column" ) instanceof Integer ) {
        int at = (Integer) err.get( "column" ) - 1 + lead;
        e.put( "start", at ).put( "end", at + 1 );
      }
    }
    return out;
  }

  /** CWBA-1015: the function names a quick report's formula may use, for the assistant. */
  public static List<String> functionNames() {
    List<String> out = new ArrayList<>();
    for ( Map<String, Object> f : functions( Locale.ENGLISH ) ) {
      out.add( String.valueOf( f.get( "name" ) ) );
    }
    return out;
  }

  /** The functions for the formula editor's picker: name, category, description and parameters. */
  static List<Map<String, Object>> functions( Locale locale ) {
    FunctionRegistry reg = context().getFunctionRegistry();
    List<Map<String, Object>> out = new ArrayList<>();
    for ( FunctionCategory cat : reg.getCategories() ) {
      for ( String name : reg.getFunctionNamesByCategory( cat ) ) {
        FunctionDescription d = reg.getMetaData( name );
        if ( d == null || d.isDeprecated() ) {
          continue;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put( "name", name );
        m.put( "category", cat.getDisplayName( locale ) );
        m.put( "description", safe( () -> d.getDescription( locale ) ) );
        List<Map<String, Object>> params = new ArrayList<>();
        for ( int i = 0; i < d.getParameterCount(); i++ ) {
          int k = i;
          Map<String, Object> pm = new LinkedHashMap<>();
          pm.put( "name", safe( () -> d.getParameterDisplayName( k, locale ) ) );
          pm.put( "description", safe( () -> d.getParameterDescription( k, locale ) ) );
          pm.put( "optional", !d.isParameterMandatory( k ) );
          params.add( pm );
        }
        m.put( "params", params );
        m.put( "repeat", d.isInfiniteParameterCount() );
        out.add( m );
      }
    }
    out.sort( ( a, b ) -> ( a.get( "category" ) + "/" + a.get( "name" ) ).compareTo( b.get( "category" ) + "/" + b.get( "name" ) ) );
    return out;
  }

  private interface Text {
    String get();
  }

  private static String safe( Text t ) {
    try {
      String s = t.get();
      return s == null ? "" : s;
    } catch ( RuntimeException e ) {
      return "";
    }
  }

  /** Format of a calculated column without one, for {@code Formats.format}: shares as percent, ranks whole, else 2 decimals. */
  public static JsonNode displayFormat( JsonNode column ) {
    JsonNode fmt = column.path( "format" );
    if ( !fmt.isMissingNode() && !fmt.isNull() || !isCalc( column ) ) {
      return fmt;
    }
    String kind = Json.text( column.path( "calc" ), "kind", "formula" );
    return "pctTotal".equals( kind ) || "pctGroup".equals( kind ) ? Json.parse( "{\"category\":\"percent\",\"decimals\":1}" )
      : Json.parse( "{\"category\":\"number\",\"decimals\":" + ( "rank".equals( kind ) ? 0 : 2 ) + "}" );
  }

  // ----------------------------------------------------------------------------------- engine side

  /** Adds the report expressions for the valid calculated columns (before any summary uses them). */
  static void addExpressions( MasterReport report, Plan plan ) {
    for ( Calc c : plan.ordered ) {
      switch ( c.kind ) {
        case "pctTotal":
        case "pctGroup": {
          ItemPercentageFunction f = new ItemPercentageFunction();
          f.setName( c.name );
          f.setField( c.source );
          f.setScaleToHundred( false );
          f.setGroup( "pctGroup".equals( c.kind ) ? ReportCompiler.groupName( level( c, plan ) ) : null );
          report.addExpression( f );
          break;
        }
        case "running": {
          ItemSumFunction f = new ItemSumFunction();
          f.setName( c.name );
          f.setField( c.source );
          int lv = level( c, plan );
          f.setGroup( lv < 0 ? null : ReportCompiler.groupName( lv ) );
          report.addExpression( f );
          break;
        }
        case "rank":
        case "diffPrev": {
          if ( !has( report, ROW ) ) {
            ItemCountFunction row = new ItemCountFunction();
            row.setName( ROW );
            report.addExpression( row );
          }
          FormulaFunction st = new FormulaFunction();
          st.setName( c.name + "_state" );
          st.setFormula( stateFormula( c, plan ) );
          report.addExpression( st );
          report.addExpression( formula( c.name, "rank".equals( c.kind )
            ? "=IF(ISTEXT(" + st( c ) + ");VALUE(" + part( c, 3 ) + ");NULL())"
            : "=IF(AND(ISTEXT(" + st( c ) + ");" + part( c, 4 ) + "<>\"\");VALUE(" + part( c, 4 ) + ");NULL())" ) );
          break;
        }
        default:
          report.addExpression( formula( c.name, "=" + c.formula ) );
      }
    }
  }

  /** Group level a preset resets at: its own setting, else the innermost group (-1: whole report). */
  static int level( Calc c, Plan plan ) {
    if ( c.level != Integer.MIN_VALUE && ( "pctGroup".equals( c.kind ) || "running".equals( c.kind ) ) ) {
      return c.level;
    }
    return plan.groups.size() - 1;
  }

  private static String st( Calc c ) {
    return "[" + c.name + "_state]";
  }

  /** Field i of the state text "#0row#1value#2count#3rank#4diff#5key" (the key last, so it may hold anything). */
  private static String part( Calc c, int i ) {
    String s = st( c );
    if ( i == 5 ) {
      return "MID(" + s + ";FIND(\"#5\";" + s + ")+2;100000)";
    }
    return "MID(" + s + ";FIND(\"#" + i + "\";" + s + ")+2;FIND(\"#" + ( i + 1 ) + "\";" + s + ")-FIND(\"#" + i + "\";" + s + ")-2)";
  }

  /**
   * The row-latched state: computed once per row (the engine evaluates functions several times per row) from the
   * previous row's state, which the function sees as its own current value.
   */
  static String stateFormula( Calc c, Plan plan ) {
    String s = st( c );
    String v = "[" + c.source + "]";
    String key = "\"\"";
    if ( !plan.groups.isEmpty() ) {
      List<String> parts = new ArrayList<>();
      plan.groups.forEach( g -> parts.add( "[" + g + "]" ) );
      key = String.join( "&CHAR(31)&", parts );
    }
    String same = "AND(ISTEXT(" + s + ");" + part( c, 5 ) + "=" + key + ")";
    String prevNum = "AND(ISNUMBER(" + v + ");" + part( c, 1 ) + "<>\"\")";
    String cnt = "IF(" + same + ";VALUE(" + part( c, 2 ) + ")+1;1)";
    String rank = "IF(" + same + ";IF(AND(" + prevNum + ";" + v + "=VALUE(" + part( c, 1 ) + "));VALUE(" + part( c, 3 ) + ");" + cnt + ");1)";
    String diff = "IF(AND(" + same + ";" + prevNum + ");" + v + "-VALUE(" + part( c, 1 ) + ");\"\")";
    String fresh = "\"#0\"&[" + ROW + "]&\"#1\"&IF(ISNUMBER(" + v + ");" + v + ";\"\")&\"#2\"&" + cnt + "&\"#3\"&" + rank
      + "&\"#4\"&" + diff + "&\"#5\"&" + key;
    return "=IF([" + ROW + "]<1;NA();IF(AND(ISTEXT(" + s + ");VALUE(" + part( c, 0 ) + ")=[" + ROW + "]);" + s + ";" + fresh + "))";
  }

  private static FormulaExpression formula( String name, String f ) {
    FormulaExpression e = new FormulaExpression();
    e.setName( name );
    e.setFormula( f );
    return e;
  }

  private static boolean has( MasterReport report, String name ) {
    for ( Expression e : report.getExpressions().getExpressions() ) {
      if ( name.equals( e.getName() ) ) {
        return true;
      }
    }
    return false;
  }

  /**
   * The query with the rank column's sort: right after the group sorts, so ranks follow the rows. No change when
   * there is no rank column or the sort is already there.
   */
  public static JsonNode withRankSort( JsonNode query, JsonNode file, Plan plan ) {
    Calc rank = plan.ordered.stream().filter( c -> "rank".equals( c.kind ) ).findFirst().orElse( null );
    if ( rank == null ) {
      return query;
    }
    String agg = "NONE";
    for ( JsonNode q : query.path( "columns" ) ) {
      if ( rank.source.equals( Json.text( q, "column", "" ) ) ) {
        agg = Json.text( q, "aggregation", "NONE" );
        break;
      }
    }
    int g = plan.groups.size();
    JsonNode sorts = query.path( "sorts" );
    if ( sorts.size() > g && rank.source.equals( Json.text( sorts.get( g ), "column", "" ) )
      && ( rank.desc ? "DESC" : "ASC" ).equals( Json.text( sorts.get( g ), "dir", "" ) ) ) {
      return query;
    }
    com.fasterxml.jackson.databind.node.ObjectNode q = query.deepCopy();
    com.fasterxml.jackson.databind.node.ArrayNode out = q.putArray( "sorts" );
    int i = 0;
    for ( JsonNode s : sorts ) {
      if ( i++ == g ) {
        break;
      }
      out.add( s );
    }
    out.addObject().put( "column", rank.source ).put( "aggregation", agg ).put( "dir", rank.desc ? "DESC" : "ASC" );
    i = 0;
    for ( JsonNode s : sorts ) {
      if ( i++ >= g && !rank.source.equals( Json.text( s, "column", "" ) ) ) {
        out.add( s );
      }
    }
    return q;
  }

  // ------------------------------------------------------------------------------------ Java side

  /**
   * The calculated values for each row (in {@link Plan#ordered} order), with the engine's semantics: rows in query
   * order, percentages as ratios, errors as null.
   */
  public static List<Object[]> evaluate( Plan plan, List<List<Object>> rows ) {
    int n = rows.size();
    int k = plan.ordered.size();
    List<Object[]> out = new ArrayList<>( n );
    for ( int r = 0; r < n; r++ ) {
      out.add( new Object[ k ] );
    }
    Map<String, Integer> fieldIdx = new HashMap<>();
    for ( int i = 0; i < plan.fields.size(); i++ ) {
      fieldIdx.putIfAbsent( plan.fields.get( i ), i );
    }
    Map<String, Integer> calcIdx = new HashMap<>();
    for ( int j = 0; j < k; j++ ) {
      calcIdx.put( plan.ordered.get( j ).name, j );
    }
    int[] groupIdx = plan.groups.stream().mapToInt( g -> fieldIdx.getOrDefault( g, -1 ) ).toArray();
    for ( int j = 0; j < k; j++ ) {
      Calc c = plan.ordered.get( j );
      int src = c.source == null ? -1 : fieldIdx.getOrDefault( c.source, -1 );
      switch ( c.kind ) {
        case "pctTotal":
        case "pctGroup": {
          int lv = "pctGroup".equals( c.kind ) ? level( c, plan ) : -1;
          Map<List<Object>, Double> totals = new HashMap<>();
          for ( List<Object> row : rows ) {
            Object v = get( row, src );
            if ( v instanceof Number ) {
              totals.merge( key( row, groupIdx, lv ), ( (Number) v ).doubleValue(), Double::sum );
            }
          }
          for ( int r = 0; r < n; r++ ) {
            Object v = get( rows.get( r ), src );
            Double t = totals.get( key( rows.get( r ), groupIdx, lv ) );
            out.get( r )[ j ] = v instanceof Number && t != null && t != 0 ? ( (Number) v ).doubleValue() / t : null;
          }
          break;
        }
        case "running": {
          int lv = level( c, plan );
          List<Object> prevKey = null;
          double sum = 0;
          for ( int r = 0; r < n; r++ ) {
            List<Object> key = key( rows.get( r ), groupIdx, lv );
            if ( !key.equals( prevKey ) ) {
              sum = 0;
              prevKey = key;
            }
            Object v = get( rows.get( r ), src );
            if ( v instanceof Number ) {
              sum += ( (Number) v ).doubleValue();
            }
            out.get( r )[ j ] = sum;
          }
          break;
        }
        case "rank":
        case "diffPrev": {
          int lv = plan.groups.size() - 1;
          List<Object> prevKey = null;
          Double prev = null;
          int cnt = 0;
          int rank = 0;
          for ( int r = 0; r < n; r++ ) {
            List<Object> key = key( rows.get( r ), groupIdx, lv );
            Object v = get( rows.get( r ), src );
            Double d = v instanceof Number ? ( (Number) v ).doubleValue() : null;
            boolean same = key.equals( prevKey ) && r > 0;
            cnt = same ? cnt + 1 : 1;
            boolean prevNum = d != null && prev != null;
            rank = !same ? 1 : prevNum && d.equals( prev ) ? rank : cnt;
            out.get( r )[ j ] = "rank".equals( c.kind ) ? (Object) (double) rank : same && prevNum ? d - prev : null;
            prev = d;
            prevKey = key;
          }
          break;
        }
        default: {
          Formula f;
          try {
            f = new Formula( c.formula );
          } catch ( ParseException e ) {
            break;
          }
          RowContext ctx = new RowContext( context(), fieldIdx, calcIdx );
          try {
            f.initialize( ctx );
          } catch ( Exception e ) {
            break;
          }
          for ( int r = 0; r < n; r++ ) {
            ctx.row = rows.get( r );
            ctx.calc = out.get( r );
            out.get( r )[ j ] = plain( f.evaluate() );
          }
        }
      }
    }
    return out;
  }

  private static Object get( List<Object> row, int i ) {
    return i >= 0 && i < row.size() ? row.get( i ) : null;
  }

  /** Group key down to level (inclusive); -1: the whole report. */
  private static List<Object> key( List<Object> row, int[] groupIdx, int level ) {
    List<Object> k = new ArrayList<>();
    for ( int g = 0; g <= level && g < groupIdx.length; g++ ) {
      k.add( get( row, groupIdx[ g ] ) );
    }
    return k;
  }

  static Object plain( Object v ) {
    if ( v instanceof ErrorValue ) {
      return null;
    }
    if ( v instanceof BigDecimal ) {
      return ( (BigDecimal) v ).doubleValue();
    }
    if ( v instanceof Number ) {
      return ( (Number) v ).doubleValue();
    }
    return v;
  }

  /** Resolves [name] to the current row's field or an already computed calculated value. */
  private static final class RowContext extends DefaultFormulaContext {
    private final FormulaContext base;
    private final Map<String, Integer> fields;
    private final Map<String, Integer> calcs;
    List<Object> row;
    Object[] calc;

    RowContext( FormulaContext base, Map<String, Integer> fields, Map<String, Integer> calcs ) {
      super( base.getConfiguration(), Locale.US, TimeZone.getDefault() );
      this.base = base;
      this.fields = fields;
      this.calcs = calcs;
    }

    @Override
    public Object resolveReference( Object name ) {
      Integer c = calcs.get( Objects.toString( name ) );
      if ( c != null ) {
        return calc == null ? null : calc[ c ];
      }
      Integer f = fields.get( Objects.toString( name ) );
      return f == null || row == null ? null : get( row, f );
    }

    @Override
    public boolean isReferenceDirty( Object name ) {
      return true;
    }

    @Override
    public org.pentaho.reporting.libraries.formula.function.FunctionRegistry getFunctionRegistry() {
      return base.getFunctionRegistry();
    }
  }
}
