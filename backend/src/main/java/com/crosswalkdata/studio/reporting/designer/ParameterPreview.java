/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.AbstractParameter;
import org.pentaho.reporting.engine.classic.core.parameters.ListParameter;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractMDXDataFactory;
import com.crosswalkdata.studio.reporting.sources.QueryGuard;
import org.pentaho.studio.util.Json;

import javax.swing.table.TableModel;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

/**
 * The parameter preview (RD-4.2, CWBA-252): the parameter panel as a viewer will see it, for the parameter list being
 * edited, with each list's values read from its query using the other parameters' values (cascading).
 * <ul>
 *   <li>The edited parameter list goes through {@link ParameterSources} exactly as a save would; queries, connections
 *   and data sources are always the stored file's, never the browser's.</li>
 *   <li>Values from the browser are only parameter values: each is converted to its parameter's declared type (one
 *   value, or at most {@value #MAX_VALUES} for a multi-value parameter, {@value #MAX_TEXT} characters each); one that
 *   doesn't convert is an error on that parameter and isn't used.</li>
 *   <li>A list's query runs under the data source rules: only types the designer runs; the JDBC policy; for SQL an
 *   approved JNDI connection (or an embedded one the policy allows) and, for authors who aren't administrators, the
 *   query guard on the stored text; for MDX an approved Mondrian catalog and the MDX guard; no scripts; read-only
 *   connections; at most {@value #MAX_CHOICES} values; the designer's time limit, shared by all of a request's lists;
 *   at most {@value #MAX_LISTS} lists per request. The caller holds the user's OpenLimit slot.</li>
 *   <li>Default-value and post-processing formulas go through {@link DesignerFormulas}.</li>
 * </ul>
 */
final class ParameterPreview {
  private static final Log LOG = LogFactory.getLog( ParameterPreview.class );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final String CORE = ParameterAttributeNames.Core.NAMESPACE;
  /** The most values a list shows (more are marked). */
  static final int MAX_CHOICES = 500;
  /** The most lists whose queries one preview runs. */
  static final int MAX_LISTS = 50;
  /** The most values a multi-value parameter takes from the browser, and their length. */
  static final int MAX_VALUES = 1000;
  static final int MAX_TEXT = 4000;

  private ParameterPreview() {
  }

  /**
   * @param parameters the edited parameter list (the document's form), or null for the stored one
   * @param values     the viewer's values by parameter name: a text, or an array of texts for a multi-value parameter
   * @return {parameters: [{name, label, renderType, hidden, mandatory, multi, valueType, layout, visibleItems, list,
   * choices: [{value, label}], more, value: [text], error, note}], notes}
   */
  static ObjectNode panel( MasterReport stored, JsonNode parameters, JsonNode values ) {
    return panel( stored, parameters, values, new LinkedHashMap<>() );
  }

  /** @param current filled with each parameter's final value, as its type (RD-7.1: what the report preview runs with) */
  static ObjectNode panel( MasterReport stored, JsonNode parameters, JsonNode values, Map<String, Object> current ) {
    return panel( stored, parameters, values, current, Set.of() );
  }

  /**
   * @param unsaved the names of queries the browser has added since the last save (CWBA-1274). An edited list may name
   *                one; it isn't run here, its list says so. Only names: no query, connection or text comes from the
   *                browser, and every query that runs is the stored report's.
   */
  static ObjectNode panel( MasterReport stored, JsonNode parameters, JsonNode values, Map<String, Object> current, Set<String> unsaved ) {
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    if ( parameters != null && parameters.isArray() ) {
      ParameterSources.apply( copy, DocumentReader.parameterList( copy.getParameterDefinition() ), parameters, unsaved );
    }
    if ( values != null && !values.isMissingNode() && !values.isNull() && ( !values.isObject() || values.size() > ParameterSources.MAX_PARAMETERS ) ) {
      throw new DocumentApplier.Refused( "values are given by parameter name, at most " + ParameterSources.MAX_PARAMETERS );
    }
    ObjectNode out = F.objectNode();
    ArrayNode notes = out.putArray( "notes" );
    ArrayNode panel = out.putArray( "parameters" );
    ParameterDefinitionEntry[] entries = copy.getParameterDefinition() == null ? new ParameterDefinitionEntry[ 0 ]
      : copy.getParameterDefinition().getParameterDefinitions();

    for ( ParameterDefinitionEntry p : entries ) {
      SystemValues.free( p.getName(), "A parameter of the report" ); // its value would go to the lists' queries
    }

    // the data sources a list may read: the types the designer runs, with connections the policy allows
    List<DataFactory> all = DesignerFields.flatten( copy.getDataFactory(), copy );
    CompoundDataFactory usable = new CompoundDataFactory();
    for ( DataFactory df : all ) {
      if ( DesignerFields.queryable.test( df.getClass().getName() ) && ConnectionRules.runReason( df ) == null ) {
        usable.add( df );
      }
    }
    copy.setDataFactory( usable );
    int reportTimeout = copy.getQueryTimeout();
    int seconds = Math.max( 1, Math.min( DesignerFields.TIMEOUT_SECONDS, reportTimeout > 0 ? reportTimeout : Integer.MAX_VALUE ) );
    long deadline = System.currentTimeMillis() + DesignerFields.TIMEOUT_SECONDS * 1000L;

    // the browser's values, converted to their parameters' types; the others start as their stored defaults
    Map<String, String> errors = new LinkedHashMap<>();
    Set<String> given = new LinkedHashSet<>();
    for ( ParameterDefinitionEntry p : entries ) {
      JsonNode v = values == null ? null : values.get( p.getName() );
      if ( v != null && !v.isNull() ) {
        given.add( p.getName() );
        try {
          current.put( p.getName(), value( v, p.getValueType() == null ? String.class : p.getValueType() ) );
        } catch ( DocumentApplier.Refused r ) {
          errors.put( p.getName(), r.getMessage() );
          current.put( p.getName(), null );
        }
      } else {
        current.put( p.getName(), p instanceof AbstractParameter ? ( (AbstractParameter) p ).getDefaultValue() : null );
      }
    }

    ObjectNode known = F.objectNode();
    int lists = 0;
    for ( ParameterDefinitionEntry p : entries ) {
      String name = p.getName();
      Class<?> type = p.getValueType() == null ? String.class : p.getValueType();
      ObjectNode n = panel.addObject();
      n.put( "name", name );
      n.put( "label", attr( p, ParameterAttributeNames.Core.LABEL, name ) );
      n.put( "renderType", attr( p, ParameterAttributeNames.Core.TYPE, null ) );
      n.put( "hidden", "true".equals( attr( p, ParameterAttributeNames.Core.HIDDEN, null ) ) );
      n.put( "mandatory", p.isMandatory() );
      n.put( "multi", type.isArray() );
      n.put( "valueType", type.getName() );
      n.put( "layout", attr( p, ParameterAttributeNames.Core.LAYOUT, null ) );
      n.put( "visibleItems", attr( p, ParameterAttributeNames.Core.VISIBLE_ITEMS, null ) );
      Object v = current.get( name );
      String error = errors.get( name );
      if ( !given.contains( name ) ) {
        String formula = attr( p, ParameterAttributeNames.Core.DEFAULT_VALUE_FORMULA, null );
        if ( formula != null && !formula.isBlank() ) {
          List<String> fnotes = new ArrayList<>();
          Object computed = ParameterDefaults.formula( p, formula, known, fnotes );
          fnotes.forEach( notes::add );
          if ( computed != null ) {
            v = type.isArray() && !computed.getClass().isArray() ? single( type, computed ) : computed;
          }
        }
      }
      boolean list = p instanceof ListParameter;
      n.put( "list", list );
      if ( list ) {
        ListParameter l = (ListParameter) p;
        current.put( name, v );
        String why = lists >= MAX_LISTS ? "At most " + MAX_LISTS + " lists are previewed at once" : null;
        if ( why == null && System.currentTimeMillis() >= deadline ) {
          why = "The preview's time ran out before this list's query ran";
        }
        if ( why == null && !( l instanceof org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter ) ) {
          why = "This kind of list is previewed in Report Designer";
        }
        List<Object[]> choices = null;
        if ( why == null ) {
          org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter dl =
            (org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter) l;
          boolean saved = all.stream().anyMatch( df -> List.of( df.getQueryNames() ).contains( dl.getQueryName() ) );
          why = !saved && unsaved.contains( dl.getQueryName() )
            ? "The values come from " + dl.getQueryName() + ", a query added since the report was saved; they show here once the report is saved"
            : reason( all, dl.getQueryName(), "The list's query", names( copy ) );
          if ( why == null ) {
            lists++;
            try {
              choices = choices( copy, usable, dl, seconds, deadline, row( current ) );
            } catch ( TimeoutException e ) {
              why = "The list's query took longer than the time allowed";
            } catch ( DocumentApplier.Refused r ) {
              why = r.getMessage();
            } catch ( Exception e ) {
              String id = UUID.randomUUID().toString().substring( 0, 8 );
              if ( LOG.isDebugEnabled() ) {
                LOG.debug( "Previewing the values of parameter " + name + " failed [" + id + "]", e );
              }
              why = "The list's query couldn't be run (error " + id + ")";
            }
          }
        }
        if ( why != null ) {
          n.put( "note", why );
        }
        ArrayNode cs = n.putArray( "choices" );
        List<String> keys = new ArrayList<>();
        if ( choices != null ) {
          for ( int i = 0; i < Math.min( MAX_CHOICES, choices.size() ); i++ ) {
            String key = key( choices.get( i )[ 0 ], type );
            keys.add( key );
            Object label = choices.get( i )[ 1 ];
            cs.addObject().put( "value", key ).put( "label", label == null ? key : DesignerFields.cell( label ) );
          }
          n.put( "more", choices.size() > MAX_CHOICES );
          // auto-fill: no value yet, the first choice
          if ( empty( v ) && error == null && !keys.isEmpty() && "true".equals( attr( p, ParameterAttributeNames.Core.AUTOFILL_SELECTION, null ) ) ) {
            try {
              v = value( F.textNode( keys.get( 0 ) ), type );
            } catch ( DocumentApplier.Refused ignored ) {
              // a key that doesn't convert stays unselected
            }
          }
          if ( error == null && !empty( v ) && l.isStrictValueCheck() && !( choices.size() > MAX_CHOICES ) ) {
            for ( String t : texts( v ) ) {
              if ( !keys.contains( t ) ) {
                error = t + " isn't one of the choices";
                break;
              }
            }
          }
        }
      }
      // the post-processing formula sees the value as [name]
      String post = attr( p, ParameterAttributeNames.Core.POST_PROCESSOR_FORMULA, null );
      if ( error == null && post != null && !post.isBlank() ) {
        ObjectNode with = known.deepCopy();
        ParameterDefaults.know( with, name, v );
        List<String> fnotes = new ArrayList<>();
        Object processed = ParameterDefaults.formula( p, post, with, fnotes );
        for ( String s : fnotes ) {
          notes.add( s.replace( "default formula", "post-processing formula" ).replace( "its stored default is used", "the value is used as it is" ) );
        }
        if ( processed != null ) {
          v = type.isArray() && !processed.getClass().isArray() ? single( type, processed ) : processed;
        }
      }
      if ( error == null && empty( v ) && n.get( "mandatory" ).asBoolean() ) {
        error = "A value is required";
      }
      ArrayNode shown = n.putArray( "value" );
      texts( v ).forEach( shown::add );
      if ( error != null ) {
        n.put( "error", error );
      }
      current.put( name, error == null ? v : null );
      ParameterDefaults.know( known, name, error == null ? v : null );
    }
    return out;
  }

  /**
   * Why a query isn't run with the browser's parameter values, or null: the data source rules for the source that
   * answers it (the parameter lists' queries, and every query of the report preview, RD-7.1).
   *
   * @param what   the query as the message names it ("The list's query")
   * @param params the parameter names the query may use
   */
  static String reason( List<DataFactory> all, String query, String what, Set<String> params ) {
    DataFactory owner = null;
    for ( DataFactory df : all ) {
      if ( List.of( df.getQueryNames() ).contains( query ) ) {
        owner = df;
        break;
      }
    }
    if ( owner == null ) {
      return "The report has no query named " + query + "; save the report to preview a new query";
    }
    String cls = owner.getClass().getName();
    if ( !DesignerFields.queryable.test( cls ) ) {
      return what + " is on a " + cls.substring( cls.lastIndexOf( '.' ) + 1 ) + " data source, which the web designer doesn't run; preview it in Report Designer";
    }
    String why = ConnectionRules.runReason( owner );
    if ( why != null ) {
      return what + " doesn't run here: its connection isn't opened: " + why;
    }
    why = ConnectionRules.scriptReason( owner, query );
    if ( why != null ) {
      return why;
    }
    if ( owner instanceof SQLReportDataFactory ) {
      SQLReportDataFactory sql = (SQLReportDataFactory) owner;
      why = SqlSources.runnable( sql );
      if ( why != null ) {
        return what + " doesn't run here: " + why;
      }
      try {
        SqlSources.guard( what, text( sql.getQuery( query ) ), params );
      } catch ( DocumentApplier.Refused r ) {
        return r.getMessage();
      }
      return null;
    }
    if ( MdxSources.handles( owner ) ) {
      if ( !( owner instanceof AbstractMDXDataFactory ) && MdxSources.olap4jCatalog( owner ) == null ) {
        return what + " is on an olap4j source; preview it in Report Designer";
      }
      String catalog = MdxSources.catalog( owner );
      if ( MdxSources.approved( catalog ) == null ) {
        return what + " doesn't run here: the catalog " + catalog + " isn't approved for report queries; an administrator approves catalogs";
      }
      if ( !Boolean.TRUE.equals( ConnectionRules.admin.get() ) ) {
        try {
          QueryGuard.checkMdx( text( ConnectionRules.call( owner, "getQuery", query ) ), params );
        } catch ( Json.BadRequest e ) {
          return what + ": " + e.getMessage();
        }
      }
      return null;
    }
    // static tables and Metadata (the model's own security applies) run as they are
    return null;
  }

  /** The names of a report's parameters. */
  static Set<String> names( MasterReport report ) {
    Set<String> names = new LinkedHashSet<>();
    if ( report.getParameterDefinition() != null ) {
      for ( ParameterDefinitionEntry e : report.getParameterDefinition().getParameterDefinitions() ) {
        names.add( e.getName() );
      }
    }
    return names;
  }

  /** The list's [value, label] rows: at most MAX_CHOICES + 1, so a longer list is marked. */
  private static List<Object[]> choices( MasterReport copy, CompoundDataFactory usable,
                                         org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter l, int seconds, long deadline,
                                         StaticDataRow params ) throws Exception {
    String key = l.getKeyColumn();
    String label = l.getTextColumn() == null ? key : l.getTextColumn();
    long left = Math.max( 1, deadline - System.currentTimeMillis() );
    TableModel t = DesignerFields.run( copy, usable, l.getQueryName(), seconds, left, MAX_CHOICES + 1,
      key.equals( label ) ? new String[] { key } : new String[] { key, label }, params );
    int k = column( t, key );
    int x = column( t, label );
    if ( k < 0 ) {
      throw new DocumentApplier.Refused( "The list's query has no column " + key );
    }
    if ( x < 0 ) {
      x = k;
    }
    List<Object[]> rows = new ArrayList<>();
    for ( int r = 0; r < t.getRowCount(); r++ ) {
      rows.add( new Object[] { t.getValueAt( r, k ), t.getValueAt( r, x ) } );
    }
    return rows;
  }

  private static int column( TableModel t, String name ) {
    for ( int c = 0; c < t.getColumnCount(); c++ ) {
      if ( name.equals( t.getColumnName( c ) ) ) {
        return c;
      }
    }
    return -1;
  }

  /** The current values as the data row a list's query runs with. */
  private static StaticDataRow row( Map<String, Object> current ) {
    return new StaticDataRow( current.keySet().toArray( new String[ 0 ] ), current.values().toArray() );
  }

  /** A value from the browser, converted to the parameter's type (several for an array type). */
  static Object value( JsonNode v, Class<?> type ) {
    if ( type.isArray() ) {
      List<JsonNode> items = new ArrayList<>();
      if ( v.isArray() ) {
        v.forEach( items::add );
      } else if ( v.isValueNode() ) {
        items.add( v );
      } else {
        throw new DocumentApplier.Refused( "The values are a list of texts" );
      }
      if ( items.size() > MAX_VALUES ) {
        throw new DocumentApplier.Refused( "At most " + MAX_VALUES + " values" );
      }
      List<Object> out = new ArrayList<>();
      for ( JsonNode i : items ) {
        Object o = one( i, type.getComponentType() );
        if ( o != null ) {
          out.add( o );
        }
      }
      Object a = Array.newInstance( type.getComponentType(), out.size() );
      for ( int i = 0; i < out.size(); i++ ) {
        Array.set( a, i, out.get( i ) );
      }
      return a;
    }
    if ( !v.isValueNode() ) {
      throw new DocumentApplier.Refused( "This parameter takes one value" );
    }
    return one( v, type );
  }

  private static Object one( JsonNode v, Class<?> type ) {
    if ( v.isNull() || !v.isValueNode() ) {
      return null;
    }
    String s = v.asText();
    if ( s.length() > MAX_TEXT ) {
      throw new DocumentApplier.Refused( "A value is at most " + MAX_TEXT + " characters" );
    }
    if ( s.isEmpty() ) {
      return null;
    }
    String msg;
    try {
      return TableSources.convert( "", s, type );
    } catch ( DocumentApplier.Refused r ) {
      msg = r.getMessage().startsWith( ": " ) ? r.getMessage().substring( 2 ) : r.getMessage();
    }
    throw new DocumentApplier.Refused( msg );
  }

  /** A single computed value as a one-element array of the parameter's type. */
  private static Object single( Class<?> type, Object v ) {
    Object a = Array.newInstance( type.getComponentType(), 1 );
    try {
      Array.set( a, 0, v );
      return a;
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }

  /** A list key as the parameter's type shows it (the text the browser sends back when it is chosen). */
  static String key( Object k, Class<?> type ) {
    if ( k == null ) {
      return null;
    }
    Class<?> t = type.isArray() ? type.getComponentType() : type;
    if ( t.isInstance( k ) || t == Object.class ) {
      return TableSources.text( k );
    }
    try {
      return TableSources.text( TableSources.convert( "", TableSources.text( k ), t ) );
    } catch ( RuntimeException e ) {
      return TableSources.text( k );
    }
  }

  private static List<String> texts( Object v ) {
    List<String> out = new ArrayList<>();
    if ( v == null ) {
      return out;
    }
    if ( v.getClass().isArray() ) {
      for ( int i = 0; i < Array.getLength( v ); i++ ) {
        Object e = Array.get( v, i );
        if ( e != null ) {
          out.add( TableSources.text( e ) );
        }
      }
      return out;
    }
    out.add( TableSources.text( v ) );
    return out;
  }

  private static boolean empty( Object v ) {
    return v == null || v.getClass().isArray() && Array.getLength( v ) == 0 || v instanceof String && ( (String) v ).isEmpty();
  }

  private static String attr( ParameterDefinitionEntry p, String name, String fallback ) {
    String v = p.getParameterAttribute( CORE, name, null );
    return v == null ? fallback : v;
  }

  private static String text( Object o ) {
    return o == null ? "" : String.valueOf( o );
  }
}
