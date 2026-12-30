/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Run values in the title, subtitle and header/footer text (CWBA-176):
 * <pre>"Sales – {prompt:f_line}"   the run's values of that prompt filter, comma-separated ("All" when none)
 * "Top customer: {field:CUSTOMERNAME}"   the first row's value of that field</pre>
 * In the engine's outputs the text becomes a formula on the element ({@code CSVTEXT} of the report parameter,
 * the field of the first row, as the report header sees it), so a .prpt opened in Report Designer keeps them live.
 * Excel's print header/footer is plain text and gets the values of this run.
 */
final class TitleTokens {
  static final Pattern TOKEN = Pattern.compile( "\\{(prompt|field):([^{}]{1,100})\\}" );
  static final int MAX_TOKENS = 10;

  private TitleTokens() {
  }

  static boolean has( String text ) {
    return text != null && TOKEN.matcher( text ).find();
  }

  /** The filter ids a token may name: the report's prompt filters. */
  static Set<String> prompts( JsonNode file ) {
    Set<String> out = new LinkedHashSet<>();
    for ( JsonNode f : file.path( "filters" ) ) {
      String op = Json.text( f, "op", "" );
      if ( f.path( "prompt" ).isObject() && !"IS_NULL".equals( op ) && !"NOT_NULL".equals( op ) ) {
        out.add( Json.text( f, "id", "" ) );
      }
    }
    return out;
  }

  /** Rejects unknown prompts and fields, with the token in the message. */
  static void check( String text, JsonNode file, String where ) {
    if ( !has( text ) ) {
      return;
    }
    Set<String> prompts = prompts( file );
    Set<String> fields = CalcColumns.allFields( file );
    Matcher m = TOKEN.matcher( text );
    int n = 0;
    while ( m.find() ) {
      if ( ++n > MAX_TOKENS ) {
        throw new Json.BadRequest( where + ": at most " + MAX_TOKENS + " {prompt:…}/{field:…} values" );
      }
      String name = m.group( 2 );
      boolean ok = "prompt".equals( m.group( 1 ) ) ? prompts.contains( name ) : fields.contains( name );
      if ( !ok ) {
        throw new Json.BadRequest( where + ": " + m.group() + " is not a "
          + ( "prompt".equals( m.group( 1 ) ) ? "prompt of this report" : "field of this report" ) );
      }
    }
  }

  /**
   * The engine formula for the text: literals and token values joined with &amp;. A prompt that is a report
   * parameter is read live ({@code engineParams}); any other prompt (dates, text matches) is fixed for the run,
   * so its value is written in.
   */
  static String formula( String text, Set<String> engineParams, Map<String, List<String>> values ) {
    List<String> parts = new ArrayList<>();
    Matcher m = TOKEN.matcher( text );
    int at = 0;
    while ( m.find() ) {
      if ( m.start() > at ) {
        parts.add( literal( text.substring( at, m.start() ) ) );
      }
      String ref = "[" + m.group( 2 ).replace( "]", "" ) + "]";
      if ( "prompt".equals( m.group( 1 ) ) && !engineParams.contains( m.group( 2 ) ) ) {
        parts.add( literal( resolve( m.group(), values, f -> null ) ) );
        at = m.end();
        continue;
      }
      parts.add( "prompt".equals( m.group( 1 ) )
        // a multi-select parameter is an array; CSVTEXT joins it (and a single value) with commas
        ? "IF(ISBLANK(" + ref + ");\"All\";SUBSTITUTE(CSVTEXT(" + ref + ";FALSE();\",\");\",\";\", \"))"
        : "IF(ISBLANK(" + ref + ");\"\";TEXT(" + ref + "))" );
      at = m.end();
    }
    if ( at < text.length() ) {
      parts.add( literal( text.substring( at ) ) );
    }
    return "=" + String.join( " & ", parts );
  }

  private static String literal( String s ) {
    return "\"" + s.replace( "\"", "\"\"" ) + "\"";
  }

  /** Makes a label show the text with its values: the formula as the element's value (static text as fallback). */
  static void bind( Element e, String text, Set<String> engineParams, Map<String, List<String>> values ) {
    if ( !has( text ) ) {
      return;
    }
    FormulaExpression f = new FormulaExpression();
    f.setFormula( formula( text, engineParams, values ) );
    e.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, f );
  }

  /** The text with this run's values (for Excel's print header/footer, which is not evaluated per row). */
  static String resolve( String text, Map<String, List<String>> prompts, Function<String, Object> firstRow ) {
    if ( !has( text ) ) {
      return text;
    }
    StringBuilder b = new StringBuilder();
    Matcher m = TOKEN.matcher( text );
    while ( m.find() ) {
      String v;
      if ( "prompt".equals( m.group( 1 ) ) ) {
        List<String> vs = prompts.get( m.group( 2 ) );
        v = vs == null || vs.stream().allMatch( x -> x == null || x.isBlank() ) ? "All" : String.join( ", ", vs );
      } else {
        Object o = firstRow.apply( m.group( 2 ) );
        v = o == null ? "" : o instanceof Double && (Double) o % 1 == 0 ? String.valueOf( ( (Double) o ).longValue() ) : String.valueOf( o );
      }
      m.appendReplacement( b, Matcher.quoteReplacement( v ) );
    }
    m.appendTail( b );
    return b.toString();
  }

  /** The prompt values of a run: this run's values, else the values saved with the report's query. */
  static Map<String, List<String>> runValues( JsonNode file, Map<String, List<String>> given ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for ( JsonNode f : file.path( "exec" ).path( "query" ).path( "filters" ) ) {
      String p = Json.text( f, "param", null );
      if ( p != null ) {
        List<String> vs = new ArrayList<>();
        f.path( "values" ).forEach( v -> vs.add( v.asText() ) );
        out.put( p, vs );
      }
    }
    out.putAll( given );
    return out;
  }
}
