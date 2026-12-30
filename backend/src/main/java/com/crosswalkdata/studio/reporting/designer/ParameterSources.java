/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.AbstractParameter;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TimeZone;

/**
 * The parameter editor's edits (RD-4.1, CWBA-251): the master report's parameters, as the document lists them
 * ({name, class, valueType, mandatory, defaultValue, query, keyColumn, textColumn, multiSelect, strict, attributes}).
 * <ul>
 *   <li>Plain and list parameters can be added, changed, reordered and deleted; other kinds are kept as they are.</li>
 *   <li>Value types come from a list (and their arrays, for multi-value parameters); a default value is converted to the
 *   parameter's type by the engine's converters, never taken as given.</li>
 *   <li>Only the core attributes the editor offers can change (label, display type, hidden, layout, visible items,
 *   data format, time zone, default-value and post-processing formulas, re-evaluation, auto-fill, group); the html
 *   namespace (script event handlers, raw content) and any other attribute are kept as they are. Formulas go through
 *   {@link DesignerFormulas} (no data source queries from a formula; at most {@value DesignerFormulas#MAX_LENGTH}
 *   characters).</li>
 *   <li>A list parameter's query must be one of the report's queries; running it (prompts, preview) follows the data
 *   source rules (RD-4.2).</li>
 * </ul>
 */
final class ParameterSources {
  static final String CORE = ParameterAttributeNames.Core.NAMESPACE;
  static final int MAX_PARAMETERS = 200;
  static final int MAX_TEXT = 500;
  static final Map<String, Class<?>> TYPES = new LinkedHashMap<>();
  static final Set<String> RENDER_TYPES = Set.of( "dropdown", "list", "radio", "checkbox", "togglebutton", "textbox", "datepicker", "multi-line" );
  /** The core attributes the editor offers, and what each takes: text, bool, int, formula, enum. */
  static final Map<String, String> ATTRIBUTES = new LinkedHashMap<>();

  static {
    for ( Class<?> c : new Class<?>[] { String.class, Integer.class, Long.class, Short.class, Double.class, Float.class, BigDecimal.class, Number.class,
      Boolean.class, java.util.Date.class, java.sql.Date.class, java.sql.Timestamp.class, Object.class } ) {
      TYPES.put( c.getName(), c );
      Class<?> array = Array.newInstance( c, 0 ).getClass();
      TYPES.put( array.getName(), array );
    }
    ATTRIBUTES.put( "label", "text" );
    ATTRIBUTES.put( "parameter-render-type", "render" );
    ATTRIBUTES.put( "hidden", "bool" );
    ATTRIBUTES.put( "parameter-layout", "layout" );
    ATTRIBUTES.put( "parameter-visible-items", "int" );
    ATTRIBUTES.put( "data-format", "text" );
    ATTRIBUTES.put( "timezone", "timezone" );
    ATTRIBUTES.put( "default-value-formula", "formula" );
    ATTRIBUTES.put( "post-processor-formula", "formula" );
    ATTRIBUTES.put( "re-evaluate-on-failed-values", "bool" );
    ATTRIBUTES.put( "autofill-selection", "bool" );
    ATTRIBUTES.put( "parameter-group", "text" );
    ATTRIBUTES.put( "parameter-group-label", "text" );
    ATTRIBUTES.put( "display-time-selector", "bool" );
  }

  private ParameterSources() {
  }

  /** Applies the parameter list's edits; returns how many parameters changed. */
  static int apply( MasterReport report, JsonNode before, JsonNode after ) {
    return apply( report, before, after, Set.of() );
  }

  /**
   * As {@link #apply(MasterReport, JsonNode, JsonNode)}, where a list may also take its values from one of
   * {@code unsaved}: queries the browser has added since the last save (CWBA-1274, the parameter preview only). These
   * are names and nothing else; a save checks the list against the stored queries again.
   */
  static int apply( MasterReport report, JsonNode before, JsonNode after, Set<String> unsaved ) {
    if ( after == null || after.isMissingNode() || Objects.equals( before, after ) ) {
      return 0;
    }
    if ( !after.isArray() || after.size() > MAX_PARAMETERS ) {
      throw new DocumentApplier.Refused( "A report has at most " + MAX_PARAMETERS + " parameters" );
    }
    ParameterDefinitionEntry[] stored = report.getParameterDefinition() == null ? new ParameterDefinitionEntry[ 0 ]
      : report.getParameterDefinition().getParameterDefinitions();
    Map<String, ParameterDefinitionEntry> byName = new LinkedHashMap<>();
    Map<String, JsonNode> storedJson = new LinkedHashMap<>();
    for ( int i = 0; i < stored.length; i++ ) {
      byName.put( stored[ i ].getName(), stored[ i ] );
      storedJson.put( stored[ i ].getName(), before.get( i ) );
    }
    Set<String> queries = new LinkedHashSet<>( ReportData.queryNames( report ) );
    queries.addAll( unsaved );
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    if ( report.getParameterDefinition() instanceof DefaultParameterDefinition ) {
      def.setValidator( ( (DefaultParameterDefinition) report.getParameterDefinition() ).getValidator() );
    }
    Set<String> seen = new LinkedHashSet<>();
    int changes = 0;
    int at = -1;
    for ( JsonNode p : after ) {
      at++;
      String name = p.path( "name" ).asText( "" );
      String where = "Parameter " + name;
      ReportData.name( name, "A parameter" );
      if ( !seen.add( name ) ) {
        throw new DocumentApplier.Refused( where + ": two parameters have this name" );
      }
      ParameterDefinitionEntry old = byName.get( name );
      if ( old != null && Objects.equals( storedJson.get( name ), p ) ) {
        def.addParameterDefinition( old ); // unchanged: kept exactly
        continue;
      }
      SystemValues.free( name, where );
      if ( old == null && after.size() == stored.length && renamed( stored[ at ].getName(), before.get( at ), after, p ) ) {
        old = stored[ at ];
      }
      def.addParameterDefinition( build( where, p, old, queries ) );
      changes++;
    }
    changes += (int) byName.keySet().stream().filter( n -> !seen.contains( n ) ).count();
    if ( !seen.equals( byName.keySet() ) || changes > 0 ) {
      report.setParameterDefinition( def );
    }
    // reordering alone is a change too
    return changes > 0 || !new ArrayList<>( seen ).equals( new ArrayList<>( byName.keySet() ) ) ? Math.max( changes, 1 ) : 0;
  }

  /**
   * Whether a parameter with a new name is the stored one of its place renamed: that name is gone from the list, and
   * what the editor doesn't offer (Report Designer's role, say) is all still there.
   */
  private static boolean renamed( String oldName, JsonNode was, JsonNode after, JsonNode now ) {
    for ( JsonNode p : after ) {
      if ( oldName.equals( p.path( "name" ).asText() ) ) {
        return false;
      }
    }
    return was.path( "class" ).equals( now.path( "class" ) ) && others( was ).equals( others( now ) );
  }

  /** A parameter's attributes that the editor doesn't offer. */
  private static Map<String, JsonNode> others( JsonNode p ) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    p.path( "attributes" ).fields().forEachRemaining( ns -> ns.getValue().fields().forEachRemaining( a -> {
      if ( !CORE.equals( ns.getKey() ) || !ATTRIBUTES.containsKey( a.getKey() ) ) {
        out.put( ns.getKey() + " " + a.getKey(), a.getValue() );
      }
    } ) );
    return out;
  }

  private static ParameterDefinitionEntry build( String where, JsonNode p, ParameterDefinitionEntry old, Set<String> queries ) {
    String cls = p.path( "class" ).asText( "" );
    boolean list = DefaultListParameter.class.getName().equals( cls );
    if ( !list && !PlainParameter.class.getName().equals( cls ) ) {
      throw new DocumentApplier.Refused( where + ": only plain and list parameters are edited on the web; edit this one in Report Designer" );
    }
    if ( old != null && !( old instanceof PlainParameter || old instanceof DefaultListParameter ) ) {
      throw new DocumentApplier.Refused( where + ": this kind of parameter is edited in Report Designer" );
    }
    Class<?> type = TYPES.get( p.path( "valueType" ).asText( "java.lang.String" ) );
    if ( type == null ) {
      throw new DocumentApplier.Refused( where + ": its value type isn't one the editor offers" );
    }
    AbstractParameter n;
    if ( list ) {
      String query = p.path( "query" ).asText( "" );
      if ( !queries.contains( query ) ) {
        throw new DocumentApplier.Refused( where + ": its values come from a query of the report; " + query + " isn't one" );
      }
      String key = text( where, p, "keyColumn", true );
      String label = text( where, p, "textColumn", false );
      boolean multi = p.path( "multiSelect" ).asBoolean( false );
      if ( multi != type.isArray() ) {
        throw new DocumentApplier.Refused( where + ": a multi-value parameter has an array value type, a single-value one doesn't" );
      }
      DefaultListParameter l = new DefaultListParameter( query, key, label == null ? key : label, p.path( "name" ).asText(), multi,
        p.path( "strict" ).asBoolean( true ), type );
      n = l;
    } else {
      n = new PlainParameter( p.path( "name" ).asText(), type );
    }
    n.setMandatory( p.path( "mandatory" ).asBoolean( false ) );
    n.setDefaultValue( defaultValue( where, p.get( "defaultValue" ), type ) );
    // attributes: the stored ones first (other namespaces, attributes the editor doesn't offer), then the core edits
    JsonNode attrs = p.path( "attributes" );
    if ( old != null ) {
      for ( String ns : old.getParameterAttributeNamespaces() ) {
        for ( String a : old.getParameterAttributeNames( ns ) ) {
          n.setParameterAttribute( ns, a, old.getParameterAttribute( ns, a, null ) );
        }
      }
    }
    for ( Iterator<String> it = attrs.fieldNames(); it.hasNext(); ) {
      String ns = it.next();
      JsonNode values = attrs.get( ns );
      for ( Iterator<String> names = values.fieldNames(); names.hasNext(); ) {
        String a = names.next();
        String now = values.get( a ).isNull() ? null : values.get( a ).asText();
        String had = old == null ? null : old.getParameterAttribute( ns, a, null );
        if ( Objects.equals( now, had ) ) {
          continue;
        }
        if ( !CORE.equals( ns ) || !ATTRIBUTES.containsKey( a ) ) {
          throw new DocumentApplier.Refused( where + ": " + a + " can't be changed on the web"
            + ( ns.endsWith( "/html" ) ? " (it puts script or raw HTML into the prompt page)" : "" ) + "; edit it in Report Designer" );
        }
        n.setParameterAttribute( ns, a, attribute( where, a, now ) );
      }
    }
    // attributes the edit removed (only the editor's own)
    if ( old != null ) {
      for ( String a : old.getParameterAttributeNames( CORE ) ) {
        if ( ATTRIBUTES.containsKey( a ) && !attrs.path( CORE ).has( a ) ) {
          n.setParameterAttribute( CORE, a, null );
        }
      }
    }
    return n;
  }

  private static String text( String where, JsonNode p, String k, boolean required ) {
    String v = p.path( k ).isTextual() ? p.get( k ).asText() : null;
    if ( v == null || v.isBlank() ) {
      if ( required ) {
        throw new DocumentApplier.Refused( where + ": choose the column its values come from" );
      }
      return null;
    }
    if ( v.length() > 200 ) {
      throw new DocumentApplier.Refused( where + ": a column name is at most 200 characters" );
    }
    return v;
  }

  /** A default value converted to the parameter's type (several values for an array type). */
  static Object defaultValue( String where, JsonNode v, Class<?> type ) {
    if ( v == null || v.isNull() || v.isTextual() && v.asText().isEmpty() ) {
      return null;
    }
    if ( type.isArray() ) {
      List<JsonNode> items = new ArrayList<>();
      if ( v.has( "$array" ) ) {
        v.get( "$array" ).forEach( items::add );
      } else if ( v.isArray() ) {
        v.forEach( items::add );
      } else {
        // the engine writes an array as one text (its array converter's CSV); read it back the same way
        try {
          Object parsed = ConverterRegistry.toPropertyValue( v.asText(), type );
          for ( int i = 0; parsed != null && i < Array.getLength( parsed ); i++ ) {
            Object e = Array.get( parsed, i );
            items.add( e == null ? com.fasterxml.jackson.databind.node.NullNode.getInstance()
              : com.fasterxml.jackson.databind.node.TextNode.valueOf( e instanceof String ? (String) e : ConverterRegistry.toAttributeValue( e ) ) );
          }
        } catch ( Exception e ) {
          throw new DocumentApplier.Refused( where + ": its default values can't be read; give them as a list" );
        }
      }
      if ( items.size() > 1000 ) {
        throw new DocumentApplier.Refused( where + ": at most 1000 default values" );
      }
      Object out = Array.newInstance( type.getComponentType(), items.size() );
      for ( int i = 0; i < items.size(); i++ ) {
        Array.set( out, i, items.get( i ).isNull() ? null : TableSources.convert( where + ": default value " + ( i + 1 ), items.get( i ).asText(), type.getComponentType() ) );
      }
      return out;
    }
    if ( !v.isValueNode() ) {
      throw new DocumentApplier.Refused( where + ": its default value is one value" );
    }
    String s = v.asText();
    if ( s.length() > 4000 ) {
      throw new DocumentApplier.Refused( where + ": a default value is at most 4000 characters" );
    }
    return TableSources.convert( where + ": default value", s, type );
  }

  private static String attribute( String where, String a, String v ) {
    if ( v == null ) {
      return null;
    }
    switch ( ATTRIBUTES.get( a ) ) {
      case "bool":
        if ( !"true".equals( v ) && !"false".equals( v ) ) {
          throw new DocumentApplier.Refused( where + ": " + a + " is true or false" );
        }
        return v;
      case "int":
        try {
          int i = Integer.parseInt( v.trim() );
          if ( i < 1 || i > 1000 ) {
            throw new NumberFormatException();
          }
          return String.valueOf( i );
        } catch ( NumberFormatException e ) {
          throw new DocumentApplier.Refused( where + ": " + a + " is a whole number from 1 to 1000" );
        }
      case "render":
        if ( !RENDER_TYPES.contains( v ) ) {
          throw new DocumentApplier.Refused( where + ": the display type is one of " + String.join( ", ", new java.util.TreeSet<>( RENDER_TYPES ) ) );
        }
        return v;
      case "layout":
        if ( !"horizontal".equals( v ) && !"vertical".equals( v ) ) {
          throw new DocumentApplier.Refused( where + ": the layout is horizontal or vertical" );
        }
        return v;
      case "timezone":
        if ( !Set.of( "server", "client", "utc" ).contains( v ) && !Set.of( TimeZone.getAvailableIDs() ).contains( v ) ) {
          throw new DocumentApplier.Refused( where + ": the time zone is server, client, utc or a time zone id" );
        }
        return v;
      case "formula":
        if ( v.length() > DesignerFormulas.MAX_LENGTH ) {
          throw new DocumentApplier.Refused( where + ": a formula is at most " + DesignerFormulas.MAX_LENGTH + " characters" );
        }
        String why = DesignerFormulas.problem( v );
        if ( why != null ) {
          throw new DocumentApplier.Refused( where + ": " + a + ": " + why );
        }
        return v.isBlank() ? null : v;
      default:
        if ( v.length() > MAX_TEXT || v.chars().anyMatch( ch -> ch < 0x20 && ch != '\t' ) ) {
          throw new DocumentApplier.Refused( where + ": " + a + " is at most " + MAX_TEXT + " characters on one line" );
        }
        return v;
    }
  }
}
