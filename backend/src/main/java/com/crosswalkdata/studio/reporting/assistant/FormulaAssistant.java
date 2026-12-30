/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Completion;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Model;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Outcome;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Unusable;
import com.crosswalkdata.studio.reporting.designer.DesignerFormulas;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.block;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.cap;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.nullable;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.object;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.parse;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.str;

/**
 * Writes, explains and fixes report formulas (CWBA-1008). The language model sees the report's field names, types and
 * labels and the engine's function names, never data values. Every formula it proposes is checked by the report
 * engine (the parser and the functions the web designer allows) and may name only the report's own fields; one that
 * fails is sent back once with the engine's error, and if it fails again it is shown with that error and not offered.
 * Nothing is applied here: the author puts a proposal in the formula editor and saves it there.
 */
public final class FormulaAssistant {

  /** What the author asks for. */
  public enum Mode { WRITE, EXPLAIN, FIX }

  /**
   * Which editor asks (CWBA-1015): the report designer's (formulas start with "=") or a quick report's calculated
   * column (no "=", checked by Quick's own formula check against the quick report's and its model's fields).
   */
  public enum Editor {
    DESIGNER( DesignerFormulas.MAX_LENGTH, "" ),
    QUICK( com.crosswalkdata.studio.reporting.prd.CalcColumns.MAX_FORMULA, String.join( "\n",
      "",
      "This formula is a calculated column of a quick report: write it WITHOUT a leading \"=\". Name fields by their",
      "<catalog> name in square brackets, [name], even when they have a label; separate function arguments with \";\"." ) );

    final int longest;
    final String note;

    Editor( int longest, String note ) {
      this.longest = longest;
      this.note = note;
    }

    String formula( String proposed ) {
      if ( this == DESIGNER ) {
        return withEquals( proposed );
      }
      String t = proposed == null ? "" : proposed.trim();
      return t.startsWith( "=" ) ? t.substring( 1 ).trim() : t;
    }
  }

  /** More fields than this and only the first are described. */
  static final int MAX_FIELDS = 400;

  /** The report engine's check of a formula: {ok, error: {message, start, end}, references, ...}. */
  public interface Checker extends Function<String, JsonNode> {
  }

  static final Checker ENGINE = DesignerFormulas::check;

  private FormulaAssistant() {
  }

  static final String INSTRUCTIONS = String.join( "\n",
    "You help a report author with a formula in a report designer. Formulas are OpenFormula, as in spreadsheets, and",
    "start with \"=\". A field of the report is written in square brackets, [Field name], or [\"name\"] when the name has",
    "brackets or quotes in it. Text values are in double quotes. The <catalog> lists the report's fields (name, value type,",
    "where it comes from, and a label when it has one) and the formula functions the report may use. Use only those.",
    "",
    "- mode \"write\": write the formula the request asks for. Answer action \"formula\" with the formula and a short",
    "  explanation (one to three sentences, in the author's language) of what it does.",
    "- mode \"fix\": the <formula> fails with the <engine-error>. Answer action \"formula\" with the corrected formula and a",
    "  short explanation of what was wrong. Keep what the formula meant to do.",
    "- mode \"explain\": explain the <formula> in plain words, in the author's language, step by step when it is long.",
    "  Answer action \"explain\" with the explanation; formula null.",
    "- action \"ask\": the request is unclear, or the report has no field it needs. Ask one short question in the author's",
    "  language instead of guessing.",
    "If the message includes an error from a previous attempt, fix what caused it.",
    "",
    ReportAssistant.DATA_RULE.replace( "names and descriptions of data, categories and\nfields", "names and labels of the report's\nfields" ) );

  static Map<String, Object> schema() {
    Map<String, Object> p = new LinkedHashMap<>();
    p.put( "action", Map.of( "type", "string", "enum", List.of( "formula", "explain", "ask" ) ) );
    p.put( "formula", nullable( str() ) );
    p.put( "explanation", nullable( str() ) );
    p.put( "question", nullable( str() ) );
    return object( p );
  }

  /** The report's field names, from the designer's field list ({@code {fields: [{name, type, source, label}]}}). */
  static Set<String> names( JsonNode fields ) {
    Set<String> out = new LinkedHashSet<>();
    for ( JsonNode f : fields.path( "fields" ) ) {
      String n = Json.text( f, "name", "" );
      if ( !n.isEmpty() ) {
        out.add( n );
      }
    }
    return out;
  }

  /** The catalog the model reads: the fields (no values) and the allowed function names. */
  static Map<String, Object> catalog( JsonNode fields, List<String> functions ) {
    List<Map<String, Object>> fs = new ArrayList<>();
    for ( JsonNode f : fields.path( "fields" ) ) {
      if ( fs.size() >= MAX_FIELDS ) {
        break;
      }
      String n = Json.text( f, "name", "" );
      if ( n.isEmpty() ) {
        continue;
      }
      Map<String, Object> c = new LinkedHashMap<>();
      c.put( "name", n );
      String type = Json.text( f, "type", "" );
      c.put( "type", type.substring( type.lastIndexOf( '.' ) + 1 ) );
      c.put( "from", Json.text( f, "source", "table" ) );
      String label = Json.text( f, "label", "" );
      if ( !label.isBlank() ) {
        c.put( "label", label );
      }
      // CWBA-1015: a model field's description, when it has one
      String description = Json.text( f, "description", "" );
      if ( !description.isBlank() ) {
        c.put( "description", cap( description, QUICK_TEXT ) );
      }
      fs.add( c );
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "fields", fs );
    out.put( "functions", functions );
    return out;
  }

  /** The function names the web designer allows, from the engine's catalog. */
  static List<String> functionNames( JsonNode catalog ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode c : catalog.path( "categories" ) ) {
      for ( JsonNode f : c.path( "functions" ) ) {
        if ( !f.has( "restricted" ) ) {
          out.add( Json.text( f, "name", "" ) );
        }
      }
    }
    return out;
  }

  /** The longest field name, label or description a quick report may send (CWBA-1015). */
  static final int QUICK_TEXT = 300;

  /**
   * A quick report's fields as its calculated-column dialog sends them ({@code [{name, label, type, from,
   * description}]}), in the designer's field-list shape. Names and words only: anything else is refused, not dropped.
   */
  public static JsonNode quickFields( JsonNode sent ) throws Unusable {
    if ( !sent.isArray() || sent.isEmpty() ) {
      throw new Unusable( "The report has no fields to write a formula with." );
    }
    if ( sent.size() > MAX_FIELDS ) {
      throw new Unusable( "The report has too many fields for the assistant (at most " + MAX_FIELDS + ")." );
    }
    ObjectNode out = Json.MAPPER.createObjectNode();
    com.fasterxml.jackson.databind.node.ArrayNode list = out.putArray( "fields" );
    for ( JsonNode f : sent ) {
      String name = Json.text( f, "name", "" );
      if ( !f.isObject() || name.isBlank() ) {
        throw new Unusable( "Each field needs a name." );
      }
      ObjectNode c = list.addObject();
      for ( String k : new String[] { "name", "label", "type", "from", "description" } ) {
        JsonNode v = f.path( k );
        if ( v.isMissingNode() || v.isNull() ) {
          continue;
        }
        if ( !v.isTextual() || v.asText().length() > QUICK_TEXT ) {
          throw new Unusable( "A field's " + k + " can't be read (text of at most " + QUICK_TEXT + " characters)." );
        }
        c.put( "from".equals( k ) ? "source" : k, v.asText() );
      }
    }
    return out;
  }

  static void checkInput( Mode mode, String request, String formula ) throws Unusable {
    if ( request != null && request.length() > ReportAssistant.MAX_REQUEST ) {
      throw new Unusable( "That request is too long (at most " + ReportAssistant.MAX_REQUEST + " characters)." );
    }
    if ( formula != null && formula.length() > DesignerFormulas.MAX_LENGTH ) {
      throw new Unusable( "That formula is too long for the assistant." );
    }
    if ( mode == Mode.WRITE && ( request == null || request.isBlank() ) ) {
      throw new Unusable( "Say what the formula should work out." );
    }
    if ( mode != Mode.WRITE && ( formula == null || formula.isBlank() || "=".equals( formula.trim() ) ) ) {
      throw new Unusable( mode == Mode.FIX ? "There is no formula to fix." : "There is no formula to explain." );
    }
  }

  /**
   * One request: {@code {action: "formula", formula, explanation}}, {@code {action: "explain", explanation}}, {@code
   * {action: "ask", question}}, or {@code {action: "unfixed", formula, explanation, error}} when the engine refused the
   * proposal twice. {@code fields} is the report's field list as the designer reads it for the author.
   */
  public static Outcome help( Model model, Checker engine, Mode mode, String request, String formula, JsonNode fields, List<String> functions )
    throws Exception {
    return help( Editor.DESIGNER, model, engine, mode, request, formula, fields, functions );
  }

  /** {@link #help(Model, Checker, Mode, String, String, JsonNode, List)} for either editor (CWBA-1015). */
  public static Outcome help( Editor editor, Model model, Checker engine, Mode mode, String request, String formula, JsonNode fields,
                              List<String> functions ) throws Exception {
    checkInput( mode, request, formula );
    Set<String> names = names( fields );
    StringBuilder base = new StringBuilder();
    base.append( block( "mode", mode.name().toLowerCase( java.util.Locale.ROOT ) ) );
    if ( request != null && !request.isBlank() ) {
      base.append( block( "request", request.trim() ) );
    }
    if ( formula != null && !formula.isBlank() ) {
      base.append( block( "formula", formula ) );
    }
    if ( mode == Mode.FIX ) {
      // the engine's own error, never one the browser sends
      JsonNode now = engine.apply( formula );
      String err = now.path( "ok" ).asBoolean( false ) ? "The engine accepts it, but the author says it doesn't work as meant."
        : Json.text( now.path( "error" ), "message", "The formula doesn't parse" );
      base.append( block( "engine-error", err ) );
    }
    base.append( block( "catalog", catalog( fields, functions ) ) );
    int calls = 0;
    long in = 0;
    long out = 0;
    String error = null;
    JsonNode answer = null;
    JsonNode lastError = null;
    for ( int attempt = 0; attempt < 2; attempt++ ) {
      String user = error == null ? base.toString() : base + "Your previous answer:\n" + answer + "\nIt was refused: " + error + "\n";
      Completion c = model.complete( INSTRUCTIONS + editor.note, user, schema() );
      calls++;
      in += c.inputTokens();
      out += c.outputTokens();
      try {
        answer = parse( c.text() );
      } catch ( Unusable e ) {
        error = e.getMessage();
        answer = null;
        continue;
      }
      String action = Json.text( answer, "action", "" );
      if ( "ask".equals( action ) ) {
        String q = Json.text( answer, "question", "" );
        return new Outcome( ReportAssistant.ask( q.isBlank() ? "Could you say more about the formula you want?" : q ), calls, in, out );
      }
      if ( mode == Mode.EXPLAIN ) {
        String why = Json.text( answer, "explanation", "" );
        if ( why.isBlank() ) {
          error = "the explanation is empty";
          continue;
        }
        ObjectNode o = Json.MAPPER.createObjectNode();
        o.put( "action", "explain" ).put( "explanation", cap( why, 2000 ) );
        return new Outcome( o, calls, in, out );
      }
      String proposed = editor.formula( Json.text( answer, "formula", "" ) );
      String why = cap( Json.text( answer, "explanation", "" ), 1000 );
      ObjectNode o = Json.MAPPER.createObjectNode();
      o.put( "formula", proposed ).put( "explanation", why );
      JsonNode checked = check( engine, proposed, names, editor.longest );
      if ( checked == null ) {
        o.put( "action", "formula" );
        return new Outcome( o, calls, in, out );
      }
      lastError = checked;
      error = Json.text( checked, "message", "the engine refused it" );
      if ( attempt == 1 ) {
        o.put( "action", "unfixed" );
        o.set( "error", checked );
        return new Outcome( o, calls, in, out );
      }
    }
    // two answers that couldn't be read at all
    throw new ReportAssistant.Refused( error == null ? "no answer" : error, calls, in, out );
  }

  /** The engine's error for a proposal, as {message, start, end}; null when it may be offered. */
  static JsonNode check( Checker engine, String formula, Set<String> names ) {
    return check( engine, formula, names, DesignerFormulas.MAX_LENGTH );
  }

  static JsonNode check( Checker engine, String formula, Set<String> names, int longest ) {
    if ( formula.replace( "=", "" ).isBlank() ) {
      return Json.MAPPER.createObjectNode().put( "message", "The formula is empty" ).put( "start", 0 ).put( "end", 0 );
    }
    if ( formula.length() > longest ) {
      return Json.MAPPER.createObjectNode().put( "message", "The formula is too long" ).put( "start", 0 ).put( "end", 0 );
    }
    JsonNode c = engine.apply( formula );
    if ( !c.path( "ok" ).asBoolean( false ) ) {
      JsonNode e = c.path( "error" );
      return e.isObject() ? e : Json.MAPPER.createObjectNode().put( "message", "The formula doesn't parse" );
    }
    for ( JsonNode r : c.path( "references" ) ) {
      if ( !names.contains( r.asText() ) ) {
        int at = Math.max( 0, formula.indexOf( r.asText() ) );
        return Json.MAPPER.createObjectNode().put( "message", "[" + r.asText() + "] isn't a field of this report" ).put( "start", at )
          .put( "end", at + r.asText().length() );
      }
    }
    return null;
  }

  static String withEquals( String f ) {
    String t = f == null ? "" : f.trim();
    return t.startsWith( "=" ) || t.regionMatches( true, 0, "openformula:", 0, 12 ) ? t : "=" + t;
  }
}
