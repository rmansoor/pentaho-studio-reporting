/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.libraries.formula.DefaultFormulaContext;
import org.pentaho.reporting.libraries.formula.ErrorValue;
import org.pentaho.reporting.libraries.formula.Formula;
import org.pentaho.reporting.libraries.formula.FormulaContext;
import org.pentaho.reporting.libraries.formula.function.Function;
import org.pentaho.reporting.libraries.formula.function.FunctionRegistry;
import org.pentaho.reporting.libraries.formula.lvalues.ContextLookup;
import org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction;
import org.pentaho.reporting.libraries.formula.lvalues.LValue;
import org.pentaho.reporting.libraries.formula.parser.ParseException;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The formulas of certified metrics on report models (CWBA-804), for Studio Dashboards: a formula over a metric's
 * aggregated inputs ({@code ([revenue] - [cost]) / [revenue]}), checked and worked out once per result row.
 *
 * <p>These are pure functions of the values given, nothing else:</p>
 * <ul>
 *   <li>only the functions in {@link #PACKAGES} (LibFormula's logical, math, rounding and information functions)
 *   less {@link #EXCLUDED}; everything else is refused by name, including what reaches the report's environment
 *   ({@code ENV}), its data sources ({@code SINGLEVALUEQUERY}, {@code MULTIVALUEQUERY}), resources or links, and any
 *   text or date function;</li>
 *   <li>a reference is only one of the metric's inputs; the context has no report, data source or session;</li>
 *   <li>a formula is at most {@link #MAX_LENGTH} characters, with at most {@link #MAX_INPUTS} inputs and
 *   {@link #MAX_ROWS} rows a call; a call runs on a small pool of its own for at most {@link #EVAL_MILLIS} ms.</li>
 * </ul>
 */
public final class MetricFormulas {
  public static final int MAX_LENGTH = 1_000;
  public static final int MAX_INPUTS = 10;
  public static final int MAX_ROWS = 10_000;
  static final long EVAL_MILLIS = 2_000;

  static final List<String> PACKAGES = List.of(
    "org.pentaho.reporting.libraries.formula.function.logical.",
    "org.pentaho.reporting.libraries.formula.function.math.",
    "org.pentaho.reporting.libraries.formula.function.rounding.",
    "org.pentaho.reporting.libraries.formula.function.information." );
  /** Information functions that look at the context or at references rather than at values. */
  static final Set<String> EXCLUDED = Set.of( "HASCHANGED", "INDEX", "LOOKUP", "ISREF", "ERROR" );

  private static final Map<String, Boolean> ALLOWED = new java.util.concurrent.ConcurrentHashMap<>();

  static final ThreadPoolExecutor EVAL = new ThreadPoolExecutor( 1, 4, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> {
    Thread t = new Thread( r, "studio-reporting-metric-formula" );
    t.setDaemon( true );
    return t;
  }, new ThreadPoolExecutor.AbortPolicy() );

  private MetricFormulas() {
  }

  /** Whether a function may be used in a metric's formula. */
  static boolean allowed( String name ) {
    String fn = name.toUpperCase( Locale.ROOT );
    return !EXCLUDED.contains( fn ) && ALLOWED.computeIfAbsent( fn, MetricFormulas::lookUp );
  }

  private static boolean lookUp( String fn ) {
    try {
      Function f = registry().createFunction( fn );
      if ( f == null ) {
        return false;
      }
      String cls = f.getClass().getName();
      return PACKAGES.stream().anyMatch( cls::startsWith );
    } catch ( RuntimeException | LinkageError e ) {
      return false;
    }
  }

  private static FunctionRegistry registry() {
    return CalcColumns.context().getFunctionRegistry();
  }

  /** Why {@code formula} can't be a metric's formula over {@code inputs}, as {message, column?}; null when it can. */
  public static Map<String, Object> problem( String formula, List<String> inputs ) {
    Map<String, Object> e = new LinkedHashMap<>();
    String f = formula == null ? "" : formula.trim();
    if ( f.startsWith( "=" ) ) {
      f = f.substring( 1 );
    }
    if ( f.isBlank() ) {
      e.put( "message", "Enter a formula" );
      return e;
    }
    if ( f.length() > MAX_LENGTH ) {
      e.put( "message", "The formula is too long (at most " + MAX_LENGTH + " characters)" );
      return e;
    }
    if ( inputs.size() > MAX_INPUTS ) {
      e.put( "message", "A metric has at most " + MAX_INPUTS + " inputs" );
      return e;
    }
    // syntax, and references only to the inputs
    Map<String, Object> syntax = CalcColumns.check( f, inputs::contains, new java.util.HashSet<>() );
    if ( syntax != null ) {
      return syntax;
    }
    Formula parsed;
    try {
      parsed = new Formula( f );
    } catch ( ParseException ex ) {
      e.put( "message", "Syntax error" );
      return e;
    }
    List<LValue> stack = new ArrayList<>();
    stack.add( parsed.getRootReference() );
    while ( !stack.isEmpty() ) {
      LValue v = stack.remove( stack.size() - 1 );
      if ( v == null ) {
        continue;
      }
      if ( v instanceof FormulaFunction ) {
        String fn = ( (FormulaFunction) v ).getFunctionName();
        if ( !allowed( fn ) ) {
          e.put( "message", fn.toUpperCase( Locale.ROOT ) + "() can't be used in a metric: only arithmetic, logical and number functions can" );
          int at = f.toUpperCase( Locale.ROOT ).indexOf( fn.toUpperCase( Locale.ROOT ) + "(" );
          if ( at >= 0 ) {
            e.put( "column", at + 1 );
          }
          return e;
        }
      } else if ( v instanceof ContextLookup && !inputs.contains( ( (ContextLookup) v ).getName() ) ) {
        e.put( "message", "Unknown input [" + ( (ContextLookup) v ).getName() + "]" );
        return e;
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

  /**
   * The formula's value for each row of input values ({@code rows[r][i]} is input {@code inputs[i]}); a row whose
   * value can't be worked out (a division by zero, an input the formula uses without a value) gives null.
   *
   * @throws Json.BadRequest when the formula is refused or the call is too big
   * @throws TimeoutException when it takes longer than {@link #EVAL_MILLIS} ms, or the pool is busy
   */
  public static List<Double> evaluate( String formula, List<String> inputs, List<List<Object>> rows ) throws Exception {
    Map<String, Object> why = problem( formula, inputs );
    if ( why != null ) {
      throw new Json.BadRequest( String.valueOf( why.get( "message" ) ) );
    }
    if ( rows.size() > MAX_ROWS ) {
      throw new Json.BadRequest( "Too many rows (at most " + MAX_ROWS + ")" );
    }
    String f = formula.trim().startsWith( "=" ) ? formula.trim().substring( 1 ) : formula.trim();
    Future<List<Double>> run;
    try {
      run = EVAL.submit( () -> work( f, inputs, rows ) );
    } catch ( RejectedExecutionException e ) {
      throw new TimeoutException( "The server is busy working out other metrics; try again" );
    }
    try {
      return run.get( EVAL_MILLIS, TimeUnit.MILLISECONDS );
    } catch ( TimeoutException e ) {
      run.cancel( true );
      throw new TimeoutException( "The metric's formula took too long" );
    } catch ( java.util.concurrent.ExecutionException e ) {
      throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
    }
  }

  private static List<Double> work( String f, List<String> inputs, List<List<Object>> rows ) throws Exception {
    Map<String, Integer> index = new HashMap<>();
    for ( int i = 0; i < inputs.size(); i++ ) {
      index.put( inputs.get( i ), i );
    }
    java.util.Set<String> refs = new java.util.HashSet<>();
    CalcColumns.check( f, inputs::contains, refs );
    List<Integer> used = new ArrayList<>();
    refs.forEach( r -> used.add( index.get( r ) ) );
    Values ctx = new Values( CalcColumns.context(), index );
    Formula formula = new Formula( f );
    formula.initialize( ctx );
    List<Double> out = new ArrayList<>( rows.size() );
    for ( List<Object> r : rows ) {
      if ( Thread.currentThread().isInterrupted() ) {
        throw new InterruptedException();
      }
      if ( used.stream().anyMatch( i -> i >= r.size() || !( r.get( i ) instanceof Number ) ) ) {
        // an input without a value: no value, rather than one worked out as if it were nothing
        out.add( null );
        continue;
      }
      ctx.row = r;
      Object v = formula.evaluate();
      out.add( v instanceof ErrorValue || !( v instanceof Number ) || !Double.isFinite( ( (Number) v ).doubleValue() ) ? null
        : ( (Number) v ).doubleValue() );
    }
    return out;
  }

  /** Resolves [input] to the current row's value; there is nothing else to resolve. */
  private static final class Values extends DefaultFormulaContext {
    private final FormulaContext base;
    private final Map<String, Integer> index;
    List<Object> row;

    Values( FormulaContext base, Map<String, Integer> index ) {
      super( base.getConfiguration(), Locale.US, TimeZone.getTimeZone( "UTC" ) );
      this.base = base;
      this.index = index;
    }

    @Override
    public Object resolveReference( Object name ) {
      Integer i = index.get( Objects.toString( name ) );
      if ( i == null || row == null || i >= row.size() ) {
        return null;
      }
      Object v = row.get( i );
      return v instanceof Number ? new java.math.BigDecimal( v.toString() ) : null;
    }

    @Override
    public boolean isReferenceDirty( Object name ) {
      return true;
    }

    @Override
    public FunctionRegistry getFunctionRegistry() {
      return base.getFunctionRegistry();
    }
  }

  /** Reads a request's input names. */
  static List<String> inputs( JsonNode req ) {
    List<String> out = new ArrayList<>();
    req.path( "inputs" ).forEach( n -> out.add( n.asText() ) );
    return out;
  }
}
