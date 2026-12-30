/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.function.Function;
import org.pentaho.reporting.engine.classic.core.metadata.AttributeMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry;
import org.pentaho.reporting.engine.classic.core.metadata.ElementMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ElementTypeRegistry;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionPropertyMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
import org.pentaho.reporting.engine.classic.core.metadata.MetaData;
import org.pentaho.reporting.engine.classic.core.metadata.StyleMetaData;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanException;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the web Report Designer can edit, from the engine's own metadata (RD-0.3, CWBA-225): element types with their
 * attributes and style keys, style keys, report functions and expressions with their properties, and data source
 * types. The palette, property sheets, function list and data source list are built from this, so no element or
 * function type needs designer code of its own. Labels, groups and descriptions are the engine's localised ones,
 * as Report Designer shows them. Hidden and deprecated entries are included and flagged: opening an existing report
 * can meet them.
 */
public final class DesignerMetadata {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  /** The registries are fixed once the engine has booted, so the result is cached per locale. */
  private static final Map<Locale, ObjectNode> CACHE = new ConcurrentHashMap<>();

  /**
   * Types that run code or reach outside the report (review of #32): listed, but marked restricted with the reason,
   * so the designer shows them read-only unless an administrator has allowed them (RD-13.1, RD-13.4).
   */
  static String restriction( String className ) {
    String n = className.substring( className.lastIndexOf( '.' ) + 1 );
    if ( n.startsWith( "Scriptable" ) || n.startsWith( "BSF" ) || n.startsWith( "BSH" ) || n.contains( "Script" ) ) {
      return "Runs scripts on the server: off unless an administrator allows scripting";
    }
    if ( n.startsWith( "Kettle" ) ) {
      return "Runs a PDI transformation: only under the administrator's transformation policy";
    }
    return null;
  }

  private DesignerMetadata() {
  }

  public static ObjectNode get( Locale locale ) {
    return CACHE.computeIfAbsent( locale, DesignerMetadata::build );
  }

  static ObjectNode build( Locale locale ) {
    ObjectNode out = F.objectNode();
    out.put( "locale", locale.toLanguageTag() );
    Map<String, ObjectNode> styles = new LinkedHashMap<>();
    ArrayNode elements = out.putArray( "elements" );
    ElementMetaData[] els = ElementTypeRegistry.getInstance().getAllElementTypes();
    Arrays.sort( els, Comparator.comparing( ElementMetaData::getName ) );
    for ( ElementMetaData e : els ) {
      ObjectNode n = common( e, locale );
      n.put( "namespace", e.getNamespace() );
      n.put( "container", e.isContainerElement() );
      n.put( "kind", String.valueOf( e.getReportElementType() ) );
      if ( WebEditable.PALETTE.contains( e.getName() ) ) {
        n.put( "insertable", true );
        n.put( "paletteOrder", WebEditable.PALETTE.indexOf( e.getName() ) );
        n.set( "defaults", DocumentReader.values( designDefaults( e, locale ) ) );
      }
      ArrayNode attrs = n.putArray( "attributes" );
      for ( AttributeMetaData a : e.getAttributeDescriptions() ) {
        ObjectNode an = common( a, locale );
        an.put( "namespace", a.getNameSpace() );
        an.put( "type", a.getTargetType() == null ? null : a.getTargetType().getName() );
        an.put( "role", ImageValues.fetched( e, a.getNameSpace(), a.getName() ) ? ImageValues.ROLE : a.getValueRole() );
        an.put( "mandatory", a.isMandatory() );
        an.put( "computed", a.isComputed() );
        an.put( "transient", a.isTransient() );
        an.put( "designTime", a.isDesignTimeValue() );
        // RD-2.1: the choices of a type with a fixed set of values, and attributes the web doesn't change
        choices( an, a.getTargetType() );
        suggestions( an, safe( a::getEditor, null ) );
        if ( PreviewBarcodes.type( a.getNameSpace(), a.getName() ) && an.has( "suggestions" ) ) {
          an.set( "values", an.remove( "suggestions" ) ); // RD-8.3: the engine draws only these barcode types
        }
        String why = WebEditable.attributeReason( a.getNameSpace(), a.getName() );
        if ( why != null ) {
          an.put( "restricted", true );
          an.put( "restrictedReason", why );
        }
        attrs.add( an );
      }
      ArrayNode st = n.putArray( "styles" );
      for ( StyleMetaData s : e.getStyleDescriptions() ) {
        st.add( s.getName() );
        styles.computeIfAbsent( s.getName(), k -> style( s, locale ) );
      }
      elements.add( n );
    }
    // every style key the engine defines, also those no element declares
    for ( StyleKey k : StyleKey.getDefinedStyleKeys() ) {
      styles.computeIfAbsent( k.getName(), name -> F.objectNode().put( "name", name ).put( "label", name )
        .put( "type", k.getValueType().getName() ).put( "inheritable", k.isInheritable() ) );
    }
    // RD-9.1: what a crosstab's measure can be added up with
    ArrayNode aggregations = out.putArray( "aggregations" );
    Crosstabs.aggregations( locale ).forEach( ( cls, label ) -> aggregations.addObject().put( "class", cls ).put( "label", label ) );
    ArrayNode sa = out.putArray( "styles" );
    styles.values().stream().sorted( Comparator.comparing( o -> o.get( "name" ).asText() ) ).forEach( sa::add );

    ArrayNode expressions = out.putArray( "expressions" );
    ExpressionMetaData[] exs = ExpressionRegistry.getInstance().getAllExpressionMetaDatas();
    Arrays.sort( exs, Comparator.comparing( ExpressionMetaData::getName ) );
    for ( ExpressionMetaData x : exs ) {
      ObjectNode n = common( x, locale );
      n.put( "class", x.getExpressionType().getName() );
      n.put( "function", Function.class.isAssignableFrom( x.getExpressionType() ) );
      n.put( "resultType", x.getResultType() == null ? null : x.getResultType().getName() );
      restrict( n, x.getExpressionType().getName() );
      ChartSources.describe( n, x.getExpressionType() );
      BeanUtility defaults = n.path( "restricted" ).asBoolean() ? null : safe( () -> bean( x ), null );
      ArrayNode props = n.putArray( "properties" );
      for ( ExpressionPropertyMetaData p : x.getPropertyDescriptions() ) {
        ObjectNode pn = common( p, locale );
        pn.put( "type", p.getPropertyType() == null ? null : p.getPropertyType().getName() );
        pn.put( "role", p.getPropertyRole() );
        pn.put( "mandatory", p.isMandatory() );
        pn.put( "computed", p.isComputed() );
        pn.put( "designTime", p.isDesignTimeProperty() );
        // RD-5.2: the values of a type with a fixed set of them, for the function editor's choices
        choices( pn, p.getPropertyType() );
        // RD-8.1: the engine's own editor says which texts it offers, and which texts are colours or fonts
        java.beans.PropertyEditor editor = safe( p::getEditor, null );
        suggestions( pn, editor );
        format( pn, p.getPropertyType(), editor );
        if ( ChartSources.secondName( x.getExpressionType(), p.getName() ) ) {
          pn.put( "hidden", true );
        }
        // CWBA-441: what a yes/no property is when it isn't set (a chart's legend and gridlines are on)
        if ( defaults != null && ( p.getPropertyType() == boolean.class || p.getPropertyType() == Boolean.class ) ) {
          Object v = safe( () -> value( defaults, p.getName() ), null );
          if ( v != null ) {
            pn.put( "default", String.valueOf( v ) );
          }
        }
        props.add( pn );
      }
      expressions.add( n );
    }

    ArrayNode sources = out.putArray( "dataSources" );
    DataFactoryMetaData[] dfs = DataFactoryRegistry.getInstance().getAll();
    Arrays.sort( dfs, Comparator.comparing( DataFactoryMetaData::getName ) );
    for ( DataFactoryMetaData d : dfs ) {
      ObjectNode n = common( d, locale );
      n.put( "class", d.getName() );
      n.put( "editable", d.isEditable() );
      n.put( "freeFormQuery", d.isFreeFormQuery() );
      restrict( n, d.getName() );
      sources.add( n );
    }
    return out;
  }

  private static BeanUtility bean( ExpressionMetaData x ) {
    try {
      return new BeanUtility( x.create() );
    } catch ( Exception | LinkageError e ) {
      return null;
    }
  }

  private static Object value( BeanUtility bean, String name ) {
    try {
      return bean.getProperty( name );
    } catch ( BeanException e ) {
      return null;
    }
  }

  /** Report Designer's default size for an inserted element (AbstractReportElementDragHandler), in points. */
  static final float DEFAULT_WIDTH = 100f;
  static final float DEFAULT_HEIGHT = 20f;

  /**
   * A new element of a palette type as Report Designer inserts it (DefaultReportElementDragHandler and
   * BandReportElementDragHandler): 100 x 20 pt, then the type's own design-time defaults (a label's "Label", an
   * image's 50 x 50 pt and scaling, a line's zero thickness...), which may override the size.
   */
  static org.pentaho.reporting.engine.classic.core.Element designDefaults( ElementMetaData md, Locale locale ) {
    try {
      org.pentaho.reporting.engine.classic.core.metadata.ElementType type = md.create();
      org.pentaho.reporting.engine.classic.core.Element e;
      if ( "band".equals( md.getName() ) ) {
        e = new org.pentaho.reporting.engine.classic.core.Band();
        type.configureDesignTimeDefaults( e, locale );
        size( e );
      } else {
        e = (org.pentaho.reporting.engine.classic.core.Element) type.create();
        size( e );
        type.configureDesignTimeDefaults( e, locale );
      }
      return e;
    } catch ( InstantiationException ex ) {
      throw new IllegalStateException( "The engine can't create a " + md.getName(), ex );
    }
  }

  private static void size( org.pentaho.reporting.engine.classic.core.Element e ) {
    e.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_WIDTH, DEFAULT_WIDTH );
    e.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_HEIGHT, DEFAULT_HEIGHT );
  }

  /**
   * Keys whose type has more values than they keep: ElementAlignment is both horizontal and vertical alignment. The
   * wave border style isn't written either.
   */
  private static final Map<String, java.util.Set<String>> KEPT = Map.of(
    "alignment", java.util.Set.of( "left", "center", "right", "justify" ),
    "valignment", java.util.Set.of( "top", "middle", "bottom" ) );
  /** Decimal style keys a .prpt keeps as whole points (the bundle writer rounds them). */
  private static final java.util.Set<String> WHOLE_POINTS = java.util.Set.of( "min-letter-spacing", "optimum-letter-spacing", "max-letter-spacing", "word-spacing" );
  /** Style keys a .prpt doesn't keep (the bundle writer leaves them out). */
  private static final java.util.Set<String> NOT_SAVED = java.util.Set.of( "vertical-text-alignment" );

  /**
   * The values of one of the engine's types with a fixed set of them (ElementAlignment, BorderStyle, TextWrap...): its
   * enum constants, or its public static constants of its own type, as the bundle writer writes them. Only the
   * engine's own types are looked at.
   */
  static void choices( ObjectNode n, Class<?> type ) {
    if ( type != null && type.isEnum() ) {
      ArrayNode a = n.putArray( "values" );
      for ( Object c : type.getEnumConstants() ) {
        a.add( ( (Enum<?>) c ).name() );
      }
      return;
    }
    if ( type == null || !type.getName().startsWith( "org.pentaho.reporting.engine.classic.core." ) ) {
      return;
    }
    java.util.List<String> values = new java.util.ArrayList<>();
    try {
      for ( java.lang.reflect.Field f : type.getFields() ) {
        int m = f.getModifiers();
        if ( java.lang.reflect.Modifier.isStatic( m ) && java.lang.reflect.Modifier.isFinal( m ) && f.getType() == type ) {
          String v = org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry.toAttributeValue( f.get( null ) );
          if ( v != null && !values.contains( v ) ) {
            values.add( v );
          }
        }
      }
    } catch ( Exception ignored ) {
      return; // no converter for the type: it is shown read-only
    }
    if ( !values.isEmpty() ) {
      ArrayNode a = n.putArray( "values" );
      values.forEach( a::add );
    }
  }

  /**
   * The values the engine's own property editor offers (its tags: rich text types, font families...), as suggestions;
   * a type with a fixed set of values has its "values" already.
   */
  static void suggestions( ObjectNode n, java.beans.PropertyEditor editor ) {
    // only for text: other editors' tags are display names that their editor turns into values (classes...)
    if ( editor == null || n.has( "values" ) || !"java.lang.String".equals( n.path( "type" ).asText() )
      || !editor.getClass().getName().startsWith( "org.pentaho.reporting." ) ) {
      return;
    }
    String[] tags = safe( editor::getTags, null );
    if ( tags != null && tags.length > 0 && tags.length <= 500 ) {
      ArrayNode a = n.putArray( "suggestions" );
      for ( String t : tags ) {
        if ( t != null ) {
          a.add( t );
        }
      }
    }
  }

  private static void format( ObjectNode n, Class<?> type, java.beans.PropertyEditor editor ) {
    String e = editor == null ? "" : editor.getClass().getSimpleName();
    if ( java.awt.Color.class == type || e.startsWith( "Color" ) ) {
      n.put( "format", "color" );
    } else if ( java.awt.Font.class == type || e.startsWith( "FontString" ) ) {
      n.put( "format", "font" );
    }
  }

  private static void restrict( ObjectNode n, String className ) {
    String why = restriction( className );
    n.put( "restricted", why != null );
    if ( why != null ) {
      n.put( "restrictedReason", why );
    }
  }

  private static ObjectNode style( StyleMetaData s, Locale locale ) {
    ObjectNode n = common( s, locale );
    n.put( "type", s.getTargetType() == null ? null : s.getTargetType().getName() );
    choices( n, s.getTargetType() );
    suggestions( n, safe( s::getEditor, null ) );
    // the choices a report file keeps for this key (found by saving each one: PropertyRoundTripTest)
    java.util.Set<String> only = KEPT.get( s.getName() );
    if ( n.has( "values" ) && ( only != null || n.get( "values" ).toString().contains( "\"wave\"" ) ) ) {
      ArrayNode kept = F.arrayNode();
      n.get( "values" ).forEach( v -> {
        if ( ( only == null || only.contains( v.asText() ) ) && !"wave".equals( v.asText() ) ) {
          kept.add( v );
        }
      } );
      n.set( "values", kept );
    }
    if ( WHOLE_POINTS.contains( s.getName() ) ) {
      n.put( "wholeNumbers", true );
    }
    if ( NOT_SAVED.contains( s.getName() ) ) {
      n.put( "notSaved", "Report files don't keep this style" );
    }
    n.put( "inheritable", s.getStyleKey() != null && s.getStyleKey().isInheritable() );
    return n;
  }

  private static ObjectNode common( MetaData m, Locale locale ) {
    ObjectNode n = F.objectNode();
    n.put( "name", m.getName() );
    n.put( "label", safe( () -> m.getDisplayName( locale ), m.getName() ) );
    String group = safe( () -> m.getGrouping( locale ), null );
    if ( group != null ) {
      n.put( "group", group );
      n.put( "groupOrder", safe( () -> m.getGroupingOrdinal( locale ), 0 ) );
    }
    n.put( "order", safe( () -> m.getItemOrdinal( locale ), 0 ) );
    String description = safe( () -> m.getDescription( locale ), null );
    if ( description != null && !description.isBlank() ) {
      n.put( "description", description );
    }
    n.put( "hidden", m.isHidden() );
    n.put( "deprecated", m.isDeprecated() );
    n.put( "expert", m.isExpert() );
    n.put( "experimental", m.isExperimental() );
    return n;
  }

  /** A missing message key in an engine bundle must not take down the whole list. */
  private static <T> T safe( java.util.function.Supplier<T> s, T dflt ) {
    try {
      T v = s.get();
      return v == null ? dflt : v;
    } catch ( RuntimeException e ) {
      return dflt;
    }
  }
}
