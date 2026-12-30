/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.libraries.formula.ErrorValue;
import org.pentaho.reporting.libraries.formula.Formula;
import org.pentaho.reporting.libraries.formula.typing.ArrayCallback;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Prompt rules (CWBA-103) applied when a report runs (editor, exports, schedules), on the report's prompt filters
 * ({@code filters[].prompt}):
 * <pre>
 * "prompt": {"label": "From", "control": "date", "defaultFormula": "DATE(YEAR(TODAY());MONTH(TODAY());1)",
 *            "validation": {"required": true, "min": "2003-01-01", "max": "2005-12-31", "pattern": "...", "message": "..."}}
 * </pre>
 * A prompt without a value for this run takes its default formula's value (evaluated now, so a schedule gets
 * this month's first day each time); otherwise the saved value applies. Values are checked: dates must be real
 * dates, then the prompt's own rules; a failure stops the run with the prompt's label and message.
 */
public final class PromptRules {
  static final int MAX_FORMULA = 1000;

  private PromptRules() {
  }

  /** This run's prompt values with formula defaults filled in, all validated. */
  public static Map<String, List<String>> resolve( JsonNode file, Map<String, List<String>> given ) {
    Map<String, List<String>> out = new LinkedHashMap<>( given );
    for ( JsonNode f : file.path( "filters" ) ) {
      JsonNode prompt = f.path( "prompt" );
      String id = Json.text( f, "id", null );
      if ( id == null ) {
        continue;
      }
      String formula = Json.text( prompt, "defaultFormula", "" ).trim();
      if ( !out.containsKey( id ) && !formula.isEmpty() ) {
        out.put( id, evaluate( formula, Json.text( prompt, "control", "" ), Json.text( f, "dataType", "" ) ) );
      }
      if ( out.containsKey( id ) || prompt.isObject() ) {
        validate( f, out.get( id ) );
      }
    }
    return out;
  }

  /** The value(s) of a formula: dates as yyyy-mm-dd (or with time for datetime prompts), lists for arrays. */
  public static List<String> evaluate( String formula, String control, String dataType ) {
    String f = formula.startsWith( "=" ) ? formula.substring( 1 ) : formula;
    if ( f.length() > MAX_FORMULA ) {
      throw new Json.BadRequest( "The default formula is too long" );
    }
    java.util.Map<String, Object> err = CalcColumns.check( f, name -> false, new HashSet<>() );
    if ( err != null ) {
      throw new Json.BadRequest( "Default formula: " + err.get( "message" ) + ( err.get( "column" ) != null ? " (position " + err.get( "column" ) + ")" : "" ) );
    }
    Object v;
    try {
      Formula fx = new Formula( f );
      fx.initialize( CalcColumns.context() );
      v = fx.evaluate();
    } catch ( Exception e ) {
      throw new Json.BadRequest( "Default formula: " + e.getMessage() );
    }
    if ( v instanceof ErrorValue ) {
      throw new Json.BadRequest( "Default formula failed: " + ( (ErrorValue) v ).getErrorMessage( java.util.Locale.US ) );
    }
    List<String> out = new ArrayList<>();
    if ( v instanceof ArrayCallback ) {
      ArrayCallback a = (ArrayCallback) v;
      try {
        for ( int r = 0; r < a.getRowCount(); r++ ) {
          for ( int c = 0; c < a.getColumnCount(); c++ ) {
            out.add( text( a.getValue( r, c ), control, dataType ) );
          }
        }
      } catch ( Exception e ) {
        throw new Json.BadRequest( "Default formula: " + e.getMessage() );
      }
    } else if ( v != null ) {
      out.add( text( v, control, dataType ) );
    }
    return out;
  }

  static String text( Object v, String control, String dataType ) {
    if ( v instanceof Date ) {
      return new SimpleDateFormat( "datetime".equals( control ) ? "yyyy-MM-dd'T'HH:mm" : "yyyy-MM-dd" ).format( (Date) v );
    }
    if ( v instanceof Number ) {
      BigDecimal d = new BigDecimal( v.toString() ).stripTrailingZeros();
      // a date prompt given a number: a spreadsheet serial date (days since 1899-12-30), as TODAY()+0 can produce
      if ( "DATE".equals( dataType ) || "date".equals( control ) ) {
        return java.time.LocalDate.of( 1899, 12, 30 ).plusDays( d.longValue() ).toString();
      }
      return d.toPlainString();
    }
    return String.valueOf( v );
  }

  /** Dates must be real; then required, min / max (numbers, dates) and pattern (text), with the prompt's message. */
  static void validate( JsonNode filter, List<String> values ) {
    JsonNode prompt = filter.path( "prompt" );
    String label = Json.text( prompt, "label", Json.text( filter, "caption", Json.text( filter, "column", "prompt" ) ) );
    JsonNode rules = prompt.path( "validation" );
    String message = Json.text( rules, "message", "" ).trim();
    String type = Json.text( filter, "dataType", "" );
    boolean date = "DATE".equals( type ) || "date".equals( Json.text( prompt, "control", "" ) ) || "datetime".equals( Json.text( prompt, "control", "" ) );
    List<String> vals = values == null ? List.of() : values;
    if ( values != null && vals.stream().allMatch( String::isBlank ) && rules.path( "required" ).asBoolean( false ) ) {
      throw new Json.BadRequest( label + ": " + ( message.isEmpty() ? "a value is required" : message ) );
    }
    for ( String v : vals ) {
      if ( v == null || v.isBlank() ) {
        continue;
      }
      String d = v.length() >= 10 ? v.substring( 0, 10 ) : v;
      if ( date && !MqlFormula.validDate( d ) ) {
        throw new Json.BadRequest( label + ": '" + v + "' is not a valid date (yyyy-mm-dd)" );
      }
      String min = Json.text( rules, "min", "" );
      String max = Json.text( rules, "max", "" );
      if ( !min.isEmpty() && compare( v, min, date, type ) < 0 || !max.isEmpty() && compare( v, max, date, type ) > 0 ) {
        throw new Json.BadRequest( label + ": " + ( message.isEmpty()
          ? "'" + v + "' must be " + ( min.isEmpty() ? "at most " + max : max.isEmpty() ? "at least " + min : "between " + min + " and " + max )
          : message ) );
      }
      String pattern = Json.text( rules, "pattern", "" );
      if ( !pattern.isEmpty() ) {
        boolean ok;
        try {
          ok = pattern.length() <= 200 && v.length() <= 1000 && Pattern.compile( pattern ).matcher( v ).matches();
        } catch ( PatternSyntaxException e ) {
          throw new Json.BadRequest( label + ": the validation pattern is not valid" );
        }
        if ( !ok ) {
          throw new Json.BadRequest( label + ": " + ( message.isEmpty() ? "'" + v + "' is not in the expected form" : message ) );
        }
      }
    }
  }

  private static int compare( String v, String bound, boolean date, String type ) {
    if ( date ) {
      return v.substring( 0, Math.min( 10, v.length() ) ).compareTo( bound.substring( 0, Math.min( 10, bound.length() ) ) );
    }
    if ( "NUMERIC".equals( type ) ) {
      try {
        return new BigDecimal( v.trim() ).compareTo( new BigDecimal( bound.trim() ) );
      } catch ( NumberFormatException e ) {
        throw new Json.BadRequest( "'" + v + "' is not a number" );
      }
    }
    return v.compareTo( bound );
  }
}
