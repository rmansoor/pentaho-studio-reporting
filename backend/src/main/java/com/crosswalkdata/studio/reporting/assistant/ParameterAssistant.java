/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Completion;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Model;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Outcome;
import com.crosswalkdata.studio.reporting.assistant.ReportAssistant.Unusable;
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.arrayOf;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.block;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.cap;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.nullable;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.object;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.parse;
import static com.crosswalkdata.studio.reporting.assistant.ReportAssistant.str;

/**
 * Proposes report parameters from a description (CWBA-1009): their names, labels, types, whether they offer a list of
 * values (a column's values), defaults (a value or a formula), and a filter on one of the report's query columns.
 * The language model sees the report's field names, types and labels, the parameters it has and the system values
 * (env::username...), never data values or query texts. Every proposal is checked here: columns must be the report's
 * own, names new, default values of the parameter's type, and default formulas are checked by the report engine and may
 * name only system values and parameters. The designer turns an accepted proposal into parameters, list queries and
 * the query's filter, which the author reviews and applies as one change.
 */
public final class ParameterAssistant {

  /** At most this many parameters in one proposal. */
  static final int MAX_PARAMETERS = 8;

  static final Set<String> TYPES = Set.of( "text", "number", "date" );
  static final Set<String> OPS = Set.of( "=", ">=", "<=", "in" );

  /** A name the designer can put in a query as ${name} without quoting. */
  private static final Pattern NAME = Pattern.compile( "[A-Za-z][A-Za-z0-9_]{0,63}" );

  private ParameterAssistant() {
  }

  static final String INSTRUCTIONS = String.join( "\n",
    "You help a report author add parameters to a report: the values a viewer chooses before the report runs, such as a",
    "date range or a region. The <catalog> lists the report's fields: its query's columns (from \"table\"), its",
    "parameters (from \"parameter\"), its functions (from \"expression\"), the system values (from \"environment\", such as",
    "env::username, the viewer's user name) and the formula functions a default may use. Use only those.",
    "",
    "Answer action \"parameters\" with the new parameters (at most " + MAX_PARAMETERS + ") and a short explanation, in the",
    "author's language, of what they do. For each parameter:",
    "- name: a new name, letters, digits and _ only, starting with a letter (for example StartDate, Region).",
    "- label: what the viewer sees, in the author's language.",
    "- type: \"text\", \"number\" or \"date\", matching the column it filters.",
    "- multi: true when the viewer may choose several values.",
    "- mandatory: true when the report needs a value to run.",
    "- values: the query column whose distinct values the viewer chooses from (a list), or null for a typed value.",
    "- default: a fixed default value (a date as yyyy-MM-dd, a number with a dot), or null.",
    "- defaultFormula: a default worked out when the report runs, as an OpenFormula starting with \"=\", or null. It may",
    "  use only system values ([env::username], [env::locale]...), other parameters and the functions listed, for example",
    "  =TODAY() or =DATE(YEAR(TODAY());1;1). Give default or defaultFormula, not both.",
    "- filter: {column, op} to keep only the query's rows that match: op \"=\" for one value, \"in\" when multi is true,",
    "  \">=\" and \"<=\" for the start and end of a range (two parameters on the same column). null when the parameter",
    "  doesn't filter rows.",
    "Only use what the report has. If the request needs something it doesn't have (a column, or a system value such as the",
    "user's region that isn't listed), say so in the explanation and leave it out, or ask.",
    "action \"ask\": the request is unclear. Ask one short question in the author's language instead of guessing.",
    "If the message includes errors from a previous attempt, fix what caused them.",
    "",
    ReportAssistant.DATA_RULE.replace( "names and descriptions of data, categories and\nfields", "names and labels of the report's\nfields" ) );

  static Map<String, Object> schema() {
    Map<String, Object> filter = new LinkedHashMap<>();
    filter.put( "column", str() );
    filter.put( "op", Map.of( "type", "string", "enum", new ArrayList<>( OPS ) ) );
    Map<String, Object> p = new LinkedHashMap<>();
    p.put( "name", str() );
    p.put( "label", str() );
    p.put( "type", Map.of( "type", "string", "enum", new ArrayList<>( TYPES ) ) );
    p.put( "multi", Map.of( "type", "boolean" ) );
    p.put( "mandatory", Map.of( "type", "boolean" ) );
    p.put( "values", nullable( str() ) );
    p.put( "default", nullable( str() ) );
    p.put( "defaultFormula", nullable( str() ) );
    p.put( "filter", nullable( object( filter ) ) );
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "action", Map.of( "type", "string", "enum", List.of( "parameters", "ask" ) ) );
    out.put( "parameters", arrayOf( object( p ) ) );
    out.put( "explanation", nullable( str() ) );
    out.put( "question", nullable( str() ) );
    return object( out );
  }

  /** The report's fields by where they come from ("table", "parameter", "environment", "expression"). */
  record Fields( Map<String, String> columns, Set<String> parameters, Set<String> system, Set<String> all ) {

    static Fields of( JsonNode fields ) {
      Map<String, String> columns = new LinkedHashMap<>();
      Set<String> parameters = new LinkedHashSet<>();
      Set<String> system = new LinkedHashSet<>();
      Set<String> all = new LinkedHashSet<>();
      for ( JsonNode f : fields.path( "fields" ) ) {
        String n = Json.text( f, "name", "" );
        if ( n.isEmpty() ) {
          continue;
        }
        all.add( n );
        switch ( Json.text( f, "source", "table" ) ) {
          case "table" -> columns.put( n, kind( Json.text( f, "type", "" ) ) );
          case "parameter" -> parameters.add( n );
          case "environment" -> system.add( n );
          default -> {
            // functions and expressions: their values come after the parameters
          }
        }
      }
      return new Fields( columns, parameters, system, all );
    }
  }

  /** text, number or date, from a Java type name. */
  static String kind( String javaType ) {
    String t = javaType == null ? "" : javaType;
    if ( t.contains( "Date" ) || t.contains( "Timestamp" ) || t.contains( "Time" ) ) {
      return "date";
    }
    if ( t.contains( "Integer" ) || t.contains( "Long" ) || t.contains( "Short" ) || t.contains( "Double" ) || t.contains( "Float" )
      || t.contains( "BigDecimal" ) || t.contains( "BigInteger" ) || t.contains( "Number" ) || t.contains( "Byte" ) ) {
      return "number";
    }
    return "text";
  }

  static void checkInput( String request ) throws Unusable {
    if ( request == null || request.isBlank() ) {
      throw new Unusable( "Say which parameters the report should ask for." );
    }
    if ( request.length() > ReportAssistant.MAX_REQUEST ) {
      throw new Unusable( "That request is too long (at most " + ReportAssistant.MAX_REQUEST + " characters)." );
    }
  }

  /**
   * One request: {@code {action: "parameters", parameters: [...], explanation}}, {@code {action: "ask", question}}, or
   * {@code {action: "unchecked", parameters, explanation, errors: [...]}} when the proposal failed the checks twice (shown,
   * not offered). {@code fields} is the stored report's field list as the designer reads it for the author.
   */
  public static Outcome help( Model model, FormulaAssistant.Checker engine, String request, JsonNode fields, List<String> functions )
    throws Exception {
    checkInput( request );
    Fields f = Fields.of( fields );
    String base = block( "request", request.trim() ) + block( "catalog", FormulaAssistant.catalog( fields, functions ) );
    int calls = 0;
    long in = 0;
    long out = 0;
    String error = null;
    JsonNode answer = null;
    for ( int attempt = 0; attempt < 2; attempt++ ) {
      String user = error == null ? base : base + "Your previous answer:\n" + answer + "\nIt was refused: " + error + "\n";
      Completion c = model.complete( INSTRUCTIONS, user, schema() );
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
      if ( "ask".equals( Json.text( answer, "action", "" ) ) ) {
        String q = Json.text( answer, "question", "" );
        return new Outcome( ReportAssistant.ask( q.isBlank() ? "Which values should the viewer choose?" : q ), calls, in, out );
      }
      ArrayNode ps = Json.MAPPER.createArrayNode();
      List<String> errors = new ArrayList<>();
      Set<String> taken = new LinkedHashSet<>( f.all() );
      Set<String> proposed = new LinkedHashSet<>();
      for ( JsonNode p : answer.path( "parameters" ) ) {
        String n = Json.text( p, "name", "" ).trim();
        if ( !n.isEmpty() ) {
          proposed.add( n );
        }
      }
      int i = 0;
      for ( JsonNode p : answer.path( "parameters" ) ) {
        if ( ++i > MAX_PARAMETERS ) {
          errors.add( "at most " + MAX_PARAMETERS + " parameters" );
          break;
        }
        ps.add( checked( p, f, taken, proposed, engine, errors ) );
      }
      if ( ps.isEmpty() && errors.isEmpty() ) {
        errors.add( "no parameters; ask instead when the request is unclear" );
      }
      ObjectNode o = Json.MAPPER.createObjectNode();
      o.set( "parameters", ps );
      o.put( "explanation", cap( Json.text( answer, "explanation", "" ), 1500 ) );
      if ( errors.isEmpty() ) {
        o.put( "action", "parameters" );
        return new Outcome( o, calls, in, out );
      }
      error = String.join( "; ", errors );
      if ( attempt == 1 ) {
        o.put( "action", "unchecked" );
        ArrayNode es = o.putArray( "errors" );
        errors.forEach( es::add );
        return new Outcome( o, calls, in, out );
      }
    }
    throw new ReportAssistant.Refused( error == null ? "no answer" : error, calls, in, out );
  }

  /** One proposed parameter as the designer takes it, after the checks; what's wrong goes to {@code errors}. */
  static ObjectNode checked( JsonNode p, Fields f, Set<String> taken, Set<String> proposed, FormulaAssistant.Checker engine,
                             List<String> errors ) {
    String name = Json.text( p, "name", "" ).trim();
    ObjectNode o = Json.MAPPER.createObjectNode();
    o.put( "name", name );
    String label = cap( Json.text( p, "label", "" ), 200 );
    o.put( "label", label.isBlank() ? name : label );
    String type = Json.text( p, "type", "text" );
    boolean multi = p.path( "multi" ).asBoolean( false );
    o.put( "type", TYPES.contains( type ) ? type : "text" );
    o.put( "multi", multi );
    String who = name.isEmpty() ? "a parameter" : name;
    if ( !NAME.matcher( name ).matches() ) {
      errors.add( "name \"" + cap( name, 70 ) + "\": letters, digits and _ only, starting with a letter, at most 64" );
    } else if ( !taken.add( name ) ) {
      errors.add( name + ": the report already has a field or parameter with that name" );
    }
    if ( !TYPES.contains( type ) ) {
      errors.add( who + ": type must be text, number or date" );
    }
    String values = Json.text( p, "values", "" ).trim();
    if ( !values.isEmpty() ) {
      if ( !f.columns().containsKey( values ) ) {
        errors.add( who + ": values \"" + cap( values, 70 ) + "\" isn't a column of the report's query" );
      }
      o.put( "values", values );
    } else {
      o.putNull( "values" );
    }
    JsonNode filter = p.path( "filter" );
    boolean filters = filter.isObject();
    if ( filters ) {
      String column = Json.text( filter, "column", "" ).trim();
      String op = Json.text( filter, "op", "" );
      String columnKind = f.columns().get( column );
      if ( columnKind == null ) {
        errors.add( who + ": filter column \"" + cap( column, 70 ) + "\" isn't a column of the report's query" );
      } else if ( TYPES.contains( type ) && !columnKind.equals( type ) ) {
        errors.add( who + ": type " + type + " doesn't match column " + column + " (" + columnKind + ")" );
      }
      if ( !OPS.contains( op ) ) {
        errors.add( who + ": filter op must be =, >=, <= or in" );
      } else if ( multi != "in".equals( op ) ) {
        errors.add( who + ": use op \"in\" exactly when multi is true" );
      }
      ObjectNode fo = o.putObject( "filter" );
      fo.put( "column", column );
      fo.put( "op", op );
    } else {
      o.putNull( "filter" );
    }
    // a filter needs a value: the designer's query takes the parameter as it is, so one that filters is required
    o.put( "mandatory", filters || p.path( "mandatory" ).asBoolean( false ) );
    String def = Json.text( p, "default", "" );
    String formula = Json.text( p, "defaultFormula", "" ).trim();
    if ( !def.isBlank() && !formula.isEmpty() ) {
      errors.add( who + ": give default or defaultFormula, not both" );
    }
    if ( !def.isBlank() ) {
      String why = valueProblem( def.trim(), type, multi );
      if ( why != null ) {
        errors.add( who + ": default " + why );
      }
      o.put( "default", cap( def.trim(), 500 ) );
    } else {
      o.putNull( "default" );
    }
    if ( !formula.isEmpty() ) {
      String f2 = FormulaAssistant.withEquals( formula );
      Set<String> allowed = new LinkedHashSet<>( f.system() );
      allowed.addAll( f.parameters() );
      allowed.addAll( proposed );
      allowed.remove( name );
      JsonNode bad = FormulaAssistant.check( engine, f2, allowed );
      if ( bad != null ) {
        errors.add( who + ": defaultFormula " + Json.text( bad, "message", "is refused" )
          + " (it may use only system values and other parameters)" );
      }
      o.put( "defaultFormula", f2 );
    } else {
      o.putNull( "defaultFormula" );
    }
    return o;
  }

  /** Why a default value isn't of the type (several values for multi, comma separated), or null. */
  static String valueProblem( String value, String type, boolean multi ) {
    List<String> values = new ArrayList<>();
    if ( multi ) {
      for ( String v : value.split( "," ) ) {
        if ( !v.isBlank() ) {
          values.add( v.trim() );
        }
      }
    } else {
      values.add( value );
    }
    for ( String v : values ) {
      try {
        switch ( type ) {
          case "number" -> new BigDecimal( v );
          case "date" -> LocalDate.parse( v );
          default -> {
            // any text
          }
        }
      } catch ( NumberFormatException | DateTimeParseException e ) {
        return "\"" + cap( v, 40 ) + "\" isn't a " + ( "date".equals( type ) ? "date (yyyy-MM-dd)" : "number" );
      }
    }
    return null;
  }

  /** For the audit: the proposal's parameter names. */
  static String names( JsonNode answer ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode p : answer.path( "parameters" ) ) {
      out.add( Json.text( p, "name", "?" ) );
    }
    return String.join( ", ", out );
  }
}
