/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.reporting.platform.plugin.connection.PentahoPmdConnectionProvider;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Metadata (MQL) editor's part of the document (RD-3.3, CWBA-247): a Metadata data source's domain, its queries'
 * MQL, the query builder's form of each query that the builder can show, and their scripts, as {"mql": {"domain",
 * "texts": {name: mql}, "builder": {name: {domain, model, distinct, columns, filters, sorts} or null}, "scripts",
 * "globalScript"}}.
 * <ul>
 *   <li>The builder form is Quick report's query (columns with aggregations, filters with operators and values, or a
 *   [param:name] parameter, sorts); the server turns it into MQL with Quick report's own builder, never taking
 *   conditions written in the browser. A query whose conditions the builder can't show is edited as raw MQL.</li>
 *   <li>Raw MQL is checked: one &lt;mql&gt; document (no DTDs or entities), this source's domain, at most
 *   {@value #MAX_TEXT} characters, and that the server's metadata can read it for the signed-in user.</li>
 *   <li>Changing a query needs the Write Report Queries permission (as SQL does); scripts are shown, never changed;
 *   the domain of a data source isn't changed here.</li>
 * </ul>
 */
final class MqlSources {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final int MAX_TEXT = 100_000;
  static final String PMD = PmdDataFactory.class.getName();

  /** The builder form to MQL for the signed-in user (the platform's metadata); replaceable in tests. */
  static Function<JsonNode, String> build = q -> {
    org.pentaho.metadata.query.model.Query query = new com.crosswalkdata.studio.reporting.meta.MetadataResource()
      .buildQuery( q, new LinkedHashMap<>(), true );
    return new org.pentaho.metadata.query.model.util.QueryXmlHelper().toXML( query );
  };
  /** Why raw MQL can't be used (the platform's metadata reads it for the user), or null; replaceable in tests. */
  static Function<String, String> validate = mql -> {
    try {
      org.pentaho.metadata.repository.IMetadataDomainRepository repo = org.pentaho.platform.engine.core.system.PentahoSystem.get(
        org.pentaho.metadata.repository.IMetadataDomainRepository.class, org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
      new org.pentaho.metadata.query.model.util.QueryXmlHelper().fromXML( repo, mql );
      return null;
    } catch ( Exception e ) {
      return "the MQL couldn't be read against the server's metadata (check the model, columns and conditions)";
    }
  };

  private MqlSources() {
  }

  static boolean handles( Object df ) {
    return df instanceof PmdDataFactory;
  }

  static ObjectNode read( PmdDataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "domain", df.getDomainId() );
    ObjectNode texts = n.putObject( "texts" );
    ObjectNode builder = n.putObject( "builder" );
    ObjectNode scripts = n.putObject( "scripts" );
    for ( String q : df.getQueryNames() ) {
      String mql = df.getQuery( q );
      texts.put( q, mql );
      builder.set( q, parse( mql ) );
      String script = df.getScript( q );
      if ( script != null && !script.isBlank() ) {
        scripts.put( q, df.getScriptingLanguage( q ) == null ? "script" : df.getScriptingLanguage( q ) );
      }
    }
    String global = df.getGlobalScript();
    n.put( "globalScript", global == null || global.isBlank() ? null : df.getGlobalScriptLanguage() == null ? "script" : df.getGlobalScriptLanguage() );
    return n;
  }

  // ------------------------------------------------------------------------------------------ MQL to the builder

  private static final String REF = "\\[([^\\[\\]\\.\"]+)\\.([^\\[\\]\\.\"]+)(?:\\.([A-Z_]+))?\\]";
  private static final String LIT = "(\"(?:[^\"]|\"\")*\"|-?\\d+(?:\\.\\d+)?(?:[eE][-+]?\\d+)?|DATEVALUE\\(\"\\d{4}-\\d{2}-\\d{2}\"\\)|TRUE\\(\\)|FALSE\\(\\))";
  private static final Pattern CMP = Pattern.compile( "^" + REF + "\\s*(=|<>|>=|<=|>|<)\\s*(?:\\[param:([A-Za-z_][A-Za-z0-9_\\-]{0,63})\\]|" + LIT + ")$" );
  private static final Pattern IN = Pattern.compile( "^(NOT\\()?IN\\(" + REF + "((?:;\\s*" + LIT + ")+|;\\s*\\[param:([A-Za-z_][A-Za-z0-9_\\-]{0,63})\\])\\)(\\))?$" );
  private static final Pattern NULLS = Pattern.compile( "^(NOT\\()?ISNA\\(" + REF + "\\)(\\))?$" );
  private static final Pattern ONE_LIT = Pattern.compile( LIT );

  /** The builder form of an MQL query, or null when the builder can't show it (then it is edited as raw MQL). */
  static ObjectNode parse( String mql ) {
    try {
      Element root = xml( mql );
      ObjectNode q = F.objectNode();
      q.put( "domain", text( root, "domain_id" ) );
      q.put( "model", text( root, "model_id" ) );
      q.put( "distinct", !"true".equalsIgnoreCase( text( first( root, "options" ), "disable_distinct" ) ) );
      Map<String, String> defaults = new LinkedHashMap<>();
      for ( Element p : children( first( root, "parameters" ), "parameter" ) ) {
        defaults.put( p.getAttribute( "name" ), p.getAttribute( "defaultValue" ) );
      }
      ArrayNode cols = q.putArray( "columns" );
      for ( Element s : children( first( root, "selections" ), "selection" ) ) {
        cols.addObject().put( "category", text( s, "view" ) ).put( "column", text( s, "column" ) ).put( "aggregation", or( text( s, "aggregation" ), "NONE" ) );
      }
      ArrayNode filters = q.putArray( "filters" );
      for ( Element c : children( first( root, "constraints" ), "constraint" ) ) {
        ObjectNode f = filter( text( c, "condition" ).trim(), defaults );
        if ( f == null ) {
          return null;
        }
        String op = text( c, "operator" ).trim();
        f.put( "combine", "OR".equalsIgnoreCase( op ) ? "OR" : "AND" );
        if ( !op.isEmpty() && !"AND".equalsIgnoreCase( op ) && !"OR".equalsIgnoreCase( op ) ) {
          return null; // AND NOT / OR NOT
        }
        filters.add( f );
      }
      ArrayNode sorts = q.putArray( "sorts" );
      for ( Element o : children( first( root, "orders" ), "order" ) ) {
        // the metadata library writes a sort's column as view_id, column_id and aggregation in the order itself
        boolean nested = first( o, "selection" ) != null;
        Element sel = nested ? first( o, "selection" ) : o;
        sorts.addObject().put( "category", text( sel, nested ? "view" : "view_id" ) ).put( "column", text( sel, nested ? "column" : "column_id" ) )
          .put( "aggregation", or( text( sel, "aggregation" ), "NONE" ) ).put( "dir", "DESC".equalsIgnoreCase( text( o, "direction" ) ) ? "DESC" : "ASC" );
      }
      if ( q.get( "domain" ).asText().isEmpty() || q.get( "model" ).asText().isEmpty() || cols.isEmpty() ) {
        return null;
      }
      return q;
    } catch ( Exception e ) {
      return null;
    }
  }

  private static ObjectNode filter( String cond, Map<String, String> defaults ) {
    Matcher m = CMP.matcher( cond );
    if ( m.matches() ) {
      String op = Map.of( "=", "EQUAL", "<>", "NOT_EQUAL", ">", "GT", ">=", "GTE", "<", "LT", "<=", "LTE" ).get( m.group( 4 ) );
      ObjectNode f = ref( m.group( 1 ), m.group( 2 ), m.group( 3 ) ).put( "op", op );
      if ( m.group( 5 ) != null ) {
        return param( f, m.group( 5 ), defaults );
      }
      f.putArray( "values" ).add( literal( m.group( 6 ) ) );
      return f;
    }
    m = IN.matcher( cond );
    // groups: 1 NOT(, 2-4 the column, 5 the values (6 one literal), 7 a parameter, 8 the closing ) of NOT
    if ( m.matches() && ( m.group( 1 ) == null ) == ( m.group( 8 ) == null ) ) {
      ObjectNode f = ref( m.group( 2 ), m.group( 3 ), m.group( 4 ) ).put( "op", m.group( 1 ) == null ? "IN" : "NOT_IN" );
      if ( m.group( 7 ) != null ) {
        return param( f, m.group( 7 ), defaults );
      }
      ArrayNode vs = f.putArray( "values" );
      Matcher l = ONE_LIT.matcher( m.group( 5 ) );
      while ( l.find() ) {
        vs.add( literal( l.group( 1 ) ) );
      }
      return f;
    }
    m = NULLS.matcher( cond );
    if ( m.matches() && ( m.group( 1 ) == null ) == ( m.group( 5 ) == null ) ) {
      ObjectNode f = ref( m.group( 2 ), m.group( 3 ), m.group( 4 ) ).put( "op", m.group( 1 ) == null ? "IS_NULL" : "NOT_NULL" );
      f.putArray( "values" );
      return f;
    }
    return null;
  }

  private static ObjectNode ref( String category, String column, String agg ) {
    return F.objectNode().put( "category", category ).put( "column", column ).put( "aggregation", agg == null ? "NONE" : agg );
  }

  private static ObjectNode param( ObjectNode f, String name, Map<String, String> defaults ) {
    f.put( "param", name );
    ArrayNode vs = f.putArray( "values" );
    String d = defaults.get( name );
    if ( d != null && !d.isEmpty() ) {
      // Quick report writes "a"|"b" (quoted, "" inside); Report Designer a bare value
      Matcher q = Pattern.compile( "\"((?:[^\"]|\"\")*)\"\\|?" ).matcher( d );
      int at = 0;
      boolean quoted = false;
      while ( q.find() && q.start() == at ) {
        vs.add( q.group( 1 ).replace( "\"\"", "\"" ) );
        at = q.end();
        quoted = true;
      }
      if ( !quoted || at != d.length() ) {
        vs.removeAll();
        vs.add( d );
      }
    }
    return f;
  }

  private static String literal( String l ) {
    if ( l.startsWith( "\"" ) ) {
      return l.substring( 1, l.length() - 1 ).replace( "\"\"", "\"" );
    }
    if ( l.startsWith( "DATEVALUE(" ) ) {
      return l.substring( 11, l.length() - 2 );
    }
    if ( l.equals( "TRUE()" ) || l.equals( "FALSE()" ) ) {
      return l.substring( 0, l.length() - 2 ).toLowerCase();
    }
    return l;
  }

  // ------------------------------------------------------------------------------------------ edits

  static int apply( AbstractReportDefinition report, String id, PmdDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return 0;
    }
    String where = id + ": Metadata data source";
    if ( !Objects.equals( before.path( "globalScript" ), after.path( "globalScript" ) ) ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
    }
    if ( after.has( "domain" ) && !Objects.equals( after.path( "domain" ).asText( null ), df.getDomainId() ) ) {
      throw new DocumentApplier.Refused( where + ": its domain isn't changed here; add a Metadata data source for another domain" );
    }
    JsonNode as = after.path( "scripts" );
    for ( String q : df.getQueryNames() ) {
      String now = as.path( q ).isTextual() ? as.get( q ).asText() : null;
      String had = df.getScript( q ) == null || df.getScript( q ).isBlank() ? null : df.getScriptingLanguage( q ) == null ? "script" : df.getScriptingLanguage( q );
      if ( !Objects.equals( now, had ) ) {
        throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
      }
    }
    return queries( where, df, before, after );
  }

  static PmdDataFactory create( String id, JsonNode a ) {
    String where = id + ": new Metadata data source";
    JsonNode mql = a.path( "mql" );
    if ( mql.has( "globalScript" ) && !mql.get( "globalScript" ).isNull() || mql.path( "scripts" ).size() > 0 ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set on the web" );
    }
    String domain = mql.path( "domain" ).asText( "" );
    if ( domain.isBlank() || domain.length() > 200 || domain.chars().anyMatch( c -> c < 0x20 ) ) {
      throw new DocumentApplier.Refused( where + ": choose a metadata domain" );
    }
    SqlSources.mayWrite( where );
    PmdDataFactory df = new PmdDataFactory();
    df.setConnectionProvider( new PentahoPmdConnectionProvider() );
    df.setDomainId( domain );
    df.setXmiFile( domain );
    for ( JsonNode q : a.path( "queries" ) ) {
      ReportData.name( q.asText(), where );
      df.setQuery( q.asText(), "", null, null );
    }
    queries( where, df, F.objectNode(), mql );
    return df;
  }

  /** Builder edits become MQL on the server; raw MQL is checked. */
  private static int queries( String where, PmdDataFactory df, JsonNode before, JsonNode after ) {
    int changes = 0;
    for ( String q : df.getQueryNames() ) {
      JsonNode b = after.path( "builder" ).get( q );
      String text = null;
      boolean form = b != null && b.isObject();
      if ( form && !Objects.equals( before.path( "builder" ).get( q ), b ) ) {
        text = built( where + ": query " + q, df, b );
      } else {
        JsonNode t = after.path( "texts" ).get( q );
        // an empty text beside an unchanged form is a query made since the report was opened: the browser doesn't have
        // its MQL yet, and the stored one stays (CWBA-425). A query emptied as MQL has no form
        boolean unknown = form && t != null && t.asText().isBlank();
        if ( t != null && t.isTextual() && !unknown && !t.asText().equals( df.getQuery( q ) ) ) {
          text = raw( where + ": query " + q, df, t.asText() );
        }
      }
      if ( text == null || text.equals( df.getQuery( q ) ) ) {
        continue;
      }
      df.setQuery( q, text, df.getScriptingLanguage( q ), df.getScript( q ) );
      changes++;
    }
    return changes;
  }

  /** A builder form's MQL (Quick report's builder, for the signed-in user). */
  static String built( String where, PmdDataFactory df, JsonNode b ) {
    SqlSources.mayWrite( where );
    if ( !Objects.equals( b.path( "domain" ).asText( null ), df.getDomainId() ) ) {
      throw new DocumentApplier.Refused( where + ": the query's domain must be the data source's (" + df.getDomainId() + ")" );
    }
    if ( b.path( "columns" ).size() > 500 || b.path( "filters" ).size() > 200 || b.path( "sorts" ).size() > 100 ) {
      throw new DocumentApplier.Refused( where + ": the query is too large" );
    }
    try {
      String text = build.apply( b );
      if ( text == null || text.isBlank() ) {
        throw new IllegalStateException(); // the metadata's writer answers null when it can't write a query; never save that as an empty one
      }
      return text;
    } catch ( RuntimeException e ) {
      String m = e.getMessage();
      boolean told = e instanceof org.pentaho.studio.util.Json.BadRequest || e instanceof com.crosswalkdata.studio.reporting.meta.NoFieldAccess;
      throw new DocumentApplier.Refused( where + ": " + ( told && m != null ? m : "the query couldn't be built" ) );
    }
  }

  /** Raw MQL, checked: one mql document of this source's domain that the server's metadata reads. */
  static String raw( String where, PmdDataFactory df, String text ) {
    SqlSources.mayWrite( where );
    if ( text.isBlank() ) {
      return "";
    }
    if ( text.length() > MAX_TEXT ) {
      throw new DocumentApplier.Refused( where + ": MQL is at most " + MAX_TEXT + " characters" );
    }
    Element root;
    try {
      root = xml( text );
    } catch ( Exception e ) {
      throw new DocumentApplier.Refused( where + ": the MQL isn't a well-formed <mql> document (DTDs and entities aren't allowed)" );
    }
    if ( !"mql".equals( root.getTagName() ) ) {
      throw new DocumentApplier.Refused( where + ": the MQL must be an <mql> document" );
    }
    if ( !Objects.equals( text( root, "domain_id" ), df.getDomainId() ) ) {
      throw new DocumentApplier.Refused( where + ": the query's domain must be the data source's (" + df.getDomainId() + ")" );
    }
    String why = validate.apply( text );
    if ( why != null ) {
      throw new DocumentApplier.Refused( where + ": " + why );
    }
    return text;
  }

  // ------------------------------------------------------------------------------------------ XML

  static Element xml( String s ) throws Exception {
    // the JDK's own parser: the server also has Apache Xerces, which newInstance() finds and which refuses ACCESS_EXTERNAL_*
    DocumentBuilderFactory f = DocumentBuilderFactory.newDefaultInstance();
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
    f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
    f.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    f.setAttribute( XMLConstants.ACCESS_EXTERNAL_SCHEMA, "" );
    f.setXIncludeAware( false );
    f.setExpandEntityReferences( false );
    DocumentBuilder b = f.newDocumentBuilder();
    Document d = b.parse( new ByteArrayInputStream( s.getBytes( StandardCharsets.UTF_8 ) ) );
    return d.getDocumentElement();
  }

  private static Element first( Element e, String name ) {
    if ( e == null ) {
      return null;
    }
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && name.equals( n.getNodeName() ) ) {
        return (Element) n;
      }
    }
    return null;
  }

  private static List<Element> children( Element e, String name ) {
    List<Element> out = new ArrayList<>();
    if ( e == null ) {
      return out;
    }
    NodeList l = e.getChildNodes();
    for ( int i = 0; i < l.getLength(); i++ ) {
      if ( l.item( i ) instanceof Element && name.equals( l.item( i ).getNodeName() ) ) {
        out.add( (Element) l.item( i ) );
      }
    }
    return out;
  }

  private static String text( Element e, String name ) {
    Element c = first( e, name );
    return c == null ? "" : c.getTextContent();
  }

  private static String or( String s, String d ) {
    return s == null || s.isEmpty() ? d : s;
  }
}
