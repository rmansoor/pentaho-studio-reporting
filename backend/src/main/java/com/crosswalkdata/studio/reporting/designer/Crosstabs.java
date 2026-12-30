/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.CrosstabCell;
import org.pentaho.reporting.engine.classic.core.CrosstabCellBody;
import org.pentaho.reporting.engine.classic.core.CrosstabColumnGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabElement;
import org.pentaho.reporting.engine.classic.core.CrosstabGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabHeader;
import org.pentaho.reporting.engine.classic.core.CrosstabOtherGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabRowGroup;
import org.pentaho.reporting.engine.classic.core.CrosstabSummaryHeader;
import org.pentaho.reporting.engine.classic.core.CrosstabTitleHeader;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.GroupBody;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.designtime.DesignTimeDataSchemaModel;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabBuilder;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabDetail;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabDimension;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType;
import org.pentaho.reporting.engine.classic.core.function.AggregationFunction;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;

import javax.swing.table.DefaultTableModel;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Crosstabs in a band (RD-9.1, CWBA-266). The document gives a crosstab's definition and the server makes its groups,
 * headers and cells from it, with the engine's own {@link CrosstabBuilder}, as Report Designer does:
 * <pre>
 * "crosstab": {
 *   "rows":     [{"field": "LINE", "title": "Line", "totals": true, "totalsTitle": "Total"}],
 *   "columns":  [{"field": "YEAR", "title": "Year", "totals": false, "totalsTitle": "Total"}],
 *   "others":   ["REGION"],
 *   "measures": [{"field": "SALES", "title": "Sales", "aggregation": "…ItemSumFunction", "format": "#,##0"}]
 * }
 * </pre>
 * Rows, columns and measures may say what a field holds ({@code kind}: text, number or date), which decides the type of
 * the elements made for it. A crosstab is a sub-report in the engine; because nothing but the definition, its name and
 * its query is taken from the document, no other sub-report can be added this way. Changing the definition keeps the
 * parts it doesn't name: headers, cells and their styles stay with their field, also when it moves between rows and
 * columns.
 */
final class Crosstabs {
  static final String TYPE = "crosstab-report";
  /** The most row, column or other fields each; the most measures. */
  static final int MAX_FIELDS = 8;
  static final int MAX_MEASURES = 20;
  private static final int MAX_TEXT = 500;
  private static final String CORE = AttributeNames.Core.NAMESPACE;
  private static final String WIZARD = AttributeNames.Wizard.NAMESPACE;
  private static final Pattern PLACEHOLDER = Pattern.compile( "\\$\\{([^},]+)" );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private Crosstabs() {
  }

  record Dimension( String field, String title, boolean totals, String totalsTitle, String kind ) {
  }

  record Measure( String field, String title, String aggregation, String format, String kind ) {
  }

  record Definition( List<Dimension> rows, List<Dimension> columns, List<String> others, List<Measure> measures ) {
  }

  /** A crosstab's groups and cells, outermost first. */
  private static final class Parts {
    final List<CrosstabOtherGroup> others = new ArrayList<>();
    final List<CrosstabRowGroup> rows = new ArrayList<>();
    final List<CrosstabColumnGroup> columns = new ArrayList<>();
    CrosstabCellBody body;
    /** Why the web designer can't change it, or null. */
    String reason;

    CrosstabCell cell() {
      return body.findElement( null, null );
    }
  }

  // ---------- reading ----------

  /** The definition of a crosstab as the document gives it; with {@code readOnly} when its shape is one it can't change. */
  static ObjectNode read( SubReport report ) {
    Parts p = parts( report );
    ObjectNode n = p.body == null ? F.objectNode() : json( definition( p ) );
    if ( p.reason != null ) {
      n.put( "readOnly", p.reason );
    }
    return n;
  }

  private static Parts parts( SubReport report ) {
    Parts p = new Parts();
    Group g = report.getRootGroup() instanceof CrosstabGroup ? report.getRootGroup().getBody().getGroup() : null;
    Set<String> fields = new HashSet<>();
    while ( g != null ) {
      String field;
      if ( g instanceof CrosstabOtherGroup ) {
        p.others.add( (CrosstabOtherGroup) g );
        field = ( (CrosstabOtherGroup) g ).getField();
      } else if ( g instanceof CrosstabRowGroup ) {
        p.rows.add( (CrosstabRowGroup) g );
        field = ( (CrosstabRowGroup) g ).getField();
      } else if ( g instanceof CrosstabColumnGroup ) {
        p.columns.add( (CrosstabColumnGroup) g );
        field = ( (CrosstabColumnGroup) g ).getField();
      } else {
        break;
      }
      if ( field == null || !fields.add( field ) ) {
        p.reason = "A group of this crosstab has no field of its own; edit it in Report Designer";
      }
      if ( g.getBody() instanceof CrosstabCellBody ) {
        p.body = (CrosstabCellBody) g.getBody();
        break;
      }
      g = g.getBody().getGroup();
    }
    if ( p.body == null || p.rows.isEmpty() || p.columns.isEmpty() ) {
      p.body = null;
      p.reason = "This crosstab isn't set up yet; edit it in Report Designer";
      return p;
    }
    CrosstabCell cell = p.cell();
    Set<String> measures = new HashSet<>();
    int direct = 0;
    for ( Element e : cell == null ? List.<Element>of() : elements( cell ) ) {
      String f = field( e );
      if ( f != null ) {
        direct++;
        if ( !measures.add( f ) ) {
          p.reason = "This crosstab shows a field twice in its cells; edit it in Report Designer";
        }
      }
    }
    if ( cell == null || direct == 0 || deep( cell ) > direct ) {
      p.reason = "The cells of this crosstab are laid out in a way the web designer doesn't change; edit it in Report Designer";
    }
    return p;
  }

  /** The elements with a field at any depth. */
  private static int deep( Band b ) {
    int n = 0;
    for ( Element e : elements( b ) ) {
      n += ( field( e ) != null ? 1 : 0 ) + ( e instanceof Band ? deep( (Band) e ) : 0 );
    }
    return n;
  }

  private static List<Element> elements( Band b ) {
    return new ArrayList<>( Arrays.asList( b.getElementArray() ) );
  }

  private static String field( Element e ) {
    Object f = e.getAttribute( CORE, AttributeNames.Core.FIELD );
    return f == null || String.valueOf( f ).isBlank() ? null : String.valueOf( f );
  }

  private static Definition definition( Parts p ) {
    List<Dimension> rows = new ArrayList<>();
    List<Dimension> columns = new ArrayList<>();
    for ( CrosstabRowGroup g : p.rows ) {
      rows.add( new Dimension( g.getField(), text( label( g.getTitleHeader(), g.getField() ) ), g.isPrintSummary(), text( label( g.getSummaryHeader(), g.getField() ) ), null ) );
    }
    for ( CrosstabColumnGroup g : p.columns ) {
      columns.add( new Dimension( g.getField(), text( label( g.getTitleHeader(), g.getField() ) ), g.isPrintSummary(), text( label( g.getSummaryHeader(), g.getField() ) ), null ) );
    }
    List<String> others = new ArrayList<>();
    p.others.forEach( g -> others.add( g.getField() ) );
    List<Measure> measures = new ArrayList<>();
    for ( Element e : p.cell() == null ? List.<Element>of() : elements( p.cell() ) ) {
      String f = field( e );
      if ( f != null ) {
        Object type = e.getAttribute( WIZARD, AttributeNames.Wizard.AGGREGATION_TYPE );
        Object format = e.getAttribute( CORE, AttributeNames.Core.FORMAT_STRING );
        measures.add( new Measure( f, text( label( p.body.getHeader(), f ) ), type instanceof Class ? ( (Class<?>) type ).getName() : null,
          format == null ? null : String.valueOf( format ), null ) );
      }
    }
    return new Definition( rows, columns, others, measures );
  }

  /** The label that names a field in a header: the one made for it, else the header's only label. */
  private static Element label( Band header, String field ) {
    List<Element> labels = new ArrayList<>();
    for ( Element e : elements( header ) ) {
      if ( e.getElementType() instanceof LabelType ) {
        if ( field.equals( e.getAttribute( WIZARD, AttributeNames.Wizard.LABEL_FOR ) ) ) {
          return e;
        }
        labels.add( e );
      }
    }
    return labels.size() == 1 && header.getElementCount() == 1 ? labels.get( 0 ) : null;
  }

  private static String text( Element label ) {
    Object v = label == null ? null : label.getAttribute( CORE, AttributeNames.Core.VALUE );
    return v == null ? null : String.valueOf( v );
  }

  private static ObjectNode json( Definition d ) {
    ObjectNode n = F.objectNode();
    for ( String k : new String[] { "rows", "columns" } ) {
      ArrayNode a = n.putArray( k );
      for ( Dimension x : "rows".equals( k ) ? d.rows() : d.columns() ) {
        ObjectNode o = a.addObject().put( "field", x.field() );
        put( o, "title", x.title() );
        o.put( "totals", x.totals() );
        put( o, "totalsTitle", x.totalsTitle() );
      }
    }
    ArrayNode others = n.putArray( "others" );
    d.others().forEach( others::add );
    ArrayNode measures = n.putArray( "measures" );
    for ( Measure m : d.measures() ) {
      ObjectNode o = measures.addObject().put( "field", m.field() );
      put( o, "title", m.title() );
      put( o, "aggregation", m.aggregation() );
      put( o, "format", m.format() );
    }
    return n;
  }

  private static void put( ObjectNode o, String name, String value ) {
    if ( value != null ) {
      o.put( name, value );
    }
  }

  /** The aggregations a measure can have (Report Designer's list): class name and label. */
  static Map<String, String> aggregations( java.util.Locale locale ) {
    Map<String, String> out = new LinkedHashMap<>();
    for ( ExpressionMetaData x : ExpressionRegistry.getInstance().getAllExpressionMetaDatas() ) {
      if ( !x.isHidden() && AggregationFunction.class.isAssignableFrom( x.getExpressionType() ) && DesignerMetadata.restriction( x.getExpressionType().getName() ) == null ) {
        out.put( x.getExpressionType().getName(), x.getDisplayName( locale ) );
      }
    }
    return out;
  }

  // ---------- checking ----------

  private static Definition parse( JsonNode n, String where, Definition was ) {
    if ( n == null || !n.isObject() ) {
      throw refused( where, "a crosstab needs its rows, columns and measures" );
    }
    only( n, where, "rows", "columns", "others", "measures" );
    Set<String> used = new LinkedHashSet<>();
    List<Dimension> rows = dimensions( n.get( "rows" ), where, "row", used );
    List<Dimension> columns = dimensions( n.get( "columns" ), where, "column", used );
    List<String> others = new ArrayList<>();
    for ( JsonNode o : list( n.get( "others" ), where, "other", MAX_FIELDS ) ) {
      others.add( unused( name( o, where ), used, where ) );
    }
    List<Measure> measures = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    Set<String> had = new HashSet<>();
    if ( was != null ) {
      was.measures().forEach( m -> had.add( m.aggregation() ) );
    }
    for ( JsonNode m : list( n.get( "measures" ), where, "measure", MAX_MEASURES ) ) {
      only( m, where, "field", "title", "aggregation", "format", "kind" );
      String field = name( m.get( "field" ), where );
      if ( !seen.add( field ) ) {
        throw refused( where, field + " is a measure twice; a crosstab shows a field once in its cells" );
      }
      String aggregation = string( m, "aggregation", where );
      if ( aggregation != null && !had.contains( aggregation ) && !aggregations( java.util.Locale.US ).containsKey( aggregation ) ) {
        throw refused( where, "the engine has no aggregation " + aggregation );
      }
      measures.add( new Measure( field, string( m, "title", where ), aggregation, string( m, "format", where ), kind( m, where ) ) );
    }
    if ( rows.isEmpty() || columns.isEmpty() || measures.isEmpty() ) {
      throw refused( where, "a crosstab needs at least one row field, one column field and one measure" );
    }
    return new Definition( rows, columns, others, measures );
  }

  private static List<Dimension> dimensions( JsonNode a, String where, String what, Set<String> used ) {
    List<Dimension> out = new ArrayList<>();
    for ( JsonNode d : list( a, where, what, MAX_FIELDS ) ) {
      only( d, where, "field", "title", "totals", "totalsTitle", "kind" );
      if ( d.has( "totals" ) && !d.get( "totals" ).isBoolean() ) {
        throw refused( where, "totals are on or off" );
      }
      out.add( new Dimension( unused( name( d.get( "field" ), where ), used, where ), string( d, "title", where ), d.path( "totals" ).asBoolean(),
        string( d, "totalsTitle", where ), kind( d, where ) ) );
    }
    return out;
  }

  private static JsonNode list( JsonNode a, String where, String what, int max ) {
    if ( a == null ) {
      return F.arrayNode();
    }
    if ( !a.isArray() || a.size() > max ) {
      throw refused( where, "a crosstab has at most " + max + " " + what + ( "measure".equals( what ) ? "s" : " fields" ) );
    }
    return a;
  }

  private static void only( JsonNode n, String where, String... names ) {
    if ( n == null || !n.isObject() ) {
      throw refused( where, "its definition can't be read" );
    }
    n.fieldNames().forEachRemaining( f -> {
      if ( !Arrays.asList( names ).contains( f ) ) {
        throw refused( where, "a crosstab's definition has no " + f );
      }
    } );
  }

  private static String name( JsonNode n, String where ) {
    String s = n != null && n.isTextual() ? n.asText() : "";
    if ( s.isBlank() || s.length() > 256 || control( s ) ) {
      throw refused( where, "a field name is 1 to 256 characters, without control characters" );
    }
    return s;
  }

  private static String unused( String field, Set<String> used, String where ) {
    if ( !used.add( field ) ) {
      throw refused( where, field + " is used twice; a field is a row, a column or another group" );
    }
    return field;
  }

  private static String string( JsonNode n, String key, String where ) {
    JsonNode v = n.get( key );
    if ( v == null || v.isNull() ) {
      return null;
    }
    if ( !v.isTextual() || v.asText().length() > MAX_TEXT || control( v.asText() ) ) {
      throw refused( where, "its " + key + " is text of at most " + MAX_TEXT + " characters" );
    }
    return v.asText();
  }

  private static boolean control( String s ) {
    return s.chars().anyMatch( c -> c < 0x20 || c == 0x7f );
  }

  private static String kind( JsonNode n, String where ) {
    String k = string( n, "kind", where );
    if ( k != null && !Set.of( "text", "number", "date" ).contains( k ) ) {
      throw refused( where, "a field holds text, number or date" );
    }
    return k;
  }

  private static DocumentApplier.Refused refused( String where, String why ) {
    return new DocumentApplier.Refused( where + ": " + why );
  }

  /**
   * Checks an edit of a crosstab's headers and cells: how they look. What they are and what they show comes from the
   * definition, so the parts stay in their places with their fields, aggregations and titles.
   */
  static void looks( JsonNode before, JsonNode after ) {
    String where = "Element " + before.path( "id" ).asText();
    JsonNode was = before.path( "children" );
    JsonNode now = after.path( "children" );
    boolean same = before.path( "id" ).equals( after.path( "id" ) ) && before.path( "type" ).equals( after.path( "type" ) ) && was.size() == now.size()
      && before.path( "fields" ).equals( after.path( "fields" ) ) && !after.has( "subreports" );
    for ( String[] fixed : new String[][] { { CORE, AttributeNames.Core.FIELD }, { WIZARD, AttributeNames.Wizard.AGGREGATION_TYPE }, { WIZARD, AttributeNames.Wizard.LABEL_FOR }, { AttributeNames.Crosstab.NAMESPACE, null } } ) {
      for ( String kind : new String[] { "attributes", "attributeExpressions" } ) {
        JsonNode b = before.path( kind ).path( fixed[ 0 ] );
        JsonNode a = after.path( kind ).path( fixed[ 0 ] );
        same &= fixed[ 1 ] == null ? b.equals( a ) : b.path( fixed[ 1 ] ).equals( a.path( fixed[ 1 ] ) );
      }
    }
    if ( !before.path( "attributes" ).path( WIZARD ).path( AttributeNames.Wizard.LABEL_FOR ).isMissingNode() ) {
      for ( String kind : new String[] { "attributes", "attributeExpressions" } ) {
        same &= before.path( kind ).path( CORE ).path( AttributeNames.Core.VALUE ).equals( after.path( kind ).path( CORE ).path( AttributeNames.Core.VALUE ) );
      }
    }
    if ( !same ) {
      throw refused( where, "a crosstab's fields, aggregations, titles and parts are changed in its definition" );
    }
    for ( int i = 0; i < was.size(); i++ ) {
      looks( was.get( i ), now.get( i ) );
    }
  }

  // ---------- writing ----------

  /**
   * A new crosstab, as Report Designer inserts one. The node holds its definition, query and name, and nothing else.
   *
   * @param in the report (or sub-report) it goes into, whose data sources it uses
   */
  static SubReport create( JsonNode node, String where, MasterReport master, AbstractReportDefinition in ) {
    node.fields().forEachRemaining( f -> {
      boolean empty = f.getValue().isContainerNode() && f.getValue().isEmpty();
      if ( !empty && !Set.of( "id", "type", "name", "query", "crosstab" ).contains( f.getKey() ) ) {
        throw refused( where, "a new crosstab has a definition, a query and a name, not " + f.getKey() );
      }
    } );
    CrosstabElement e = new CrosstabElement();
    defaults( e );
    if ( node.path( "name" ).isTextual() && !node.get( "name" ).asText().isBlank() ) {
      e.setName( string( node, "name", where ) );
    }
    e.setRootGroup( build( parse( node.get( "crosstab" ), where, null ), null, null, where ) );
    query( e, node.get( "query" ), where, master, in );
    return e;
  }

  /** What Report Designer gives a new crosstab (CrosstabReportElementDragHandler, CrosstabConfigureHandler). */
  private static void defaults( CrosstabElement e ) {
    e.setAutoSort( Boolean.TRUE );
    for ( Element band : new Element[] { e.getPageHeader(), e.getReportHeader(), e.getReportFooter(), e.getPageFooter(), e.getWatermark() } ) {
      band.setAttribute( DocumentApplier.DESIGNER_NS, DocumentApplier.HIDE_IN_DESIGNER, Boolean.TRUE );
    }
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, DesignerMetadata.DEFAULT_WIDTH );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, DesignerMetadata.DEFAULT_HEIGHT );
  }

  /** Changes a stored crosstab to the edited definition and query; the rest of the node is as stored. */
  static int apply( SubReport report, JsonNode before, JsonNode after, String where, MasterReport master, AbstractReportDefinition in ) {
    int changes = 0;
    if ( !Objects.equals( before.get( "query" ), after.get( "query" ) ) ) {
      query( report, after.get( "query" ), where, master, in );
      changes++;
    }
    if ( !Objects.equals( before.get( "crosstab" ), after.get( "crosstab" ) ) ) {
      Parts p = parts( report );
      if ( p.reason != null ) {
        throw refused( where, p.reason );
      }
      // as the document had it: the edits of its headers and cells are already in the report, and stay
      Definition was = parse( before.get( "crosstab" ), where, definition( p ) );
      CrosstabGroup root = (CrosstabGroup) report.getRootGroup();
      build( parse( after.get( "crosstab" ), where, was ), was, p, where, root );
      changes++;
    }
    return changes;
  }

  /** Its query, from the data sources it can use, and the values that query needs from the report around it. */
  private static void query( SubReport e, JsonNode query, String where, MasterReport master, AbstractReportDefinition in ) {
    String q = query != null && query.isTextual() ? query.asText() : "";
    AbstractReportDefinition owner = null;
    for ( AbstractReportDefinition d = e.getDataFactory() != null ? e : in; d != null; d = enclosing( d ) ) {
      if ( d.getDataFactory() != null && !ReportData.queryNames( d ).isEmpty() ) {
        owner = d;
        break;
      }
    }
    if ( q.isBlank() || owner == null || !ReportData.queryNames( owner ).contains( q ) ) {
      throw refused( where, q.isBlank() ? "a crosstab needs a query" : "the report has no query " + q );
    }
    e.setQuery( q );
    Set<String> mapped = new HashSet<>();
    for ( ParameterMapping m : e.getInputMappings() ) {
      mapped.add( "*".equals( m.getName() ) ? "*" : m.getAlias() );
    }
    if ( !mapped.contains( "*" ) ) {
      for ( String name : needs( owner, q, in instanceof SubReport ? aliases( (SubReport) in ) : ParameterPreview.names( master ) ) ) {
        if ( mapped.add( name ) ) {
          e.addInputParameter( name, name );
        }
      }
    }
  }

  private static AbstractReportDefinition enclosing( AbstractReportDefinition d ) {
    org.pentaho.reporting.engine.classic.core.Section s = d.getParentSection();
    while ( s != null && !( s instanceof AbstractReportDefinition ) ) {
      s = s.getParentSection();
    }
    return (AbstractReportDefinition) s;
  }

  private static Set<String> aliases( SubReport r ) {
    Set<String> names = new LinkedHashSet<>();
    for ( ParameterMapping m : r.getInputMappings() ) {
      names.add( m.getAlias() );
    }
    names.remove( "*" );
    return names;
  }

  /**
   * The values a query takes from the report around a crosstab: the parameters its text names, and whatever else it has
   * a placeholder for (a field of that report). System values (env::…) come from the engine.
   */
  private static Set<String> needs( AbstractReportDefinition owner, String query, Set<String> parameters ) {
    Set<String> out = new LinkedHashSet<>();
    for ( DataFactory d : DesignerFields.flatten( owner.getDataFactory(), owner ) ) {
      if ( Arrays.asList( d.getQueryNames() ).contains( query ) ) {
        Object text = ConnectionRules.call( d, "getQuery", query );
        String s = text == null ? "" : String.valueOf( text );
        parameters.stream().filter( s::contains ).forEach( out::add );
        for ( Matcher m = PLACEHOLDER.matcher( s ); m.find(); ) {
          out.add( m.group( 1 ).trim() );
        }
      }
    }
    out.removeIf( n -> n.isEmpty() || n.contains( "::" ) );
    return out;
  }

  private static CrosstabGroup build( Definition now, Definition was, Parts old, String where ) {
    return build( now, was, old, where, null );
  }

  /** Makes the groups and cells of a definition, with what is there for the same fields; into {@code root} when given. */
  private static CrosstabGroup build( Definition now, Definition was, Parts old, String where, CrosstabGroup root ) {
    Builder b = new Builder( now, was, old );
    CrosstabGroup made = b.create();
    if ( root == null ) {
      return made;
    }
    root.setBody( made.getBody() ); // the crosstab's own header, footer and options stay
    return root;
  }

  /** The space before each value (CWBA-470): columns get only the room their texts need, so without it numbers run together. */
  static final float GAP = 4f;

  /**
   * Whether a number too long for its place is broken over lines: only in files that are read as data, which need all its
   * digits. On a page, half a number looks like a whole one; there the engine ends it with "..".
   */
  static final String BREAK_NUMBERS = "=AND(ISEXPORTTYPE(\"table\");NOT(ISEXPORTTYPE(\"table/html\")))";

  /**
   * The least width of a cell, on pages and in HTML. Not in files that are read as data: there a server spreads a
   * crosstab's columns evenly over the page whatever its cells need (AssumeOverflowX in classic-engine.properties), and
   * leaves out the first value of the next column when a wider cell reaches into it.
   */
  static String least( float width ) {
    return "=IF(" + BREAK_NUMBERS.substring( 1 ) + ";0;" + Math.round( width ) + ")";
  }

  /** An amount that a column with several measures always has room for: sums into the millions. */
  private static final double SAMPLE = 1234567.89;

  /** The width each measure needs for {@link #SAMPLE} in its own format, in the default font, with the gap before it. */
  private static Map<String, Float> room( Definition d ) {
    Map<String, Float> out = new LinkedHashMap<>();
    for ( Measure m : d.measures() ) {
      int length = 10;
      if ( m.format() != null && m.format().matches( "(?s).*[0#].*" ) ) {
        try {
          length = new DecimalFormat( m.format(), DecimalFormatSymbols.getInstance( Locale.ROOT ) ).format( SAMPLE ).length();
        } catch ( IllegalArgumentException notAFormat ) {
          // as without one
        }
      }
      out.put( m.field(), 5f * Math.max( 4, Math.min( 24, length ) ) + GAP ); // a digit is 5 pt wide
    }
    return out;
  }

  private static float total( Definition d ) {
    float sum = 0;
    for ( float width : room( d ).values() ) {
      sum += width;
    }
    return sum;
  }

  /** How much of its column each measure gets, in percent (negative, as the engine takes it). */
  static Map<String, Float> shares( Definition d ) {
    Map<String, Float> out = room( d );
    float sum = total( d );
    out.replaceAll( ( field, width ) -> -100f * width / sum );
    return out;
  }

  private static boolean same( Object width, Float share ) {
    return width instanceof Float && share != null && Math.abs( (Float) width - share ) < 0.1f; // a file keeps few decimals
  }

  /** Space before a value or label; what the author set stays. */
  private static Element gap( Element e ) {
    if ( !e.getStyle().isLocalKey( ElementStyleKeys.PADDING_LEFT ) && e.getStyleExpression( ElementStyleKeys.PADDING_LEFT ) == null ) {
      e.getStyle().setStyleProperty( ElementStyleKeys.PADDING_LEFT, GAP );
    }
    return e;
  }

  /** Keeps a measure's value (or label) apart from its neighbours. */
  private static Element apart( Element e ) {
    gap( e );
    if ( e.getElementType() instanceof NumberFieldType && !e.getStyle().isLocalKey( TextStyleKeys.WORDBREAK )
      && e.getStyleExpression( TextStyleKeys.WORDBREAK ) == null ) {
      FormulaExpression f = new FormulaExpression();
      f.setFormula( BREAK_NUMBERS );
      e.setStyleExpression( TextStyleKeys.WORDBREAK, f );
    }
    return e;
  }

  private static final class Builder extends CrosstabBuilder {
    private final Definition now;
    private final Definition was;
    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final List<CrosstabCell> cells = new ArrayList<>();
    private final CrosstabCellBody body;
    private final CrosstabCell model;

    Builder( Definition now, Definition was, Parts old ) {
      super( new DesignTimeDataSchemaModel( fields( now ) ) );
      this.now = now;
      this.was = was == null ? new Definition( List.of(), List.of(), List.of(), List.of() ) : was;
      // the sizes Report Designer's dialog starts with: cells fill their column
      setMinimumWidth( -100f );
      setMinimumHeight( -100f );
      setMaximumWidth( null );
      setMaximumHeight( null );
      setGroupNamePrefix( "Group " );
      now.rows().forEach( d -> addRowDimension( new CrosstabDimension( d.field(), title( d.title(), d.field() ), d.totals(), title( d.totalsTitle(), "Summary" ) ) ) );
      now.columns().forEach( d -> addColumnDimension( new CrosstabDimension( d.field(), title( d.title(), d.field() ), d.totals(), title( d.totalsTitle(), "Summary" ) ) ) );
      now.others().forEach( this::addOtherDimension );
      now.measures().forEach( m -> addDetails( new CrosstabDetail( m.field(), title( m.title(), m.field() ), aggregation( m ) ) ) );
      if ( old == null ) {
        body = null;
        model = null;
        return;
      }
      old.others.forEach( g -> groups.put( g.getField(), g ) );
      old.rows.forEach( g -> groups.put( g.getField(), g ) );
      old.columns.forEach( g -> groups.put( g.getField(), g ) );
      body = old.body;
      model = old.cell();
      for ( int i = 1; i < body.getElementCount(); i++ ) {
        cells.add( (CrosstabCell) body.getElement( i ) );
      }
      // out of their old places, innermost first
      cells.forEach( body::removeElement );
      ( (Group) body.getParentSection() ).setBody( new CrosstabCellBody() );
    }

    private static String title( String title, String field ) {
      return title == null ? field : title;
    }

    /** A stand-in for the query, so that the engine's builder picks the element type each field's kind needs. */
    private static MasterReport fields( Definition d ) {
      Map<String, Class<?>> types = new LinkedHashMap<>();
      d.rows().forEach( x -> types.put( x.field(), type( x.kind() ) ) );
      d.columns().forEach( x -> types.put( x.field(), type( x.kind() ) ) );
      d.others().forEach( x -> types.put( x, String.class ) );
      d.measures().forEach( x -> types.put( x.field(), type( x.kind() == null ? "number" : x.kind() ) ) );
      List<Class<?>> classes = new ArrayList<>( types.values() );
      MasterReport m = new MasterReport();
      m.setDataFactory( new TableDataFactory( "q", new DefaultTableModel( types.keySet().toArray(), 0 ) {
        private static final long serialVersionUID = 1L;

        @Override
        public Class<?> getColumnClass( int c ) {
          return classes.get( c );
        }
      } ) );
      m.setQuery( "q" );
      return m;
    }

    private static Class<?> type( String kind ) {
      return "number".equals( kind ) ? Number.class : "date".equals( kind ) ? java.util.Date.class : String.class;
    }

    @SuppressWarnings( "unchecked" )
    private static Class<? extends AggregationFunction> aggregation( Measure m ) {
      if ( m.aggregation() != null ) {
        for ( ExpressionMetaData x : ExpressionRegistry.getInstance().getAllExpressionMetaDatas() ) {
          if ( x.getExpressionType().getName().equals( m.aggregation() ) ) {
            return (Class<? extends AggregationFunction>) x.getExpressionType().asSubclass( AggregationFunction.class );
          }
        }
      }
      return null;
    }

    // ---------- groups: the one there, or a new one with the headers of the field's old one

    @Override
    protected CrosstabOtherGroup createOtherGroup( GroupBody inner, String field ) {
      Group old = groups.remove( field );
      if ( old instanceof CrosstabOtherGroup ) {
        old.setBody( inner );
        return (CrosstabOtherGroup) old;
      }
      return super.createOtherGroup( inner, field );
    }

    @Override
    protected CrosstabRowGroup createRowGroup( CrosstabCellBody cellBody, GroupBody inner, CrosstabDimension d ) {
      CrosstabRowGroup made = super.createRowGroup( cellBody, inner, d ); // with its total cells
      Group old = groups.remove( d.getField() );
      if ( old instanceof CrosstabRowGroup ) {
        old.setBody( inner );
        made = (CrosstabRowGroup) old;
      } else if ( old instanceof CrosstabColumnGroup ) {
        CrosstabColumnGroup c = (CrosstabColumnGroup) old;
        CrosstabTitleHeader t = c.getTitleHeader();
        CrosstabHeader h = c.getHeader();
        CrosstabSummaryHeader s = c.getSummaryHeader();
        made.setTitleHeader( t );
        made.setHeader( h );
        made.setSummaryHeader( s );
      }
      made.setPrintSummary( d.isPrintSummary() );
      titles( made.getTitleHeader(), made.getSummaryHeader(), d.getField() );
      return made;
    }

    @Override
    protected CrosstabColumnGroup createColumnGroup( CrosstabCellBody cellBody, GroupBody inner, CrosstabDimension d ) {
      CrosstabColumnGroup made = super.createColumnGroup( cellBody, inner, d );
      Group old = groups.remove( d.getField() );
      if ( old instanceof CrosstabColumnGroup ) {
        old.setBody( inner );
        made = (CrosstabColumnGroup) old;
      } else if ( old instanceof CrosstabRowGroup ) {
        CrosstabRowGroup r = (CrosstabRowGroup) old;
        CrosstabTitleHeader t = r.getTitleHeader();
        CrosstabHeader h = r.getHeader();
        CrosstabSummaryHeader s = r.getSummaryHeader();
        made.setTitleHeader( t );
        made.setHeader( h );
        made.setSummaryHeader( s );
      }
      made.setPrintSummary( d.isPrintSummary() );
      titles( made.getTitleHeader(), made.getSummaryHeader(), d.getField() );
      return made;
    }

    private void titles( Band titleHeader, Band summaryHeader, String field ) {
      Dimension d = dimension( now, field );
      Dimension before = dimension( was, field );
      relabel( titleHeader, field, before == null ? null : before.title(), d.title(), field );
      relabel( summaryHeader, field, before == null ? null : before.totalsTitle(), d.totalsTitle(), "Summary" );
    }

    private static Dimension dimension( Definition in, String field ) {
      for ( List<Dimension> l : List.of( in.rows(), in.columns() ) ) {
        for ( Dimension d : l ) {
          if ( d.field().equals( field ) ) {
            return d;
          }
        }
      }
      return null;
    }

    /** Sets a label's text; one that isn't the default stays what the author wrote (the engine would replace it with the field's own label). */
    private static void relabel( Band header, String field, String before, String after, String standard ) {
      if ( Objects.equals( before, after ) ) {
        return;
      }
      Element l = label( header, field );
      if ( l == null ) {
        throw new DocumentApplier.Refused( "The header for " + field + " has no label to change; edit it in Report Designer" );
      }
      String text = title( after, standard );
      l.setAttribute( CORE, AttributeNames.Core.VALUE, text );
      l.setAttribute( WIZARD, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, text.equals( field ) );
    }

    // ---------- cells

    @Override
    protected CrosstabCellBody createCellBody() {
      if ( body == null ) {
        CrosstabCellBody made = super.createCellBody();
        widen( made.getHeader(), true );
        return made;
      }
      reconcile( body.getHeader(), true );
      body.addElement( createDetailsCell( "details-cell", null, null ) );
      return body;
    }

    @Override
    protected CrosstabCell createDetailsCell( String name, String row, String column ) {
      for ( CrosstabCell c : cells ) {
        // a cell of a total: by its fields, or by its name when it was made without its row field
        boolean same = Objects.equals( c.getRowField(), row ) || ( c.getRowField() == null && row != null && name.equals( c.getName() ) );
        if ( same && Objects.equals( c.getColumnField(), column ) && c.getParentSection() == null ) {
          c.setRowField( row );
          reconcile( c, false );
          return c;
        }
      }
      CrosstabCell made = super.createDetailsCell( name, row, column );
      // Report Designer's builder leaves the row field out; without it the engine prints no total row
      made.setRowField( row );
      widen( made, model == null );
      if ( model != null && model != made ) {
        // a new total looks like the cells it adds up
        List<Element> like = elements( model );
        if ( model.getParentSection() != null ) {
          made.clear();
          like.forEach( e -> made.addElement( (Element) e.derive( false ) ) );
          made.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, model.getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH, null ) );
          Expression least = model.getStyleExpression( ElementStyleKeys.MIN_WIDTH );
          made.setStyleExpression( ElementStyleKeys.MIN_WIDTH, least == null ? null : least.getInstance() );
        }
      }
      return made;
    }

    /** Several measures share a column that has room for all of them; one gets what its texts need from the engine. */
    private void widen( Band cell, boolean changed ) {
      ElementStyleSheet style = cell.getStyle();
      Object width = style.isLocalKey( ElementStyleKeys.MIN_WIDTH ) ? style.getStyleProperty( ElementStyleKeys.MIN_WIDTH ) : null;
      Expression formula = cell.getStyleExpression( ElementStyleKeys.MIN_WIDTH );
      boolean ours = was.measures().size() > 1 && same( width, total( was ) ) && formula instanceof FormulaExpression
        && least( total( was ) ).equals( ( (FormulaExpression) formula ).getFormula() );
      if ( ours || changed && width == null && formula == null ) {
        FormulaExpression least = null;
        if ( now.measures().size() > 1 ) {
          least = new FormulaExpression();
          least.setFormula( least( total( now ) ) );
        }
        style.setStyleProperty( ElementStyleKeys.MIN_WIDTH, least == null ? null : (Float) total( now ) );
        cell.setStyleExpression( ElementStyleKeys.MIN_WIDTH, least );
      }
    }

    /** The elements of the measures in a cell (or their labels in the header): kept, added, left out and put in order. */
    private void reconcile( Band band, boolean header ) {
      Map<String, Element> have = new LinkedHashMap<>();
      List<Element> before = new ArrayList<>();
      List<Element> after = new ArrayList<>();
      Set<String> old = new HashSet<>();
      was.measures().forEach( m -> old.add( m.field() ) );
      for ( Element e : elements( band ) ) {
        String f = header ? (String) e.getAttribute( WIZARD, AttributeNames.Wizard.LABEL_FOR ) : field( e );
        if ( f != null && old.contains( f ) && !have.containsKey( f ) ) {
          have.put( f, e );
        } else {
          ( have.isEmpty() ? before : after ).add( e );
        }
      }
      List<String> was = new ArrayList<>();
      this.was.measures().forEach( m -> was.add( m.field() ) );
      List<String> fields = new ArrayList<>();
      now.measures().forEach( m -> fields.add( m.field() ) );
      if ( !was.equals( fields ) ) {
        List<Element> all = new ArrayList<>( before );
        for ( Measure m : now.measures() ) {
          Element e = have.get( m.field() );
          if ( e == null ) {
            CrosstabDetail d = detail( m );
            e = header ? createLabel( d.getTitle(), d.getField(), true ) : createDetailCellContent( d );
            have.put( m.field(), e );
          }
          all.add( apart( e ) );
          // evenly is how Report Designer shares a column
          if ( same( e.getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ), -100f / was.size() ) ) {
            e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, shares( now ).get( m.field() ) );
          }
        }
        all.addAll( after );
        band.clear();
        all.forEach( band::addElement );
      }
      widen( band, !was.equals( fields ) );
      for ( Measure m : now.measures() ) {
        Element e = have.get( m.field() );
        if ( e != null ) {
          // a share of ours follows the measures and their formats, a width someone chose stays
          if ( same( e.getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ), shares( this.was ).get( m.field() ) ) ) {
            e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, shares( now ).get( m.field() ) );
          }
          change( e, m, header );
        }
      }
    }

    @Override
    protected Element createDetailCellContent( CrosstabDetail d ) {
      Element e = super.createDetailCellContent( d );
      for ( Measure m : now.measures() ) {
        if ( m.field().equals( d.getField() ) && m.format() != null ) {
          e.setAttribute( CORE, AttributeNames.Core.FORMAT_STRING, m.format() );
        }
      }
      e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, shares( now ).get( d.getField() ) );
      return apart( e );
    }

    /** A number in a header is a name (a year, a code): shown as it is, not with two decimals. */
    @Override
    protected Element createFieldItem( String field ) {
      Element e = super.createFieldItem( field );
      if ( e.getElementType() instanceof NumberFieldType ) {
        e.setAttribute( CORE, AttributeNames.Core.FORMAT_STRING, "0.###" );
      }
      return gap( e );
    }

    /** A label with a text of its own keeps it; the engine replaces the others' with the field's label from the data. */
    @Override
    protected Element createLabel( String text, String field, boolean split ) {
      Element e = super.createLabel( text, field, split );
      if ( !Objects.equals( text, field ) ) {
        e.setAttribute( WIZARD, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, Boolean.FALSE );
      }
      if ( split ) { // the label of a measure
        e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, shares( now ).get( field ) );
      }
      return gap( e );
    }

    private CrosstabDetail detail( Measure m ) {
      return new CrosstabDetail( m.field(), title( m.title(), m.field() ), aggregation( m ) );
    }

    private void change( Element e, Measure m, boolean header ) {
      Measure before = null;
      for ( Measure x : was.measures() ) {
        before = x.field().equals( m.field() ) ? x : before;
      }
      if ( before == null ) {
        return; // made with its title and format
      }
      if ( header ) {
        if ( !Objects.equals( before.title(), m.title() ) ) {
          String text = title( m.title(), m.field() );
          e.setAttribute( CORE, AttributeNames.Core.VALUE, text );
          e.setAttribute( WIZARD, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, text.equals( m.field() ) );
        }
        return;
      }
      if ( !Objects.equals( before.format(), m.format() ) ) {
        e.setAttribute( CORE, AttributeNames.Core.FORMAT_STRING, m.format() );
      }
      if ( !Objects.equals( before.aggregation(), m.aggregation() ) ) {
        e.setAttribute( WIZARD, AttributeNames.Wizard.AGGREGATION_TYPE, aggregation( m ) );
      }
    }
  }
}
