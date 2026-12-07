package org.pentaho.studio.reporting.designer;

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

  private static final Map<Locale, ObjectNode> CATALOG = new ConcurrentHashMap<>();
  private static final ExecutorService EVAL = Executors.newCachedThreadPool( r -> {
    Thread t = new Thread( r, "studio-reporting-formula" );
    t.setDaemon( true );
    return t;
  } );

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
    String body = text.startsWith( "=" ) ? text.substring( 1 ) : text.regionMatches( true, 0, "openformula:", 0, 12 ) ? text.substring( 12 ) : text;
    Future<ObjectNode> run = EVAL.submit( () -> {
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
