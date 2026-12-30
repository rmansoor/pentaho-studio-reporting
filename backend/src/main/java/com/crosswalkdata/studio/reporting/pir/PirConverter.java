/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.pir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.libraries.formula.lvalues.ContextLookup;
import org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction;
import org.pentaho.reporting.libraries.formula.lvalues.LValue;
import org.pentaho.reporting.libraries.formula.lvalues.StaticValue;
import org.pentaho.reporting.libraries.formula.lvalues.Term;
import org.pentaho.reporting.libraries.formula.parser.FormulaParser;
import org.pentaho.studio.util.Json;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Converts a Pentaho Interactive Reporting file (.prpti) into a Studio report (.xtable) (CWBA-174; spike CWBA-86).
 * A .prpti is an ordinary report bundle: the wizard specification (columns, groups, formats), a metadata data
 * source with the MQL query (selections, aggregations, constraints with [param:x], orders), parameter definitions and
 * the layout. Everything that maps becomes the Studio spec; everything else is listed in the result, never dropped
 * silently. Filter conditions are parsed with the engine's formula parser (libformula), the grammar MQL uses.
 */
public final class PirConverter {
  /** The data models the importer may use (the platform's metadata, or a stub in tests). */
  public interface Models {
    /** Readable models: [{domain, model, name}]. */
    List<JsonNode> list();

    /** A model's columns: {name, categories: [{id, columns: [{id, category, dataType}]}]}. */
    JsonNode model( String domain, String model );
  }

  /** The converted report (null when the file could not be converted) and what happened to each feature. */
  public static final class Result {
    public ObjectNode spec;
    public final List<String> mapped = new ArrayList<>();
    public final List<String> approximated = new ArrayList<>();
    public final List<String> notMapped = new ArrayList<>();
  }

  static final int MAX_ENTRIES = 200;
  static final long MAX_ENTRY = 5L << 20;
  static final long MAX_TOTAL = 20L << 20;
  static final Map<String, String> SUMMARY = Map.of( "ItemSumFunction", "SUM", "ItemAvgFunction", "AVERAGE",
    "ItemCountFunction", "COUNT", "CountDistinctFunction", "COUNT_DISTINCT", "ItemMinFunction", "MINIMUM", "ItemMaxFunction", "MAXIMUM" );
  static final Map<String, String> FN_OPS = Map.of( "EQUALS", "EQUAL", "IN", "IN", "CONTAINS", "CONTAINS", "BEGINSWITH", "BEGINS_WITH",
    "ENDSWITH", "ENDS_WITH", "ISNA", "IS_NULL", "LIKE", "CONTAINS" );
  static final Map<String, String> NOT_OPS = Map.of( "IN", "NOT_IN", "EQUALS", "NOT_EQUAL", "CONTAINS", "NOT_CONTAINS", "ISNA", "NOT_NULL" );
  static final Map<String, String> INFIX = Map.of( ">=", "GTE", "<=", "LTE", "<>", "NOT_EQUAL", ">", "GT", "<", "LT", "=", "EQUAL" );
  static final Set<String> AGG_OPS = Set.of( "EQUAL", "NOT_EQUAL", "GT", "GTE", "LT", "LTE", "BETWEEN" );
  static final Set<String> NULL_OPS = Set.of( "IS_NULL", "NOT_NULL" );
  /** PIR template families to the nearest Studio template. */
  static final String[][] TEMPLATES = { { "crystal", "clean" }, { "jade", "banded" }, { "pentaho", "corporate" }, { "classic", "clean" },
    { "cobalt", "banded" }, { "dashboard", "compact" } };
  static final Set<String> CONTROLS = Set.of( "dropdown", "list", "multi-list", "textbox", "datepicker", "radio", "checkbox", "togglebutton" );

  private final Models models;

  public PirConverter( Models models ) {
    this.models = models;
  }

  /** A parsed MQL parameter or report parameter. */
  static final class Param {
    String type = "STRING";
    List<String> defaults = new ArrayList<>();
    String label;
    boolean multi;
    boolean mandatory;
  }

  public Result convert( String fileName, byte[] bundle ) {
    Result r = new Result();
    Map<String, byte[]> z;
    try {
      z = unzip( bundle );
    } catch ( Exception e ) {
      r.notMapped.add( "not a readable .prpti bundle: " + e.getMessage() );
      return r;
    }
    byte[] pmdBytes = z.get( "datasources/pmd-ds.xml" );
    if ( pmdBytes == null || !z.containsKey( "wizard-specification.xml" ) ) {
      r.notMapped.add( "no Interactive Reporting query (datasources/pmd-ds.xml) or wizard specification: not a PIR report" );
      return r;
    }
    try {
      convert( fileName, z, pmdBytes, r );
    } catch ( Json.BadRequest e ) {
      r.spec = null;
      r.notMapped.add( e.getMessage() );
    } catch ( Exception e ) {
      r.spec = null;
      r.notMapped.add( "could not be read: " + e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
    return r;
  }

  private void convert( String fileName, Map<String, byte[]> z, byte[] pmdBytes, Result r ) throws Exception {
    Document pmd = xml( pmdBytes );
    Element config = first( pmd.getDocumentElement(), "config" );
    String mqlText = mqlText( pmd.getDocumentElement() );
    if ( mqlText == null ) {
      throw new Json.BadRequest( "the metadata data source has no query" );
    }
    Document mql = xml( mqlText.getBytes( StandardCharsets.UTF_8 ) );
    Element q = mql.getDocumentElement();
    String modelId = text( q, "model_id" );
    String domainRaw = text( q, "domain_id" );
    if ( domainRaw.isEmpty() && config != null ) {
      domainRaw = config.getAttribute( "domain" );
    }

    // the data model: matched by model id, preferring the same domain name ("steel-wheels", "steel-wheels/metadata.xmi", "")
    String domain = matchDomain( domainRaw, modelId );
    if ( domain == null ) {
      throw new Json.BadRequest( "data model " + ( domainRaw.isEmpty() ? "(no domain)" : domainRaw ) + " / " + modelId + " is not on this server" );
    }
    r.mapped.add( "data model " + ( domainRaw.isEmpty() ? "(no domain)" : domainRaw ) + " / " + modelId + " -> " + domain );
    JsonNode meta = models.model( domain, modelId );
    Map<String, String> dtype = new HashMap<>();
    Map<String, String> catOf = new HashMap<>();
    for ( JsonNode cat : meta.path( "categories" ) ) {
      for ( JsonNode c : cat.path( "columns" ) ) {
        dtype.put( c.path( "id" ).asText(), c.path( "dataType" ).asText( "STRING" ) );
        catOf.put( c.path( "id" ).asText(), cat.path( "id" ).asText() );
      }
    }

    // selections (first aggregation per column), orders, distinct
    Map<String, String> agg = new LinkedHashMap<>();
    for ( Element s : children( first( q, "selections" ), "selection" ) ) {
      agg.putIfAbsent( text( s, "column" ), text( s, "aggregation" ).isEmpty() ? "NONE" : text( s, "aggregation" ) );
    }
    Map<String, String> orders = new HashMap<>();
    for ( Element o : children( first( q, "orders" ), "order" ) ) {
      orders.put( text( o, "column_id" ), "DESC".equalsIgnoreCase( text( o, "direction" ) ) ? "DESC" : "ASC" );
    }
    boolean distinct = !"true".equalsIgnoreCase( text( first( q, "options" ), "disable_distinct" ) );

    // parameters: MQL defaults + the report's parameter definitions (label, multi, mandatory, render type)
    Map<String, Param> params = new LinkedHashMap<>();
    for ( Element p : children( first( q, "parameters" ), "parameter" ) ) {
      Param pp = params.computeIfAbsent( p.getAttribute( "name" ), k -> new Param() );
      pp.type = p.getAttribute( "type" );
      for ( String v : p.getAttribute( "defaultValue" ).split( "\\|" ) ) {
        String d = v.length() >= 2 && v.startsWith( "\"" ) && v.endsWith( "\"" ) ? v.substring( 1, v.length() - 1 ) : v;
        if ( !d.isEmpty() ) {
          pp.defaults.add( d );
        }
      }
    }
    if ( z.containsKey( "datadefinition.xml" ) ) {
      Document dd = xml( z.get( "datadefinition.xml" ) );
      for ( Element p : descendants( dd.getDocumentElement() ) ) {
        String ln = local( p );
        if ( !"plain-parameter".equals( ln ) && !"list-parameter".equals( ln ) ) {
          continue;
        }
        Param pp = params.computeIfAbsent( p.getAttribute( "name" ), k -> new Param() );
        pp.multi = "true".equals( p.getAttribute( "allow-multi-selection" ) );
        pp.mandatory = "true".equals( p.getAttribute( "mandatory" ) );
        for ( Element a : children( p, "attribute" ) ) {
          String n = a.getAttribute( "name" );
          if ( "label".equals( n ) ) {
            pp.label = a.getTextContent().trim();
          } else if ( "parameter-render-type".equals( n ) && !CONTROLS.contains( a.getTextContent().trim() ) ) {
            r.approximated.add( "prompt control '" + a.getTextContent().trim() + "' for " + p.getAttribute( "name" ) + " -> automatic" );
          }
        }
      }
    }

    // wizard specification: columns and groups
    Document ws = xml( z.get( "wizard-specification.xml" ) );
    ArrayNode columns = Json.MAPPER.createArrayNode();
    ArrayNode groups = Json.MAPPER.createArrayNode();
    boolean anySummary = false;
    int i = 0;
    for ( Element d : descendants( ws.getDocumentElement() ) ) {
      if ( !"detail-field".equals( local( d ) ) ) {
        continue;
      }
      String f = d.getAttribute( "field" );
      String fn = d.getAttribute( "aggregation-function" );
      fn = fn.substring( fn.lastIndexOf( '.' ) + 1 );
      String summary = SUMMARY.getOrDefault( fn, "NONE" );
      if ( !fn.isEmpty() && "NONE".equals( summary ) ) {
        r.notMapped.add( "summary function " + fn + " on " + f );
      }
      anySummary |= !"NONE".equals( summary );
      ObjectNode c = columns.addObject();
      c.put( "id", "c" + i++ ).put( "column", f ).put( "category", catOf.getOrDefault( f, "" ) )
        .put( "caption", attr( d, "display-name", f ) ).put( "dataType", dtype.getOrDefault( f, "STRING" ) )
        .put( "aggregation", agg.getOrDefault( f, "NONE" ) ).put( "summary", summary );
      ObjectNode fmt = format( d.getAttribute( "data-format" ), f, r );
      if ( fmt != null ) {
        c.set( "format", fmt );
      }
      ObjectNode style = Json.MAPPER.createObjectNode();
      if ( "true".equals( d.getAttribute( "bold" ) ) ) {
        style.put( "bold", true );
      }
      if ( "true".equals( d.getAttribute( "italic" ) ) ) {
        style.put( "italic", true );
      }
      String color = d.getAttribute( "font-color" ).toLowerCase( Locale.ROOT );
      if ( !color.isEmpty() && !"#464f57".equals( color ) && !"#000000".equals( color ) ) {
        style.put( "color", color );
      }
      if ( !d.getAttribute( "background-color" ).isEmpty() ) {
        style.put( "background", d.getAttribute( "background-color" ) );
      }
      if ( style.size() > 0 ) {
        c.set( "style", style );
      }
      if ( "true".equals( d.getAttribute( "underline" ) ) || "true".equals( d.getAttribute( "strikethrough" ) ) ) {
        r.notMapped.add( "underline/strikethrough on " + f + " (cosmetic)" );
      }
      String font = d.getAttribute( "font-name" );
      if ( !font.isEmpty() && !"Arial".equals( font ) && !"SansSerif".equals( font ) ) {
        r.approximated.add( "font '" + font + "' on " + f + " -> the template font" );
      }
      if ( orders.containsKey( f ) ) {
        c.put( "sort", orders.get( f ) );
      }
      if ( "true".equals( d.getAttribute( "only-show-changing-values" ) ) ) {
        c.put( "hideRepeated", true );
      }
    }
    if ( columns.size() == 0 ) {
      throw new Json.BadRequest( "the report has no columns" );
    }
    i = 0;
    for ( Element g : descendants( ws.getDocumentElement() ) ) {
      if ( !"group-definition".equals( local( g ) ) ) {
        continue;
      }
      String f = g.getAttribute( "field" );
      String type = attr( g, "group-type", "RELATIONAL" );
      if ( !"RELATIONAL".equals( type ) ) {
        r.notMapped.add( type + " group on " + f + " (crosstab groups)" );
        continue;
      }
      ObjectNode gg = groups.addObject();
      gg.put( "id", "g" + i++ ).put( "column", f ).put( "category", catOf.getOrDefault( f, "" ) )
        .put( "caption", attr( g, "display-name", f ) ).put( "dataType", dtype.getOrDefault( f, "STRING" ) )
        .put( "sort", orders.getOrDefault( f, "ASC" ) ).put( "showSummary", anySummary );
      String totals = g.getAttribute( "group-totals-label" );
      if ( !totals.isEmpty() ) {
        gg.put( "footerLabel", totals.replace( "$(" + f + ")", "{value}" ) );
      }
    }
    for ( Element w : descendants( ws.getDocumentElement() ) ) {
      if ( "watermark-specification".equals( local( w ) ) && "true".equals( w.getAttribute( "visible" ) ) && !w.getAttribute( "source" ).isEmpty() ) {
        r.notMapped.add( "watermark image" );
      }
    }
    r.mapped.add( columns.size() + " columns (captions, aggregations, summaries, formats, styles)" );
    r.mapped.add( groups.size() + " groups" );

    // filters from the MQL constraints
    List<ObjectNode> filters = new ArrayList<>();
    for ( Element c : children( first( q, "constraints" ), "constraint" ) ) {
      String cond = text( c, "condition" );
      String combine = "OR".equalsIgnoreCase( text( c, "operator" ).replace( "NOT", "" ).trim() ) ? "OR" : "AND";
      if ( cond.isEmpty() || cond.matches( "[\\w./-]+" ) ) {
        continue; // PIR sometimes writes the domain id as an empty condition
      }
      LValue v;
      try {
        v = new FormulaParser().parse( cond );
      } catch ( Exception e ) {
        r.notMapped.add( "filter condition that could not be read: " + cond );
        continue;
      }
      filters( v, combine, params, dtype, catOf, cond, filters, r );
    }
    Set<String> ids = new LinkedHashSet<>();
    for ( ObjectNode f : filters ) {
      String id = f.path( "id" ).asText();
      String unique = id;
      for ( int n = 2; !ids.add( unique ); n++ ) {
        unique = id + "_" + n;
      }
      f.put( "id", unique );
      f.put( "caption", captionOf( columns, groups, f.path( "column" ).asText() ) );
    }
    long prompts = filters.stream().filter( f -> f.has( "prompt" ) ).count();
    Set<String> ops = new java.util.TreeSet<>();
    filters.forEach( f -> ops.add( f.path( "op" ).asText() ) );
    r.mapped.add( filters.size() + " filters" + ( ops.isEmpty() ? "" : " (" + String.join( ", ", ops ) + ")" ) + ", " + prompts + " prompts" );

    // layout: title (with $(x) placeholders), template, page setup, bands
    String layout = z.containsKey( "layout.xml" ) ? new String( z.get( "layout.xml" ), StandardCharsets.UTF_8 ) : "";
    String title = title( layout );
    if ( title == null || title.isBlank() ) {
      title = fileName.replaceAll( "(?i)\\.prpti$", "" );
    }
    title = placeholders( title, filters, columns, groups, r );
    Matcher tm = Pattern.compile( "wizard:template=\"([^\"]*)\"" ).matcher( layout );
    String template = "clean";
    if ( tm.find() ) {
      String t = tm.group( 1 ).toLowerCase( Locale.ROOT );
      for ( String[] e : TEMPLATES ) {
        if ( t.contains( e[ 0 ] ) ) {
          template = e[ 1 ];
          break;
        }
      }
      r.approximated.add( "template '" + tm.group( 1 ) + "' -> Studio template '" + template + "' (look approximated)" );
    }
    ObjectNode options = Json.MAPPER.createObjectNode();
    options.put( "distinct", distinct ).put( "rowLimit", 1000 ).put( "pageSize", 50 ).put( "template", template )
      .put( "showGrandTotal", anySummary ).put( "showRowNumbers", false );
    options.putObject( "bands" ).put( "title", true );
    Matcher pf = Pattern.compile( "pageformat=\"([A-Za-z0-9]+)\"" ).matcher( layout );
    boolean landscape = layout.contains( "orientation=\"landscape\"" );
    if ( pf.find() || landscape ) {
      ObjectNode page = options.putObject( "page" );
      String size = pf.find( 0 ) ? pf.group( 1 ).toUpperCase( Locale.ROOT ) : "LETTER";
      page.put( "size", Set.of( "A4", "LETTER", "LEGAL" ).contains( size ) ? size : "LETTER" );
      page.put( "orientation", landscape ? "landscape" : "portrait" ).put( "unit", "in" );
      page.putObject( "margins" ).put( "top", 0.5 ).put( "right", 0.5 ).put( "bottom", 0.5 ).put( "left", 0.5 );
      r.mapped.add( "page " + page.path( "size" ).asText() + " " + page.path( "orientation" ).asText() );
    }
    for ( String band : new String[] { "report-footer", "page-footer" } ) {
      if ( Pattern.compile( "<" + band + ">.*?<(label|message)\\b", Pattern.DOTALL ).matcher( layout ).find() ) {
        r.approximated.add( band + " labels -> Studio page bands (check the footer)" );
      }
    }
    if ( layout.contains( "CalculatedField" ) || layout.contains( "formula-expression" ) ) {
      r.notMapped.add( "calculated fields (PIR expressions): recreate them as calculated columns" );
    }
    r.mapped.add( "distinct rows: " + distinct );

    ObjectNode spec = Json.MAPPER.createObjectNode();
    spec.put( "version", 1 ).put( "kind", "report" ).put( "title", title ).put( "domain", domain ).put( "model", modelId )
      .put( "modelName", meta.path( "name" ).asText( modelId ) );
    spec.set( "columns", columns );
    spec.set( "groups", groups );
    ArrayNode fa = spec.putArray( "filters" );
    filters.forEach( f -> fa.add( strip( f ) ) );
    spec.set( "options", options );
    spec.set( "exec", exec( domain, modelId, distinct, columns, groups, filters ) );
    r.spec = spec;
  }

  /**
   * The report's MQL: newer bundles wrap it in {@code <query name="default"><static-query>}, older ones put it
   * straight in {@code <query name="default">}. The query named "default" (the report's own) wins over others.
   */
  static String mqlText( Element pmd ) {
    String any = null;
    for ( Element q : descendants( pmd ) ) {
      if ( !"query".equals( local( q ) ) ) {
        continue;
      }
      Element sq = first( q, "static-query" );
      String t = ( sq != null ? sq.getTextContent() : q.getTextContent() ).trim();
      if ( !t.startsWith( "<mql" ) && !( t.startsWith( "<?xml" ) && t.contains( "<mql" ) ) ) {
        continue;
      }
      if ( "default".equals( q.getAttribute( "name" ) ) ) {
        return t;
      }
      if ( any == null ) {
        any = t;
      }
    }
    return any;
  }

  /** The execution snapshot the editor writes on save (reportExec), so the server can run the file at once. */
  static ObjectNode exec( String domain, String model, boolean distinct, ArrayNode columns, ArrayNode groups, List<ObjectNode> filters ) {
    ObjectNode exec = Json.MAPPER.createObjectNode();
    ObjectNode q = exec.putObject( "query" );
    q.put( "domain", domain ).put( "model", model ).put( "distinct", distinct ).put( "limit", 1000 );
    ArrayNode qc = q.putArray( "columns" );
    ArrayNode qs = q.putArray( "sorts" );
    groups.forEach( g -> {
      qc.addObject().put( "column", g.path( "column" ).asText() ).put( "aggregation", "NONE" );
      qs.addObject().put( "column", g.path( "column" ).asText() ).put( "aggregation", "NONE" ).put( "dir", g.path( "sort" ).asText( "ASC" ) );
    } );
    columns.forEach( c -> qc.addObject().put( "column", c.path( "column" ).asText() ).put( "aggregation", c.path( "aggregation" ).asText( "NONE" ) ) );
    columns.forEach( c -> {
      if ( c.has( "sort" ) ) {
        qs.addObject().put( "column", c.path( "column" ).asText() ).put( "aggregation", c.path( "aggregation" ).asText( "NONE" ) )
          .put( "dir", c.path( "sort" ).asText() );
      }
    } );
    ArrayNode qf = q.putArray( "filters" );
    ArrayNode ps = exec.putArray( "params" );
    for ( ObjectNode f : filters ) {
      String op = f.path( "op" ).asText();
      ObjectNode x = qf.addObject();
      x.put( "column", f.path( "column" ).asText() ).put( "op", op ).set( "values", f.path( "values" ).deepCopy() );
      x.put( "combine", f.path( "combine" ).asText( "AND" ) );
      if ( f.has( "aggregation" ) ) {
        x.put( "aggregation", f.path( "aggregation" ).asText() );
      }
      if ( !NULL_OPS.contains( op ) ) {
        x.put( "param", f.path( "id" ).asText() );
        ObjectNode p = ps.addObject();
        p.put( "name", f.path( "id" ).asText() ).put( "label", f.path( "prompt" ).path( "label" ).asText( f.path( "caption" ).asText() ) )
          .put( "op", op ).put( "column", f.path( "column" ).asText() );
        ArrayNode vs = p.putArray( "values" );
        f.path( "values" ).forEach( v -> vs.addObject().put( "u", v.asText() ).put( "c", v.asText() ) );
      }
    }
    return exec;
  }

  /** One constraint's filters: AND/OR of simple conditions, NOT(…) for excludes, functions and comparisons. */
  private void filters( LValue v, String combine, Map<String, Param> params, Map<String, String> dtype, Map<String, String> catOf,
                        String cond, List<ObjectNode> out, Result r ) {
    if ( v instanceof FormulaFunction && Set.of( "AND", "OR" ).contains( ( (FormulaFunction) v ).getFunctionName() ) ) {
      String inner = ( (FormulaFunction) v ).getFunctionName();
      int before = out.size();
      for ( LValue c : ( (FormulaFunction) v ).getChildValues() ) {
        filters( c, inner, params, dtype, catOf, cond, out, r );
      }
      if ( out.size() > before ) {
        // the constraint's own operator joins its first condition to the filters before it
        out.get( before ).put( "combine", combine );
      }
      return;
    }
    boolean neg = false;
    if ( v instanceof FormulaFunction && "NOT".equals( ( (FormulaFunction) v ).getFunctionName() ) && ( (FormulaFunction) v ).getChildValues().length == 1 ) {
      neg = true;
      v = ( (FormulaFunction) v ).getChildValues()[ 0 ];
    }
    String op;
    LValue colRef;
    List<LValue> rest = new ArrayList<>();
    if ( v instanceof FormulaFunction ) {
      FormulaFunction fn = (FormulaFunction) v;
      op = ( neg ? NOT_OPS : FN_OPS ).get( fn.getFunctionName() );
      LValue[] args = fn.getChildValues();
      colRef = args.length > 0 ? args[ 0 ] : null;
      for ( int i = 1; i < args.length; i++ ) {
        rest.add( args[ i ] );
      }
    } else if ( v instanceof Term && ( (Term) v ).getOperators().length == 1 ) {
      Term t = (Term) v;
      op = INFIX.get( String.valueOf( t.getOperators()[ 0 ] ).trim() );
      if ( neg ) {
        op = "EQUAL".equals( op ) ? "NOT_EQUAL" : null;
      }
      colRef = t.getHeadValue();
      rest.add( t.getOperands()[ 0 ] );
    } else {
      r.notMapped.add( "filter condition: " + cond );
      return;
    }
    if ( op == null ) {
      r.notMapped.add( "filter operator in: " + cond );
      return;
    }
    if ( !( colRef instanceof ContextLookup ) ) {
      r.notMapped.add( "filter column in: " + cond );
      return;
    }
    String[] ref = ( (ContextLookup) colRef ).getName().split( "\\." );
    if ( ref.length < 2 || ref.length > 3 ) {
      r.notMapped.add( "filter column in: " + cond );
      return;
    }
    String column = ref[ 1 ];
    String aggregation = ref.length == 3 ? ref[ 2 ] : null;
    if ( aggregation != null && !AGG_OPS.contains( op ) ) {
      r.notMapped.add( "filter on " + aggregation + " of " + column + " with operator " + op + ": " + cond );
      return;
    }
    List<String> values = new ArrayList<>();
    String param = null;
    for ( LValue a : rest ) {
      if ( a instanceof ContextLookup && ( (ContextLookup) a ).getName().startsWith( "param:" ) ) {
        param = ( (ContextLookup) a ).getName().substring( "param:".length() );
        Param p = params.get( param );
        if ( p != null ) {
          values.addAll( p.defaults );
        }
      } else if ( a instanceof StaticValue ) {
        Object o = ( (StaticValue) a ).getValue();
        values.add( o instanceof java.math.BigDecimal ? ( (java.math.BigDecimal) o ).stripTrailingZeros().toPlainString() : String.valueOf( o ) );
      } else if ( a instanceof FormulaFunction && "DATEVALUE".equals( ( (FormulaFunction) a ).getFunctionName() )
        && ( (FormulaFunction) a ).getChildValues().length == 1 && ( (FormulaFunction) a ).getChildValues()[ 0 ] instanceof StaticValue ) {
        values.add( String.valueOf( ( (StaticValue) ( (FormulaFunction) a ).getChildValues()[ 0 ] ).getValue() ) );
      } else {
        r.notMapped.add( "filter value in: " + cond );
        return;
      }
    }
    String type = dtype.getOrDefault( column, "STRING" );
    ObjectNode f = Json.MAPPER.createObjectNode();
    f.put( "id", "f_" + ( param != null ? param : column ).replaceAll( "[^A-Za-z0-9_]", "_" ) );
    f.put( "column", column ).put( "category", catOf.getOrDefault( column, ref[ 0 ] ) );
    f.put( "dataType", aggregation == null || "MINIMUM".equals( aggregation ) || "MAXIMUM".equals( aggregation ) ? type : "NUMERIC" );
    f.put( "op", op );
    ArrayNode vs = f.putArray( "values" );
    values.forEach( vs::add );
    f.put( "combine", combine );
    if ( aggregation != null ) {
      f.put( "aggregation", aggregation );
    }
    if ( param != null ) {
      Param p = params.getOrDefault( param, new Param() );
      ObjectNode pr = f.putObject( "prompt" );
      pr.put( "label", p.label == null || p.label.isBlank() ? param : p.label );
      pr.put( "multi", ( "IN".equals( op ) || "NOT_IN".equals( op ) ) && ( p.multi || p.defaults.size() > 1 ) );
      if ( "DATE".equals( type ) || "DATE".equals( p.type ) ) {
        pr.put( "control", "date" );
      }
      if ( p.mandatory ) {
        pr.putObject( "validation" ).put( "required", true );
      }
      f.put( "_param", param );
    }
    out.add( f );
  }

  /** $(x) in the title: a PIR parameter becomes its prompt's value, a report field the first row's value (CWBA-176). */
  static String placeholders( String title, List<ObjectNode> filters, ArrayNode columns, ArrayNode groups, Result r ) {
    if ( !title.contains( "$(" ) ) {
      return title;
    }
    Set<String> fields = new LinkedHashSet<>();
    columns.forEach( c -> fields.add( c.path( "column" ).asText() ) );
    groups.forEach( g -> fields.add( g.path( "column" ).asText() ) );
    Matcher m = Pattern.compile( "\\$\\(([^)]+)\\)" ).matcher( title );
    StringBuilder b = new StringBuilder();
    while ( m.find() ) {
      String name = m.group( 1 );
      String rep = null;
      for ( ObjectNode f : filters ) {
        if ( name.equals( f.path( "_param" ).asText( null ) ) && f.has( "prompt" ) ) {
          rep = "{prompt:" + f.path( "id" ).asText() + "}";
        }
      }
      if ( rep == null && fields.contains( name ) ) {
        rep = "{field:" + name + "}";
      }
      if ( rep == null ) {
        r.approximated.add( "title placeholder $(" + name + ") is neither a prompt nor a field: left as text" );
        rep = m.group();
      }
      m.appendReplacement( b, Matcher.quoteReplacement( rep ) );
    }
    m.appendTail( b );
    r.mapped.add( "title values -> '" + b + "'" );
    return b.toString();
  }

  /** The report header's first label: PIR's report title. */
  static String title( String layout ) {
    Matcher m = Pattern.compile( "<report-header>.*?<core:value>([^<]*)</core:value>", Pattern.DOTALL ).matcher( layout );
    return m.find() ? unescape( m.group( 1 ) ).trim() : null;
  }

  static ObjectNode format( String fmt, String field, Result r ) {
    if ( fmt == null || fmt.isEmpty() ) {
      return null;
    }
    ObjectNode o = Json.MAPPER.createObjectNode();
    int dec = fmt.contains( "." ) ? fmt.substring( fmt.indexOf( '.' ) + 1 ).replaceAll( "[^0#]", "" ).length() : 0;
    if ( fmt.matches( "[#0,.]+" ) ) {
      return o.put( "category", "number" ).put( "decimals", dec );
    }
    if ( fmt.matches( "\\$[#0,.]+" ) ) {
      return o.put( "category", "currency" ).put( "decimals", dec );
    }
    if ( fmt.matches( "[#0,.]+%" ) ) {
      return o.put( "category", "percent" ).put( "decimals", dec );
    }
    if ( fmt.matches( "[yMdHhmsaE/ .:,-]+" ) ) {
      String style = fmt.startsWith( "yyyy" ) ? "iso" : fmt.contains( "MMMM" ) ? "long" : "short";
      r.approximated.add( "date format '" + fmt + "' on " + field + " -> Studio's " + style + " date" );
      return o.put( "category", "default" ).put( "decimals", 0 ).put( "date", style );
    }
    r.approximated.add( "format '" + fmt + "' on " + field + " -> default" );
    return null;
  }

  private String matchDomain( String domainRaw, String modelId ) {
    String want = domainRaw.split( "/" )[ 0 ].split( "\\." )[ 0 ];
    String any = null;
    for ( JsonNode m : models.list() ) {
      if ( !modelId.equals( m.path( "model" ).asText() ) ) {
        continue;
      }
      String d = m.path( "domain" ).asText();
      if ( d.split( "\\." )[ 0 ].equals( want ) ) {
        return d;
      }
      if ( any == null ) {
        any = d;
      }
    }
    return any;
  }

  private static String captionOf( ArrayNode columns, ArrayNode groups, String field ) {
    for ( ArrayNode a : List.of( columns, groups ) ) {
      for ( JsonNode c : a ) {
        if ( field.equals( c.path( "column" ).asText() ) ) {
          return c.path( "caption" ).asText( field );
        }
      }
    }
    return field;
  }

  private static ObjectNode strip( ObjectNode f ) {
    ObjectNode c = f.deepCopy();
    c.remove( "_param" );
    return c;
  }

  // ------------------------------------------------------------------------------------------------- bundle and XML

  /** The bundle's entries, with limits against oversized or crafted archives. */
  static Map<String, byte[]> unzip( byte[] bytes ) throws Exception {
    Map<String, byte[]> out = new HashMap<>();
    long total = 0;
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( bytes ) ) ) {
      ZipEntry e;
      while ( ( e = in.getNextEntry() ) != null ) {
        if ( out.size() >= MAX_ENTRIES ) {
          throw new Json.BadRequest( "too many entries" );
        }
        if ( e.isDirectory() ) {
          continue;
        }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[ 8192 ];
        int n;
        while ( ( n = in.read( buf ) ) > 0 ) {
          b.write( buf, 0, n );
          total += n;
          if ( b.size() > MAX_ENTRY || total > MAX_TOTAL ) {
            throw new Json.BadRequest( "the bundle is too large" );
          }
        }
        out.put( e.getName(), b.toByteArray() );
      }
    }
    if ( out.isEmpty() ) {
      throw new Json.BadRequest( "empty or not a zip archive" );
    }
    return out;
  }

  /** Parses XML with DTDs and external entities disabled. */
  static Document xml( byte[] bytes ) throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware( true );
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
    f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
    // DOCTYPEs are refused above (that is what blocks external entities); these JDK-only properties are extra and
    // unknown to the Xerces parser the platform's web app ships, so they are set where supported
    for ( String prop : new String[] { XMLConstants.ACCESS_EXTERNAL_DTD, XMLConstants.ACCESS_EXTERNAL_SCHEMA } ) {
      try {
        f.setAttribute( prop, "" );
      } catch ( IllegalArgumentException ignore ) {
        // not supported by this parser
      }
    }
    f.setXIncludeAware( false );
    f.setExpandEntityReferences( false );
    DocumentBuilder b = f.newDocumentBuilder();
    b.setErrorHandler( new org.xml.sax.helpers.DefaultHandler() {
      @Override
      public void fatalError( org.xml.sax.SAXParseException e ) throws org.xml.sax.SAXException {
        throw e; // reported in the file's result, not printed to the server console
      }

      @Override
      public void error( org.xml.sax.SAXParseException e ) throws org.xml.sax.SAXException {
        throw e;
      }
    } );
    try ( InputStream in = new ByteArrayInputStream( bytes ) ) {
      return b.parse( in );
    }
  }

  static String local( Node n ) {
    String l = n.getLocalName();
    return l != null ? l : n.getNodeName().substring( n.getNodeName().indexOf( ':' ) + 1 );
  }

  static List<Element> descendants( Element root ) {
    List<Element> out = new ArrayList<>();
    NodeList all = root.getElementsByTagName( "*" );
    for ( int i = 0; i < all.getLength(); i++ ) {
      out.add( (Element) all.item( i ) );
    }
    return out;
  }

  static Element first( Element root, String localName ) {
    if ( root == null ) {
      return null;
    }
    for ( Element e : descendants( root ) ) {
      if ( localName.equals( local( e ) ) ) {
        return e;
      }
    }
    return null;
  }

  static List<Element> children( Element parent, String localName ) {
    List<Element> out = new ArrayList<>();
    if ( parent == null ) {
      return out;
    }
    for ( Node n = parent.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName.equals( local( n ) ) ) {
        out.add( (Element) n );
      }
    }
    return out;
  }

  static String text( Element parent, String localName ) {
    Element e = first( parent, localName );
    return e == null ? "" : e.getTextContent().trim();
  }

  static String attr( Element e, String name, String fallback ) {
    String v = e.getAttribute( name );
    return v == null || v.isEmpty() ? fallback : v;
  }

  static String unescape( String s ) {
    return s.replace( "&lt;", "<" ).replace( "&gt;", ">" ).replace( "&quot;", "\"" ).replace( "&apos;", "'" ).replace( "&amp;", "&" );
  }
}
