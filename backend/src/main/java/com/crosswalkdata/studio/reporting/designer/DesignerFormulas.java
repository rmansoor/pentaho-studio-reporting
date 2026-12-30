/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.libraries.formula.DefaultFormulaContext;
import org.pentaho.reporting.libraries.formula.ErrorValue;
import org.pentaho.reporting.libraries.formula.Formula;
import org.pentaho.reporting.libraries.formula.FormulaContext;
import org.pentaho.reporting.libraries.formula.function.FunctionCategory;
import org.pentaho.reporting.libraries.formula.function.FunctionDescription;
import org.pentaho.reporting.libraries.formula.function.FunctionRegistry;
import org.pentaho.reporting.libraries.formula.lvalues.ContextLookup;
import org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction;
import org.pentaho.reporting.libraries.formula.lvalues.LValue;
import org.pentaho.reporting.libraries.formula.lvalues.TypeValuePair;
import org.pentaho.reporting.libraries.formula.parser.FormulaParseException;
import org.pentaho.reporting.libraries.formula.parser.FormulaParser;
import org.pentaho.reporting.libraries.formula.parser.ParseException;
import org.pentaho.reporting.libraries.formula.parser.Token;
import org.pentaho.reporting.libraries.formula.typing.Type;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The formula editor's server side (RD-2.2, CWBA-240): LibFormula's functions by category, checking a formula (where
 * it fails, which functions and fields it uses), and evaluating one against values.
 * <p>
 * Formulas run on the server, so (review of the RD-2 epic):
 * <ul>
 * <li>only LibFormula's registered functions exist; functions that reach outside the report are refused
 * ({@link #REFUSED}: running data source queries from a formula) or flagged ({@link #FLAGGED});</li>
 * <li>a formula is at most {@link #MAX_LENGTH} characters;</li>
 * <li>evaluation runs on its own thread for at most {@link #EVAL_MILLIS} ms, against the values given (no report,
 * data source or server environment), without the functions whose memory use the formula controls
 * ({@link #NOT_EVALUATED}); the result is cut to {@link #MAX_RESULT} characters.</li>
 * </ul>
 */
public final class DesignerFormulas {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  public static final int MAX_LENGTH = 10_000;
  static final long EVAL_MILLIS = 2_000;
  static final int MAX_RESULT = 1_000;

  /** Functions the web designer refuses: they run the report's data source queries from inside a formula. */
  static final Map<String, String> REFUSED = Map.of(
    "SINGLEVALUEQUERY", "Runs a data source query from a formula; not allowed on the web",
    "MULTIVALUEQUERY", "Runs a data source query from a formula; not allowed on the web" );
  /** Functions that are allowed but reach outside the report's data; the editor says so. */
  static final Map<String, String> FLAGGED = Map.of(
    "ENV", "Reads the server's report environment (its address, the user's name and roles...)",
    "RESOURCELOOKUP", "Reads a resource bundle by name",
    "OPENINMANTLETAB", "Builds a link that opens a Pentaho tab (a javascript: link)",
    "DRILLDOWN", "Builds a link to another report or page",
    "URLBUILDER", "Builds a link",
    "CONTENTLINK", "Builds a link to report content" );
  /** Functions not evaluated in the editor: the formula decides how much memory they take. */
  static final Set<String> NOT_EVALUATED = Set.of( "REPT" );
  /**
   * Functions whose result can be much longer than their arguments (review of #50): one inside another grows
   * exponentially (three SUBSTITUTEs on a 1,000-character value reach ~10^12 characters), so such formulas aren't
   * evaluated in the editor.
   */
  static final Set<String> GROWING = Set.of( "SUBSTITUTE", "REPLACE", "CONCATENATE", "TEXTJOIN", "REPT" );
  /** The deepest nesting evaluated in the editor. */
  static final int MAX_DEPTH = 32;
  /** The values an evaluation may be given: how many, and how long each. */
  static final int MAX_VALUES = 200;
  static final int MAX_VALUE_LENGTH = 1_000;
  /** The longest text a growing function may be estimated to build for the editor to evaluate it. */
  static final long MAX_OUTPUT = 1_000_000;

  private static final Map<Locale, ObjectNode> CATALOG = new ConcurrentHashMap<>();
  /** One small pool for the whole server (review of #50): when it is full, an evaluation answers busy. */
  static final java.util.concurrent.ThreadPoolExecutor EVAL = new java.util.concurrent.ThreadPoolExecutor( 1, 4, 30, TimeUnit.SECONDS,
    new java.util.concurrent.SynchronousQueue<>(), r -> {
      Thread t = new Thread( r, "studio-reporting-formula" );
      t.setDaemon( true );
      return t;
    }, new java.util.concurrent.ThreadPoolExecutor.AbortPolicy() );

  private DesignerFormulas() {
  }

  private static FunctionRegistry registry() {
    return new DefaultFormulaContext().getFunctionRegistry();
  }

  /** The functions by category, with their parameters, in a locale. */
  public static ObjectNode functions( Locale locale ) {
    return CATALOG.computeIfAbsent( locale, DesignerFormulas::catalog );
  }

  private static ObjectNode catalog( Locale locale ) {
    FunctionRegistry reg = registry();
    ObjectNode out = F.objectNode();
    ArrayNode cats = out.putArray( "categories" );
    int count = 0;
    for ( FunctionCategory c : reg.getCategories() ) {
      ObjectNode cn = cats.addObject();
      cn.put( "name", safe( () -> c.getDisplayName( locale ), "Other" ) );
      ArrayNode fns = cn.putArray( "functions" );
      String[] names = reg.getFunctionNamesByCategory( c ).clone();
      java.util.Arrays.sort( names );
      for ( String n : names ) {
        FunctionDescription d = reg.getMetaData( n );
        if ( d == null || d.isDeprecated() ) {
          continue;
        }
        ObjectNode fn = fns.addObject();
        fn.put( "name", n );
        fn.put( "description", safe( () -> d.getDescription( locale ), "" ) );
        ArrayNode ps = fn.putArray( "parameters" );
        int pc = safe( d::getParameterCount, 0 );
        for ( int i = 0; i < pc; i++ ) {
          final int p = i;
          ps.addObject().put( "name", safe( () -> d.getParameterDisplayName( p, locale ), "value" + ( p + 1 ) ) )
            .put( "description", safe( () -> d.getParameterDescription( p, locale ), "" ) )
            .put( "mandatory", safe( () -> d.isParameterMandatory( p ), false ) );
        }
        fn.put( "repeats", safe( d::isInfiniteParameterCount, false ) );
        if ( REFUSED.containsKey( n ) ) {
          fn.put( "restricted", REFUSED.get( n ) );
        } else if ( FLAGGED.containsKey( n ) ) {
          fn.put( "note", FLAGGED.get( n ) );
        }
        count++;
      }
    }
    out.put( "count", count );
    return out;
  }

  /**
   * Checks a formula ("=" or not, as Report Designer stores it): {ok, error: {message, start, end}, functions,
   * references, notes}. Positions are 0-based character offsets in the text given.
   */
  public static ObjectNode check( String text ) {
    ObjectNode out = F.objectNode();
    if ( text == null || text.isBlank() ) {
      return out.put( "ok", false ).set( "error", F.objectNode().put( "message", "The formula is empty" ).put( "start", 0 ).put( "end", 0 ) );
    }
    if ( text.length() > MAX_LENGTH ) {
      return out.put( "ok", false ).set( "error", F.objectNode().put( "message", "A formula is at most " + MAX_LENGTH + " characters" ).put( "start", 0 ).put( "end", 0 ) );
    }
    int offset = 0;
    String body = text;
    if ( body.startsWith( "=" ) ) {
      body = body.substring( 1 );
      offset = 1;
    } else if ( body.regionMatches( true, 0, "openformula:", 0, 12 ) ) {
      body = body.substring( 12 );
      offset = 12;
    }
    LValue root;
    try {
      root = new FormulaParser().parse( body );
    } catch ( ParseException | RuntimeException e ) {
      int[] at = position( e, body, offset );
      return out.put( "ok", false ).set( "error", F.objectNode().put( "message", message( e ) ).put( "start", at[ 0 ] ).put( "end", at[ 1 ] ) );
    }
    Set<String> fns = new LinkedHashSet<>();
    Set<String> refs = new LinkedHashSet<>();
    walk( root, fns, refs );
    ArrayNode notes = out.putArray( "notes" );
    FunctionRegistry reg = registry();
    for ( String f : fns ) {
      String upper = f.toUpperCase( Locale.ROOT );
      if ( reg.getMetaData( upper ) == null ) {
        return out.put( "ok", false ).set( "error", F.objectNode().put( "message", f + " isn't a formula function" ).put( "start", index( text, f ) ).put( "end", index( text, f ) + f.length() ) );
      }
      if ( REFUSED.containsKey( upper ) ) {
        return out.put( "ok", false ).set( "error", F.objectNode().put( "message", f + ": " + REFUSED.get( upper ) ).put( "start", index( text, f ) ).put( "end", index( text, f ) + f.length() ) );
      }
      if ( FLAGGED.containsKey( upper ) ) {
        notes.add( upper + ": " + FLAGGED.get( upper ) );
      }
    }
    out.put( "ok", true );
    ArrayNode fa = out.putArray( "functions" );
    fns.forEach( f -> fa.add( f.toUpperCase( Locale.ROOT ) ) );
    ArrayNode ra = out.putArray( "references" );
    refs.forEach( ra::add );
    return out;
  }

  /** RD-12.3: at most this many formulas are checked in one request, in at most this many bytes. */
  public static final int MAX_BATCH = 500;
  public static final int MAX_BATCH_BYTES = 1024 * 1024;

  /** Checks each formula ({results: [check, ...]} in the same order); refuses a list that isn't one, or is too long. */
  public static ObjectNode checkAll( JsonNode formulas ) {
    if ( formulas == null || !formulas.isArray() ) {
      throw new IllegalArgumentException( "A list of formulas is expected" );
    }
    if ( formulas.size() > MAX_BATCH ) {
      throw new IllegalArgumentException( "At most " + MAX_BATCH + " formulas are checked at once" );
    }
    ObjectNode out = F.objectNode();
    ArrayNode results = out.putArray( "results" );
    for ( JsonNode f : formulas ) {
      results.add( check( f.isTextual() ? f.asText() : null ) );
    }
    return out;
  }

  /** Whether a formula's text is allowed in a report saved from the web (its functions; parse errors are left to the engine). */
  public static String refusal( String text ) {
    ObjectNode c = check( text );
    if ( c.path( "ok" ).asBoolean() ) {
      return null;
    }
    String m = c.at( "/error/message" ).asText();
    return m.contains( "not allowed" ) || m.contains( "at most" ) ? m : null;
  }

  /**
   * Why a formula set or changed on the web can't be saved (CWBA-435): a refusal, and one the engine can't run, such as
   * an unknown function, because it stops every preview and run of the report; null when it can, or is empty.
   */
  public static String problem( String text ) {
    if ( text == null || text.isBlank() ) {
      return null;
    }
    ObjectNode c = check( text.startsWith( "report:" ) ? "=" + text.substring( 7 ) : text );
    return c.path( "ok" ).asBoolean() ? null : "the formula can't be used: " + c.at( "/error/message" ).asText();
  }

  /**
   * Evaluates a formula against values by field name ({"AMOUNT": "12.5"} or numbers, booleans): {ok, value, type} or
   * {ok: false, error}. Functions that need a running report (export type, row count...) answer with an error.
   */
  public static ObjectNode evaluate( String text, JsonNode values ) {
    ObjectNode c = check( text );
    if ( !c.path( "ok" ).asBoolean() ) {
      return c;
    }
    for ( JsonNode f : c.get( "functions" ) ) {
      if ( NOT_EVALUATED.contains( f.asText() ) ) {
        return F.objectNode().put( "ok", false ).put( "error", f.asText() + " isn't evaluated in the editor (it can use any amount of memory); it runs in the report" );
      }
    }
    String values_ = valuesProblem( values );
    if ( values_ != null ) {
      return F.objectNode().put( "ok", false ).put( "error", values_ );
    }
    String body = text.startsWith( "=" ) ? text.substring( 1 ) : text.regionMatches( true, 0, "openformula:", 0, 12 ) ? text.substring( 12 ) : text;
    String shape;
    try {
      shape = shapeProblem( new FormulaParser().parse( body ) );
    } catch ( ParseException e ) {
      shape = "The formula can't be read";
    }
    if ( shape == null ) {
      try {
        shape = sizeProblem( new FormulaParser().parse( body ), values );
      } catch ( ParseException e ) {
        shape = "The formula can't be read";
      }
    }
    if ( shape != null ) {
      return F.objectNode().put( "ok", false ).put( "error", shape );
    }
    Future<ObjectNode> run;
    try {
      run = EVAL.submit( () -> {
      Formula f = new Formula( body );
      f.initialize( new Values( values ) );
      TypeValuePair r = f.evaluateTyped();
      ObjectNode o = F.objectNode();
      if ( r.getType().isFlagSet( Type.ERROR_TYPE ) ) {
        Object v = r.getValue();
        return o.put( "ok", false ).put( "error", v instanceof ErrorValue ? ( (ErrorValue) v ).getErrorMessage( Locale.US ) : "The formula's result is an error" );
      }
      Object v = r.getValue();
      String s = v == null ? null : v instanceof java.math.BigDecimal ? ( (java.math.BigDecimal) v ).stripTrailingZeros().toPlainString()
        : v instanceof java.util.Date ? new java.text.SimpleDateFormat( "yyyy-MM-dd'T'HH:mm:ss" ).format( (java.util.Date) v ) : String.valueOf( v );
      if ( s != null && s.length() > MAX_RESULT ) {
        s = s.substring( 0, MAX_RESULT ) + "…";
      }
      o.put( "ok", true ).put( "value", s ).put( "type", v == null ? "empty" : v.getClass().getSimpleName() );
      return o;
      } );
    } catch ( java.util.concurrent.RejectedExecutionException full ) {
      return F.objectNode().put( "ok", false ).put( "busy", true ).put( "error", "The server is evaluating other formulas; try again in a moment" );
    }
    try {
      return run.get( EVAL_MILLIS, TimeUnit.MILLISECONDS );
    } catch ( TimeoutException e ) {
      run.cancel( true );
      return F.objectNode().put( "ok", false ).put( "error", "The formula took longer than " + EVAL_MILLIS / 1000 + " seconds to evaluate" );
    } catch ( Exception e ) {
      Throwable cause = e.getCause() != null ? e.getCause() : e;
      boolean report = cause instanceof ClassCastException || cause instanceof NullPointerException;
      return F.objectNode().put( "ok", false ).put( "error", report ? "This formula needs a running report to be evaluated" : "The formula couldn't be evaluated" );
    }
  }

  /** Why the values given are too many or too long, or null. */
  static String valuesProblem( JsonNode values ) {
    if ( values == null ) {
      return null;
    }
    if ( values.size() > MAX_VALUES ) {
      return "At most " + MAX_VALUES + " values can be given";
    }
    java.util.Iterator<JsonNode> it = values.elements();
    while ( it.hasNext() ) {
      JsonNode v = it.next();
      if ( !v.isValueNode() ) {
        return "Values are text, numbers or true/false";
      }
      if ( v.asText().length() > MAX_VALUE_LENGTH ) {
        return "A value is at most " + MAX_VALUE_LENGTH + " characters";
      }
    }
    return null;
  }

  /** Why a formula's shape isn't evaluated in the editor (growing functions inside each other, deep nesting), or null. */
  static String shapeProblem( LValue root ) {
    int[] depth = { 0 };
    String[] growing = { null };
    shape( root, 0, null, depth, growing );
    if ( depth[ 0 ] > MAX_DEPTH ) {
      return "The formula is nested more than " + MAX_DEPTH + " levels deep, so it isn't evaluated in the editor; it runs in the report";
    }
    if ( growing[ 0 ] != null ) {
      return growing[ 0 ] + " isn't evaluated in the editor (text functions inside each other can grow without limit); it runs in the report";
    }
    return null;
  }

  /**
   * Why a growing function's result could be too long to evaluate in the editor (review of #50: one SUBSTITUTE on two
   * long texts builds their product), estimated from its arguments' lengths: literals as written, fields at their
   * values' lengths; null when it fits in {@link #MAX_OUTPUT} characters.
   */
  static String sizeProblem( LValue root, JsonNode values ) {
    long[] worst = { 0 };
    String[] where = { null };
    size( root, values, worst, where );
    return worst[ 0 ] > MAX_OUTPUT ? where[ 0 ] + " could build more than " + MAX_OUTPUT + " characters, so it isn't evaluated in the editor; it runs in the report" : null;
  }

  private static long size( LValue v, JsonNode values, long[] worst, String[] where ) {
    if ( v == null ) {
      return 0;
    }
    if ( v instanceof ContextLookup ) {
      JsonNode x = values == null ? null : values.get( ( (ContextLookup) v ).getName() );
      return x == null ? 0 : x.asText().length();
    }
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.StaticValue ) {
      try {
        Object o = v.evaluate().getValue();
        return o == null ? 0 : String.valueOf( o ).length();
      } catch ( Exception e ) {
        return 0;
      }
    }
    LValue[] kids = v.getChildValues();
    long[] k = new long[ kids == null ? 0 : kids.length ];
    long sum = 0;
    for ( int i = 0; i < k.length; i++ ) {
      k[ i ] = size( kids[ i ], values, worst, where );
      sum = Math.min( Long.MAX_VALUE / 4, sum + k[ i ] );
    }
    long out = sum;
    if ( v instanceof FormulaFunction ) {
      String name = ( (FormulaFunction) v ).getFunctionName().toUpperCase( Locale.ROOT );
      if ( "SUBSTITUTE".equals( name ) && k.length >= 3 ) {
        // every character of the text replaced by the new text, at worst
        out = Math.min( Long.MAX_VALUE / 4, Math.max( k[ 0 ], k[ 0 ] * Math.max( 1, k[ 2 ] ) ) );
      } else if ( "REPT".equals( name ) ) {
        out = Long.MAX_VALUE / 4;
      }
      if ( GROWING.contains( name ) && out > worst[ 0 ] ) {
        worst[ 0 ] = out;
        where[ 0 ] = name;
      }
    }
    return out;
  }

  private static void shape( LValue v, int level, String outerGrowing, int[] depth, String[] growing ) {
    if ( v == null || level > MAX_DEPTH + 1 ) {
      depth[ 0 ] = Math.max( depth[ 0 ], level );
      return;
    }
    depth[ 0 ] = Math.max( depth[ 0 ], level );
    String here = outerGrowing;
    if ( v instanceof FormulaFunction ) {
      String name = ( (FormulaFunction) v ).getFunctionName().toUpperCase( Locale.ROOT );
      if ( GROWING.contains( name ) ) {
        if ( outerGrowing != null && growing[ 0 ] == null ) {
          growing[ 0 ] = name + " inside " + outerGrowing;
        }
        here = name;
      }
    }
    LValue[] kids = v.getChildValues();
    if ( kids != null ) {
      for ( LValue k : kids ) {
        shape( k, level + 1, here, depth, growing );
      }
    }
  }

  /** The values a formula sees: the given fields, nothing else (no report, data source or environment). */
  private static final class Values extends DefaultFormulaContext {
    private final JsonNode values;

    Values( JsonNode values ) {
      this.values = values == null ? F.objectNode() : values;
    }

    @Override
    public Object resolveReference( Object name ) {
      JsonNode v = values.get( String.valueOf( name ) );
      if ( v == null || v.isNull() ) {
        return null;
      }
      if ( v.isNumber() ) {
        return v.decimalValue();
      }
      if ( v.isBoolean() ) {
        return v.booleanValue();
      }
      String s = v.asText();
      try {
        return new java.math.BigDecimal( s );
      } catch ( NumberFormatException e ) {
        return s;
      }
    }
  }

  private static void walk( LValue v, Set<String> fns, Set<String> refs ) {
    if ( v == null ) {
      return;
    }
    if ( v instanceof FormulaFunction ) {
      fns.add( ( (FormulaFunction) v ).getFunctionName() );
    } else if ( v instanceof ContextLookup ) {
      refs.add( ( (ContextLookup) v ).getName() );
    }
    LValue[] kids = v.getChildValues();
    if ( kids != null ) {
      for ( LValue k : kids ) {
        walk( k, fns, refs );
      }
    }
  }

  /** Where a parse error is, as 0-based offsets in the whole text (the token after the last one read). */
  private static int[] position( Throwable e, String body, int offset ) {
    Token t = null;
    if ( e instanceof FormulaParseException ) {
      t = ( (FormulaParseException) e ).getCurrentTokenVal();
    } else if ( e instanceof ParseException ) {
      t = ( (ParseException) e ).currentToken;
    }
    if ( t != null && t.next != null ) {
      t = t.next;
    }
    if ( t == null || t.beginLine <= 0 ) {
      return new int[] { offset, offset + body.length() };
    }
    int start = offsetOf( body, t.beginLine, t.beginColumn );
    int end = Math.max( start + 1, offsetOf( body, t.endLine, t.endColumn ) + 1 );
    return new int[] { offset + Math.min( start, body.length() ), offset + Math.min( end, body.length() ) };
  }

  private static int offsetOf( String s, int line, int column ) {
    int at = 0;
    for ( int l = 1; l < line && at >= 0; l++ ) {
      at = s.indexOf( '\n', at ) + 1;
      if ( at == 0 ) {
        return s.length();
      }
    }
    return Math.max( 0, at + column - 1 );
  }

  private static String message( Throwable e ) {
    String m = e.getMessage();
    if ( m == null ) {
      return "The formula can't be read";
    }
    int nl = m.indexOf( '\n' );
    return ( nl > 0 ? m.substring( 0, nl ) : m ).replace( "Encountered", "Unexpected" ).trim();
  }

  private static int index( String text, String name ) {
    int i = text.toUpperCase( Locale.ROOT ).indexOf( name.toUpperCase( Locale.ROOT ) );
    return Math.max( 0, i );
  }

  private static <T> T safe( java.util.function.Supplier<T> s, T dflt ) {
    try {
      T v = s.get();
      return v == null ? dflt : v;
    } catch ( RuntimeException e ) {
      return dflt;
    }
  }
}
