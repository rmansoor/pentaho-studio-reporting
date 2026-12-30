/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.ExpressionCollection;
import org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry;
import org.pentaho.reporting.engine.classic.core.parameters.AbstractParameter;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.parameters.ReportParameterDefinition;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;

import java.beans.PropertyDescriptor;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The report document as JSON for the web designer (RD-0.1, CWBA-223): a generic projection of the {@link MasterReport}
 * that the engine's metadata describes, so no element type, attribute or style key needs its own code.
 * <ul>
 * <li>Every element: {@code id} (its position in the tree, stable for the same file), {@code type}, {@code name},
 * {@code attributes} {namespace: {name: value}}, {@code styles} {key: value} (only the element's own, not inherited),
 * {@code attributeExpressions}, {@code styleExpressions}, {@code children}, and banded {@code subreports}.</li>
 * <li>Values are strings, converted by the engine's own value converters (ConverterRegistry), as the .prpt bundle
 * writer stores them. A value without a converter is {@code {"$opaque": "<class>"}}: shown read-only and kept as it is
 * when the document is written back (RD-0.2).</li>
 * <li>Each report (master and sub-reports): {@code query}, {@code dataSources} (type and query names; the editors come
 * with RD-3), {@code expressions} (report functions), {@code parameters} (master) or {@code inputMappings} and
 * {@code exportMappings} (sub-reports).</li>
 * <li>The master report: {@code bundle}, the .prpt's entries, which a write keeps unless the document replaces
 * them.</li>
 * </ul>
 */
public final class DocumentReader {
  public static final int VERSION = 1;
  static final String OPAQUE = "$opaque";
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  /** Attributes the engine keeps for itself: the element type object, design-time caches. */
  private static final Set<String> INTERNAL = Set.of( "element-type", "cached-layout-data", "data-cache", "data-factory" );

  private final Locale locale;
  private int opaque;

  private DocumentReader( Locale locale ) {
    this.locale = locale;
  }

  public static ObjectNode read( MasterReport report, Locale locale ) {
    DocumentReader r = new DocumentReader( locale );
    ObjectNode doc = F.objectNode();
    doc.put( "version", VERSION );
    doc.set( "report", r.report( report, "r" ) );
    doc.set( "parameters", r.parameters( report.getParameterDefinition() ) );
    doc.set( "bundle", bundle( report.getBundle() ) );
    doc.set( BundleResources.FIELD, BundleResources.read( report ) );
    doc.set( "properties", ReportSettings.read( report ) );
    doc.set( StyleSheets.FIELD, StyleSheets.read( report ) );
    doc.put( "opaqueValues", r.opaque );
    List<String> problems = SystemValues.problems( report );
    if ( !problems.isEmpty() ) {
      // it opens and can be repaired; until then preview and export refuse it
      problems.forEach( doc.putArray( "problems" )::add );
    }
    return doc;
  }

  /** An element's own attributes and styles as the document gives them (RD-1.3: a palette type's defaults). */
  static ObjectNode values( Element e ) {
    ObjectNode n = new DocumentReader( Locale.ROOT ).element( e, "t" );
    ObjectNode out = F.objectNode();
    out.set( "attributes", n.get( "attributes" ) );
    out.set( "styles", n.get( "styles" ) );
    return out;
  }

  /** RD-10.1: a style rule's own styles, as an element's are given. */
  static ObjectNode stylesOf( ElementStyleSheet style ) {
    return new DocumentReader( Locale.ROOT ).styles( style );
  }

  /** One expression as the document gives it (CWBA-263: what a new chart or collector starts with). */
  static ObjectNode read( Expression x ) {
    return new DocumentReader( Locale.ROOT ).expression( x );
  }

  private ObjectNode report( AbstractReportDefinition report, String id ) {
    ObjectNode n = element( report, id );
    n.put( "query", report.getQuery() );
    n.put( "queryLimit", report.getQueryLimit() );
    n.put( "queryTimeout", report.getQueryTimeout() );
    n.set( "dataSources", dataSources( report.getDataFactory() ) );
    if ( TocIndex.TYPES.contains( report.getElementTypeName() ) ) {
      // RD-11.1: what the engine fills it with as the report runs; shown so its fields can be placed
      for ( JsonNode d : n.get( "dataSources" ) ) {
        ( (ObjectNode) d ).put( "editable", false ).put( "readOnly", TocIndex.DATA );
      }
    }
    n.set( "expressions", expressions( report.getExpressions() ) );
    if ( Crosstabs.TYPE.equals( report.getElementTypeName() ) ) {
      // RD-9.1: what its groups and cells are made from, which the web changes; not yet what it is made of
      ObjectNode definition = Crosstabs.read( (SubReport) report );
      n.set( "crosstab", definition );
      if ( definition.has( "readOnly" ) ) {
        n.set( "readOnly", definition.get( "readOnly" ) );
      } else {
        n.remove( "readOnly" );
        // its headers and cells are styled on the web; the bands of a report around them aren't printed
        n.path( "children" ).forEach( c -> {
          if ( "crosstab".equals( c.path( "type" ).asText() ) ) {
            unlocked( c );
          } else {
            ( (ObjectNode) c ).put( "readOnly", "A crosstab doesn't print this band" );
          }
        } );
      }
    }
    if ( report instanceof SubReport ) {
      SubReport s = (SubReport) report;
      n.set( "inputMappings", mappings( s.getInputMappings() ) );
      n.set( "exportMappings", mappings( s.getExportMappings() ) );
    }
    return n;
  }

  private static void unlocked( JsonNode n ) {
    ( (ObjectNode) n ).remove( "readOnly" );
    n.path( "children" ).forEach( DocumentReader::unlocked );
  }

  private ObjectNode element( Element e, String id ) {
    ObjectNode n = F.objectNode();
    n.put( "id", id );
    n.put( "type", e.getElementTypeName() );
    // RD-0.6: shown read-only and kept as it is when the designer has no editor for it yet
    String readOnly = WebEditable.elementReason( e.getElementTypeName() );
    if ( readOnly != null ) {
      n.put( "readOnly", readOnly );
    }
    if ( e.getName() != null && !e.getName().isEmpty() ) {
      n.put( "name", e.getName() );
    }
    ObjectNode attrs = F.objectNode();
    for ( String ns : sorted( e.getAttributeNamespaces() ) ) {
      if ( com.crosswalkdata.studio.reporting.prd.QuickIds.NAMESPACE.equals( ns ) ) {
        continue; // CWBA-384: the server's marks; a copy of the element must not carry them
      }
      ObjectNode a = F.objectNode();
      for ( String name : sorted( e.getAttributeNames( ns ) ) ) {
        if ( INTERNAL.contains( name ) ) {
          continue;
        }
        if ( "name".equals( name ) && org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE.equals( ns ) ) {
          continue; // the element's name, given once as "name"
        }
        if ( e instanceof MasterReport && StyleSheets.ATTRIBUTES.contains( name )
          && org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE.equals( ns ) ) {
          continue; // RD-10.1: the stylesheet and its file, given once as "stylesheet"
        }
        Object v = e.getAttribute( ns, name );
        if ( v != null && !( v instanceof Element ) && !internal( v ) ) {
          a.set( name, value( v ) );
        } else if ( embeddedImage( e, ns, name, v ) ) {
          // RD-1.7: an image embedded in this report: its bytes stay in the report; the designer only needs to know
          // there is one (it can't be copied elsewhere as a reference)
          Object original = ( (org.pentaho.reporting.libraries.resourceloader.ResourceKey) v ).getFactoryParameters()
            .get( org.pentaho.reporting.engine.classic.core.modules.parser.base.ClassicEngineFactoryParameters.ORIGINAL_VALUE );
          a.set( name, F.objectNode().put( EMBEDDED, original == null ? "" : String.valueOf( original ) ) );
        }
      }
      if ( a.size() > 0 ) {
        attrs.set( ns, a );
      }
    }
    n.set( "attributes", attrs );
    n.set( "styles", styles( e.getStyle() ) );
    ObjectNode ax = F.objectNode();
    for ( String ns : sorted( e.getAttributeExpressionNamespaces() ) ) {
      ObjectNode a = F.objectNode();
      for ( String name : sorted( e.getAttributeExpressionNames( ns ) ) ) {
        Expression x = e.getAttributeExpression( ns, name );
        if ( x != null ) {
          a.set( name, expression( x ) );
        }
      }
      if ( a.size() > 0 ) {
        ax.set( ns, a );
      }
    }
    n.set( "attributeExpressions", ax );
    ObjectNode sx = F.objectNode();
    for ( Map.Entry<StyleKey, Expression> x : e.getStyleExpressions().entrySet() ) {
      if ( x.getValue() != null ) {
        sx.set( x.getKey().getName(), expression( x.getValue() ) );
      }
    }
    n.set( "styleExpressions", sx );
    if ( e instanceof RelationalGroup ) {
      ArrayNode fields = n.putArray( "fields" );
      for ( String f : ( (RelationalGroup) e ).getFieldsArray() ) {
        fields.add( f );
      }
    }
    if ( e instanceof Section ) {
      Section s = (Section) e;
      ArrayNode children = n.putArray( "children" );
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        Element c = s.getElement( i );
        String cid = id + "." + i;
        children.add( c instanceof SubReport ? report( (SubReport) c, cid ) : element( c, cid ) );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) e;
      if ( rl.getSubReportCount() > 0 ) {
        ArrayNode subs = n.putArray( "subreports" );
        for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
          subs.add( report( rl.getSubReport( i ), id + ".s" + i ) );
        }
      }
    }
    return n;
  }

  private ObjectNode styles( ElementStyleSheet style ) {
    ObjectNode s = F.objectNode();
    StyleKey[] keys = style.getDefinedPropertyNamesArray();
    for ( StyleKey k : keys ) {
      if ( k == null ) {
        continue;
      }
      Object v = style.getStyleProperty( k, null );
      if ( v != null ) {
        s.set( k.getName(), value( v ) );
      }
    }
    return s;
  }

  private ObjectNode expression( Expression x ) {
    ObjectNode n = F.objectNode();
    n.put( "class", x.getClass().getName() );
    if ( x.getName() != null ) {
      n.put( "name", x.getName() );
    }
    ObjectNode props = F.objectNode();
    try {
      BeanUtility b = new BeanUtility( x );
      for ( PropertyDescriptor p : b.getPropertyInfos() ) {
        String name = p.getName();
        if ( "name".equals( name ) || "class".equals( name ) || p.getReadMethod() == null || p.getWriteMethod() == null
          || ChartSources.secondName( x.getClass(), name ) ) {
          continue;
        }
        Object v = b.getProperty( name );
        if ( v != null ) {
          props.set( name, value( v ) );
        }
      }
    } catch ( Exception e ) {
      props.put( OPAQUE, x.getClass().getName() );
      opaque++;
    }
    n.set( "properties", props );
    return n;
  }

  private ArrayNode expressions( ExpressionCollection c ) {
    ArrayNode a = F.arrayNode();
    for ( int i = 0; i < c.size(); i++ ) {
      // RD-5.2: a report function's id is its place in the stored report, so a save knows which one an edit is
      ObjectNode x = F.objectNode().put( "id", "f" + i );
      x.setAll( expression( c.getExpression( i ) ) );
      a.add( x );
    }
    return a;
  }

  private ArrayNode dataSources( DataFactory df ) {
    ArrayNode a = F.arrayNode();
    if ( df == null ) {
      return a;
    }
    int i = 0;
    for ( DataFactory d : ReportData.sources( df ) ) {
      a.add( dataSource( d ).put( "id", "d" + i++ ) );
    }
    return a;
  }

  private ObjectNode dataSource( DataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "class", df.getClass().getName() );
    try {
      n.put( "label", DataFactoryRegistry.getInstance().getMetaData( df.getClass().getName() ).getDisplayName( locale ) );
    } catch ( Exception e ) {
      n.put( "label", df.getClass().getSimpleName() );
    }
    ArrayNode q = n.putArray( "queries" );
    for ( String name : df.getQueryNames() ) {
      q.add( name );
    }
    // RD-3.1: the queries of the types the web designer runs can be added, renamed and deleted (their text is
    // edited by RD-3.2 to RD-3.5); other types are kept as they are
    boolean editable = ReportData.editable( df.getClass().getName() );
    String readOnly = editable ? null : WebEditable.dataSourceReason( df.getClass().getName() );
    // RD-13.1: a PDI source of transformation files, changed by administrators only
    if ( KettleSources.handles( df ) ) {
      boolean files = KettleSources.filesOnly( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) df );
      editable = files && Boolean.TRUE.equals( ConnectionRules.admin.get() );
      readOnly = editable ? null : files ? KettleSources.ADMINS : KettleSources.READ_ONLY;
    }
    // RD-13.3: a sequence source of other kinds, or a CDA source that calls another server, is kept as it is
    if ( SequenceSources.handles( df ) && !ReportData.editable( df ) ) {
      editable = false;
      readOnly = SequenceSources.READ_ONLY;
    }
    // RD-13.4: a scriptable source, changed by administrators only while scripting is allowed
    if ( ScriptSources.handles( df ) ) {
      editable = ScriptSources.mayEdit();
      readOnly = editable ? null : ScriptSources.reason();
    }
    if ( CdaSources.handles( df ) && !ReportData.editable( df ) ) {
      editable = false;
      readOnly = CdaSources.REMOTE;
    }
    n.put( "editable", editable );
    n.put( "readOnly", readOnly );
    n.put( "restricted", DesignerMetadata.restriction( df.getClass().getName() ) != null );
    // RD-3.2: an SQL source's connection (no secrets), query texts and scripts (shown, read-only)
    // RD-3.5: a table source's tables (columns with types, rows)
    if ( TableSources.handles( df ) ) {
      n.set( "table", TableSources.read( (org.pentaho.reporting.engine.classic.core.TableDataFactory) df ) );
    }
    // RD-13.1: a PDI source's transformations, steps and values
    if ( KettleSources.handles( df ) ) {
      n.set( "pdi", KettleSources.read( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) df ) );
    }
    // RD-13.3: a sequence source's sequences, a CDA source's file and queries, an external source's note
    if ( SequenceSources.handles( df ) ) {
      n.set( "sequence", SequenceSources.read( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) df ) );
    }
    if ( CdaSources.handles( df ) ) {
      n.set( "cda", CdaSources.read( (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) df ) );
    }
    if ( ScriptSources.handles( df ) ) {
      n.set( "script", ScriptSources.read( (org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory) df ) );
    }
    if ( df instanceof org.pentaho.reporting.engine.classic.core.ExternalDataFactory ) {
      n.put( "external", true );
    }
    // RD-13.2: an XML source's file and XPath queries
    if ( XmlSources.handles( df ) ) {
      n.set( "xml", XmlSources.read( (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory) df ) );
    }
    // RD-3.4: an MDX source's catalog, mode, MDX and scripts
    if ( MdxSources.handles( df ) ) {
      n.set( "mdx", MdxSources.read( df ) );
    }
    // RD-3.3: a Metadata source's domain, MQL and its query builder form
    if ( MqlSources.handles( df ) ) {
      n.set( "mql", MqlSources.read( (org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory) df ) );
    }
    if ( SqlSources.handles( df ) ) {
      n.set( "sql", SqlSources.read( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory) df ) );
    }
    return n;
  }

  /** RD-4.2: the parameter list as the document gives it (what the parameter preview applies an edited list against). */
  static ArrayNode parameterList( ReportParameterDefinition def ) {
    return new DocumentReader( Locale.ROOT ).parameters( def );
  }

  private ArrayNode parameters( ReportParameterDefinition def ) {
    ArrayNode a = F.arrayNode();
    if ( def == null ) {
      return a;
    }
    for ( ParameterDefinitionEntry p : def.getParameterDefinitions() ) {
      ObjectNode n = F.objectNode();
      n.put( "name", p.getName() );
      n.put( "class", p.getClass().getName() );
      n.put( "valueType", p.getValueType() == null ? null : p.getValueType().getName() );
      n.put( "mandatory", p.isMandatory() );
      if ( p instanceof AbstractParameter && ( (AbstractParameter) p ).getDefaultValue() != null ) {
        n.set( "defaultValue", defaultValue( ( (AbstractParameter) p ).getDefaultValue() ) );
      }
      if ( p instanceof DefaultListParameter ) {
        DefaultListParameter l = (DefaultListParameter) p;
        n.put( "query", l.getQueryName() );
        n.put( "keyColumn", l.getKeyColumn() );
        n.put( "textColumn", l.getTextColumn() );
        n.put( "multiSelect", l.isAllowMultiSelection() );
        n.put( "strict", l.isStrictValueCheck() );
      }
      ObjectNode attrs = F.objectNode();
      for ( String ns : sorted( p.getParameterAttributeNamespaces() ) ) {
        ObjectNode an = F.objectNode();
        for ( String name : sorted( p.getParameterAttributeNames( ns ) ) ) {
          an.put( name, p.getParameterAttribute( ns, name, null ) );
        }
        attrs.set( ns, an );
      }
      n.set( "attributes", attrs );
      a.add( n );
    }
    return a;
  }

  /** Several default values as a list: the engine's one text for an array (its CSV) would look like a single value in the editor. */
  private com.fasterxml.jackson.databind.JsonNode defaultValue( Object v ) {
    if ( !( v instanceof Object[] ) ) {
      return value( v );
    }
    ObjectNode n = F.objectNode();
    ArrayNode a = n.putArray( "$array" );
    for ( Object o : (Object[]) v ) {
      a.add( o == null ? F.nullNode() : value( o ) );
    }
    return n;
  }

  private static ArrayNode mappings( ParameterMapping[] ms ) {
    ArrayNode a = F.arrayNode();
    if ( ms != null ) {
      for ( ParameterMapping m : ms ) {
        a.add( F.objectNode().put( "name", m.getName() ).put( "alias", m.getAlias() ) );
      }
    }
    return a;
  }

  private static ArrayNode bundle( DocumentBundle b ) {
    ArrayNode a = F.arrayNode();
    if ( b == null ) {
      return a;
    }
    for ( String e : sorted( b.getMetaData().getManifestEntryNames() ) ) {
      a.add( F.objectNode().put( "path", e ).put( "mimeType", b.getMetaData().getEntryMimeType( e ) ) );
    }
    return a;
  }

  /** Marks an image embedded in the report: {"$embedded": "<its original file name>"}. */
  static final String EMBEDDED = "$embedded";

  /** An attribute the server fetches, holding the bytes of an image embedded in the report (a key over bytes). */
  private static boolean embeddedImage( Element e, String ns, String name, Object v ) {
    if ( !( v instanceof org.pentaho.reporting.libraries.resourceloader.ResourceKey )
      || ( (org.pentaho.reporting.libraries.resourceloader.ResourceKey) v ).getIdentifier() instanceof String ) {
      return false;
    }
    return ImageValues.fetched( e.getMetaData(), ns, name );
  }

  /**
   * The engine's own bookkeeping: the bundle the report came from, and keys of the bytes or bundle it was read from
   * (their identifiers are in-memory objects, not references anyone wrote).
   */
  private static boolean internal( Object v ) {
    if ( v instanceof DocumentBundle ) {
      return true;
    }
    return v instanceof org.pentaho.reporting.libraries.resourceloader.ResourceKey
      && !( ( (org.pentaho.reporting.libraries.resourceloader.ResourceKey) v ).getIdentifier() instanceof String );
  }

  /**
   * A value as the bundle writer would store it: a string from the engine's converters; otherwise a structured value:
   * {"$expression": …}, {"$array": […], "of": class}, {"$map": {…}}, {"$page": {…}} or {"$bean": class, "properties":
   * {…}}. Only a value none of these fit is {"$opaque": class}.
   */
  private com.fasterxml.jackson.databind.JsonNode value( Object v ) {
    if ( v instanceof String ) {
      return F.textNode( (String) v );
    }
    try {
      String s = ConverterRegistry.toAttributeValue( v );
      if ( s != null ) {
        return F.textNode( s );
      }
    } catch ( Exception ignored ) {
      // not a simple value
    }
    if ( v instanceof Expression ) {
      return F.objectNode().set( "$expression", expression( (Expression) v ) );
    }
    if ( v instanceof org.pentaho.reporting.libraries.resourceloader.ResourceKey ) {
      // a reference (a stylesheet, an image): shown as written, never loaded (see DocumentIO)
      org.pentaho.reporting.libraries.resourceloader.ResourceKey k = (org.pentaho.reporting.libraries.resourceloader.ResourceKey) v;
      return F.objectNode().put( "$resource", String.valueOf( k.getIdentifier() ) );
    }
    if ( v.getClass().isArray() && !v.getClass().getComponentType().isPrimitive() ) {
      ObjectNode n = F.objectNode();
      ArrayNode a = n.putArray( "$array" );
      for ( Object o : (Object[]) v ) {
        a.add( o == null ? F.nullNode() : value( o ) );
      }
      n.put( "of", v.getClass().getComponentType().getName() );
      return n;
    }
    if ( v instanceof Map ) {
      ObjectNode m = F.objectNode();
      for ( Map.Entry<?, ?> e : ( (Map<?, ?>) v ).entrySet() ) {
        if ( e.getKey() != null && e.getValue() != null ) {
          m.set( String.valueOf( e.getKey() ), value( e.getValue() ) );
        }
      }
      return F.objectNode().put( "class", v.getClass().getName() ).set( "$map", m );
    }
    if ( v instanceof org.pentaho.reporting.engine.classic.core.PageDefinition ) {
      return F.objectNode().set( "$page", page( (org.pentaho.reporting.engine.classic.core.PageDefinition) v ) );
    }
    ObjectNode bean = bean( v );
    if ( bean != null ) {
      return bean;
    }
    opaque++;
    return F.objectNode().put( OPAQUE, v.getClass().getName() );
  }

  /** Page setup (RD-2.6): paper size, imageable area and orientation per physical page, in points. */
  private static ObjectNode page( org.pentaho.reporting.engine.classic.core.PageDefinition pd ) {
    ObjectNode n = F.objectNode();
    n.put( "class", pd.getClass().getName() );
    ArrayNode pages = n.putArray( "pages" );
    for ( int i = 0; i < pd.getPageCount(); i++ ) {
      java.awt.print.PageFormat f = pd.getPageFormat( i );
      pages.add( F.objectNode()
        .put( "width", f.getPaper().getWidth() ).put( "height", f.getPaper().getHeight() )
        .put( "imageableX", f.getPaper().getImageableX() ).put( "imageableY", f.getPaper().getImageableY() )
        .put( "imageableWidth", f.getPaper().getImageableWidth() ).put( "imageableHeight", f.getPaper().getImageableHeight() )
        .put( "orientation", f.getOrientation() == java.awt.print.PageFormat.PORTRAIT ? "portrait"
          : f.getOrientation() == java.awt.print.PageFormat.LANDSCAPE ? "landscape" : "reverse-landscape" ) );
    }
    return n;
  }

  /** A bean-like value as its class and readable-and-writable properties; null when it has none. */
  private ObjectNode bean( Object v ) {
    try {
      BeanUtility b = new BeanUtility( v );
      ObjectNode props = F.objectNode();
      int writable = 0;
      for ( PropertyDescriptor p : b.getPropertyInfos() ) {
        if ( p.getReadMethod() == null || p.getWriteMethod() == null || "class".equals( p.getName() ) ) {
          continue;
        }
        writable++;
        Object pv = b.getProperty( p.getName() );
        if ( pv != null && pv != v ) {
          props.set( p.getName(), value( pv ) );
        }
      }
      if ( writable == 0 ) {
        return null;
      }
      return F.objectNode().put( "$bean", v.getClass().getName() ).set( "properties", props );
    } catch ( Exception e ) {
      return null;
    }
  }

  private static String[] sorted( String[] a ) {
    if ( a == null ) {
      return new String[ 0 ];
    }
    String[] c = a.clone();
    Arrays.sort( c );
    return c;
  }
}
