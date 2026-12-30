/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.AttributeMetaData;
import org.pentaho.reporting.libraries.base.util.ObjectUtilities;
import com.crosswalkdata.studio.reporting.prd.QuickIds;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a report made from Quick settings looked like (CWBA-384), to tell later what its author changed by hand: for
 * every element its band, type and a checksum per property; a checksum per function and parameter, and one for the data
 * source and its queries. Checksums only: comparing needs no more, and so no query, connection or text of an earlier
 * version stays in the file. They are made from {@link DocumentReader}'s document, which leaves passwords out.
 */
final class QuickPrint {
  static final int MAX_ELEMENTS = 5000;
  private static final int MAX_PROPERTIES = 500;
  private static final String CORE = AttributeNames.Core.NAMESPACE;
  /** Of the report itself: compared as part of its data. */
  private static final Set<String> QUERY = Set.of( "query", "query-limit", "query-timeout" );

  /** An element; {@code element} and {@code values} only for a report that is open. */
  static final class Node {
    final String parent;
    final String type;
    final Map<String, String> properties = new TreeMap<>();
    final Map<String, String> values = new TreeMap<>();
    Element element;

    Node( String parent, String type ) {
      this.parent = parent;
      this.type = type;
    }

    void put( String key, JsonNode value ) {
      JsonNode v = normal( value );
      properties.put( key, sum( v.toString() ) );
      values.put( key, v.toString() );
    }
  }

  /** By id, in the report's order. */
  final Map<String, Node> elements = new LinkedHashMap<>();
  /** Elements without an id of their own, as {type, id of the section}: added, or copied with the original's id. */
  final List<String[]> added = new ArrayList<>();
  /** Their properties' values. */
  private final List<String> addedValues = new ArrayList<>();
  final Map<String, String> functions = new LinkedHashMap<>();
  final Map<String, String> functionValues = new LinkedHashMap<>();
  final Map<String, String> parameters = new TreeMap<>();
  String data = "";

  private QuickPrint() {
  }

  static QuickPrint of( MasterReport report ) {
    QuickPrint p = new QuickPrint();
    ObjectNode doc = DocumentReader.read( report, Locale.ROOT );
    ObjectNode root = (ObjectNode) doc.get( "report" );
    ArrayNode data = JsonNodeFactory.instance.arrayNode();
    p.element( report, root, null, QuickIds.REPORT, data );
    Node r = p.elements.get( QuickIds.REPORT );
    doc.path( "properties" ).fields().forEachRemaining( e -> r.put( "meta " + e.getKey(), e.getValue() ) );
    doc.path( "parameters" ).forEach( x -> p.parameters.merge( x.path( "name" ).asText(), sum( x ), ( a, b ) -> a + b ) );
    p.data = sum( data );
    return p;
  }

  private void element( Element e, JsonNode n, String parent, String id, ArrayNode data ) {
    String mine = id;
    if ( id == null || elements.containsKey( id ) ) {
      added.add( new String[] { e.getElementTypeName(), parent } );
      mine = null;
      Node x = new Node( parent, e.getElementTypeName() );
      properties( e, n, x );
      addedValues.addAll( x.values.values() );
    } else {
      Node x = new Node( parent, e.getElementTypeName() );
      x.element = e;
      properties( e, n, x );
      elements.put( id, x );
    }
    if ( e instanceof MasterReport || e instanceof SubReport ) {
      String prefix = e instanceof SubReport ? mine + " " : "";
      functions( n.path( "expressions" ), prefix );
      ObjectNode d = data.addObject();
      d.put( "report", prefix );
      for ( String k : new String[] { "query", "queryLimit", "queryTimeout", "inputMappings", "exportMappings" } ) {
        d.set( k, n.get( k ) );
      }
      ArrayNode sources = d.putArray( "sources" );
      n.path( "dataSources" ).forEach( s -> sources.add( source( s ) ) );
    }
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        element( s.getElement( i ), n.path( "children" ).path( i ), mine, QuickIds.of( s.getElement( i ) ), data );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand b = (RootLevelBand) e;
      for ( int i = 0; i < b.getSubReportCount(); i++ ) {
        element( b.getSubReport( i ), n.path( "subreports" ).path( i ), mine, QuickIds.of( b.getSubReport( i ) ), data );
      }
    }
  }

  /** A data source without what only describes it to the designer. */
  private static JsonNode source( JsonNode s ) {
    ObjectNode out = JsonNodeFactory.instance.objectNode();
    for ( String k : new String[] { "class", "queries", "table", "mdx", "mql", "sql" } ) {
      if ( s.has( k ) ) {
        out.set( k, s.get( k ).deepCopy() );
      }
    }
    if ( out.path( "mql" ).isObject() ) {
      ( (ObjectNode) out.get( "mql" ) ).remove( "builder" ); // the query once more, in the designer's form
    }
    return out;
  }

  private void functions( JsonNode expressions, String prefix ) {
    int unnamed = 0;
    for ( JsonNode x : expressions ) {
      String name = prefix + ( x.hasNonNull( "name" ) ? x.get( "name" ).asText() : x.path( "class" ).asText() + "#" + ++unnamed );
      JsonNode v = normal( x );
      functions.merge( name, sum( v ), ( a, b ) -> a + b ); // twice the same name: never equal to one
      functionValues.put( name, v.toString() );
    }
  }

  private static void properties( Element e, JsonNode n, Node x ) {
    if ( n.has( "fields" ) ) {
      x.put( "fields", n.get( "fields" ) );
    }
    if ( n.has( "name" ) ) {
      x.put( "attr " + CORE + " name", n.get( "name" ) );
    }
    n.path( "attributes" ).fields().forEachRemaining( ns -> ns.getValue().fields().forEachRemaining( a -> {
      String name = a.getKey();
      JsonNode v = a.getValue();
      if ( QuickIds.NAMESPACE.equals( ns.getKey() ) || ns.getKey().contains( "report-designer" ) || e instanceof MasterReport && CORE.equals( ns.getKey() ) && QUERY.contains( name ) ) {
        return;
      }
      AttributeMetaData m = e.getMetaData().getAttributeDescription( ns.getKey(), name );
      if ( m == null ? v.isTextual() : !m.isTransient() ) {
        x.put( ( v.has( "$expression" ) ? "data " : "attr " ) + ns.getKey() + " " + name, v );
      }
    } ) );
    n.path( "styles" ).fields().forEachRemaining( s -> x.put( "style " + s.getKey(), s.getValue() ) );
    n.path( "styleExpressions" ).fields().forEachRemaining( s -> x.put( "rule " + s.getKey(), s.getValue() ) );
    // property by property: the author's chart title stays when Quick changes the chart's axis
    n.path( "attributeExpressions" ).fields().forEachRemaining( ns -> ns.getValue().fields().forEachRemaining( a -> {
      JsonNode v = normal( a.getValue() );
      String key = "formula " + ns.getKey() + " " + a.getKey() + " ";
      x.put( key + "class", v.path( "class" ) );
      v.path( "properties" ).fields().forEachRemaining( p -> x.put( key + p.getKey(), p.getValue() ) );
    } ) );
  }

  private static final Map<String, JsonNode> DEFAULTS = new ConcurrentHashMap<>();

  /** A function without the properties it has anyway: a property added by a later engine isn't a change by hand. */
  private static JsonNode normal( JsonNode v ) {
    if ( v.isArray() ) {
      ArrayNode a = JsonNodeFactory.instance.arrayNode();
      v.forEach( x -> a.add( normal( x ) ) );
      return a;
    }
    if ( !v.isObject() ) {
      return v;
    }
    ObjectNode o = JsonNodeFactory.instance.objectNode();
    new TreeMap<>( fields( v ) ).forEach( ( k, x ) -> o.set( k, normal( x ) ) );
    if ( o.path( "class" ).isTextual() && o.path( "properties" ).isObject() ) {
      o.remove( "id" );
      JsonNode defaults = DEFAULTS.computeIfAbsent( o.get( "class" ).asText(), QuickPrint::defaults );
      ObjectNode p = (ObjectNode) o.get( "properties" );
      defaults.fields().forEachRemaining( d -> {
        if ( d.getValue().equals( p.get( d.getKey() ) ) ) {
          p.remove( d.getKey() );
        }
      } );
    }
    return o;
  }

  private static Map<String, JsonNode> fields( JsonNode v ) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    v.fields().forEachRemaining( e -> out.put( e.getKey(), e.getValue() ) );
    return out;
  }

  private static JsonNode defaults( String type ) {
    Expression x = ObjectUtilities.loadAndInstantiate( type, QuickPrint.class, Expression.class );
    ObjectNode none = JsonNodeFactory.instance.objectNode();
    if ( x == null ) {
      return none;
    }
    DocumentReader.read( x ).path( "properties" ).fields().forEachRemaining( p -> none.set( p.getKey(), normal( p.getValue() ) ) );
    return none;
  }

  static String sum( JsonNode v ) {
    return sum( normal( v ).toString() );
  }

  static String sum( String v ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( v.getBytes( StandardCharsets.UTF_8 ) ), 0, 10 );
    } catch ( java.security.NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /** Whether something that isn't as Quick made it uses the function. */
  boolean usedByHand( String function, QuickPrint made ) {
    Set<String> one = Set.of( function );
    return addedValues.stream().anyMatch( v -> QuickEdits.refers( v, one ) )
      || elements.entrySet().stream().anyMatch( e -> e.getValue().values.entrySet().stream().anyMatch( v -> QuickEdits.refers( v.getValue(), one )
        && !( made.elements.containsKey( e.getKey() ) && e.getValue().properties.get( v.getKey() ).equals( made.elements.get( e.getKey() ).properties.get( v.getKey() ) ) ) ) )
      || functionValues.entrySet().stream().anyMatch( f -> !f.getKey().equals( function ) && QuickEdits.refers( f.getValue(), one )
        && !functions.get( f.getKey() ).equals( made.functions.get( f.getKey() ) ) );
  }

  // ---------------------------------------------------------------------------------------------- in the file

  ObjectNode toJson() {
    ObjectNode n = JsonNodeFactory.instance.objectNode();
    ObjectNode es = n.putObject( "elements" );
    elements.forEach( ( id, x ) -> {
      ObjectNode e = es.putObject( id );
      e.put( "in", x.parent );
      e.put( "type", x.type );
      ObjectNode p = e.putObject( "properties" );
      x.properties.forEach( p::put );
    } );
    ObjectNode f = n.putObject( "functions" );
    functions.forEach( f::put );
    ObjectNode p = n.putObject( "parameters" );
    parameters.forEach( p::put );
    n.put( "data", data );
    return n;
  }

  /** Null when it isn't what {@link #toJson} writes, or is larger than a Quick report gets. */
  static QuickPrint from( JsonNode n ) {
    JsonNode es = n.path( "elements" );
    if ( !es.isObject() || es.size() > MAX_ELEMENTS || !es.has( QuickIds.REPORT ) || !n.path( "data" ).isTextual() ) {
      return null;
    }
    QuickPrint out = new QuickPrint();
    for ( Map.Entry<String, JsonNode> e : fields( es ).entrySet() ) {
      JsonNode x = e.getValue();
      if ( !x.path( "type" ).isTextual() || !( x.path( "in" ).isTextual() || x.path( "in" ).isNull() ) ) {
        return null;
      }
      Node node = new Node( x.get( "in" ).textValue(), x.get( "type" ).textValue() );
      if ( !texts( x.path( "properties" ), node.properties, MAX_PROPERTIES ) ) {
        return null;
      }
      out.elements.put( e.getKey(), node );
    }
    out.data = n.get( "data" ).textValue();
    return texts( n.path( "functions" ), out.functions, MAX_ELEMENTS ) && texts( n.path( "parameters" ), out.parameters, MAX_ELEMENTS ) ? out : null;
  }

  private static boolean texts( JsonNode n, Map<String, String> into, int max ) {
    if ( !n.isObject() || n.size() > max ) {
      return false;
    }
    for ( Map.Entry<String, JsonNode> e : fields( n ).entrySet() ) {
      if ( !e.getValue().isTextual() ) {
        return false;
      }
      into.put( e.getKey(), e.getValue().textValue() );
    }
    return true;
  }
}
