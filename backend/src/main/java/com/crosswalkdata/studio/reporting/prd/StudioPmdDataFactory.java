/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.query.model.Order;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.Selection;
import org.pentaho.metadata.query.model.util.QueryXmlHelper;
import org.pentaho.metadata.util.XmiParser;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.pms.core.exception.PentahoMetadataException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The report's Metadata data source, reading its queries back with every aggregation they ask for (CWBA-714).
 * <p>
 * Studio builds its queries in memory, where any aggregation goes, and the browser runs them that way. The engine gets
 * them as MQL, and pentaho-metadata's reader keeps an aggregation only when the model lists it for the field: a
 * distinct count of a field that lists none came back as the bare field, so a PDF showed "India" where the browser
 * showed 12. Here the reader keeps what the query says, so exports match the browser.
 * <p>
 * A .prpt can't name this class (Report Designer and Pentaho's viewer only know the stock one), so {@link #forBundle}
 * swaps in the stock data source, and {@link #withAggregations} lists the aggregations in the XMI the copy embeds.
 */
public class StudioPmdDataFactory extends PmdDataFactory {
  private static final long serialVersionUID = 1L;

  /** The engine looks a data source's description up by class name; this one is described as the stock one. */
  @Override
  public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
    return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance()
      .getMetaData( PmdDataFactory.class.getName() );
  }

  @Override
  protected Query parseQuery( final String query ) throws ReportDataFactoryException {
    try {
      return new KeepingXmlHelper().fromXML( getDomainRepository(), query );
    } catch ( ReportDataFactoryException e ) {
      throw e;
    } catch ( Exception e ) {
      throw new ReportDataFactoryException( "Failed to parse query", e );
    }
  }

  /** pentaho-metadata's MQL reader, keeping a selection's or sort's aggregation even when the model doesn't list it. */
  static class KeepingXmlHelper extends QueryXmlHelper {
    @Override
    protected void addSelectionFromXmlNode( Query query, Element selectionElement ) {
      int before = query.getSelections().size();
      super.addSelectionFromXmlNode( query, selectionElement );
      AggregationType wanted = aggregation( text( selectionElement, "aggregation" ) );
      if ( wanted != null && query.getSelections().size() == before + 1 ) {
        Selection s = query.getSelections().get( before );
        if ( s.getAggregationType() == null && !listed( s.getLogicalColumn(), wanted ) ) {
          query.getSelections().set( before, new Selection( s.getCategory(), s.getLogicalColumn(), wanted ) );
        }
      }
    }

    @Override
    protected void addOrderBy( Query query, Category category, String columnId, String aggregation, Order.Type orderType )
      throws PentahoMetadataException {
      int before = query.getOrders().size();
      super.addOrderBy( query, category, columnId, aggregation, orderType );
      AggregationType wanted = aggregation( aggregation );
      if ( wanted != null && query.getOrders().size() == before + 1 ) {
        Order o = query.getOrders().get( before );
        Selection s = o.getSelection();
        if ( s.getAggregationType() == null && !listed( s.getLogicalColumn(), wanted ) ) {
          query.getOrders().set( before, new Order( new Selection( s.getCategory(), s.getLogicalColumn(), wanted ), o.getType() ) );
        }
      }
    }
  }

  /**
   * The report ready to be written as a .prpt: a Studio data source replaced by the stock one, with the same
   * connection, domain, XMI file and queries.
   */
  static void forBundle( MasterReport report ) {
    DataFactory df = report.getDataFactory();
    if ( !( df instanceof StudioPmdDataFactory ) ) {
      return;
    }
    StudioPmdDataFactory from = (StudioPmdDataFactory) df;
    PmdDataFactory to = new PmdDataFactory();
    to.setConnectionProvider( from.getConnectionProvider() );
    to.setDomainId( from.getDomainId() );
    to.setXmiFile( from.getXmiFile() );
    to.setUserField( from.getUserField() );
    to.setPasswordField( from.getPasswordField() );
    to.setGlobalScriptLanguage( from.getGlobalScriptLanguage() );
    to.setGlobalScript( from.getGlobalScript() );
    for ( String name : from.getQueryNames() ) {
      to.setQuery( name, from.getQuery( name ), from.getScriptingLanguage( name ), from.getScript( name ) );
    }
    report.setDataFactory( to );
  }

  /** Each aggregation the report's queries ask for, as {category, column, aggregation}, in query order. */
  static List<String[]> aggregations( PmdDataFactory df ) throws Exception {
    Set<List<String>> out = new LinkedHashSet<>();
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    f.setExpandEntityReferences( false );
    for ( String name : df.getQueryNames() ) {
      Element mql = f.newDocumentBuilder().parse( new ByteArrayInputStream( df.getQuery( name ).getBytes( StandardCharsets.UTF_8 ) ) )
        .getDocumentElement();
      for ( String tag : new String[] { "selection", "order" } ) {
        NodeList items = mql.getElementsByTagName( tag );
        for ( int i = 0; i < items.getLength(); i++ ) {
          Element e = (Element) items.item( i );
          AggregationType a = aggregation( text( e, "aggregation" ) );
          String view = text( e, "view" );
          String column = text( e, "column" );
          if ( a != null && column != null ) {
            out.add( List.of( view == null ? "" : view, column, a.name() ) );
          }
        }
      }
    }
    List<String[]> list = new ArrayList<>();
    out.forEach( l -> list.add( l.toArray( new String[ 0 ] ) ) );
    return list;
  }

  /**
   * The XMI with the model's fields also listing the aggregations the report uses, so the copy's stock data source
   * keeps them. The fields only gain entries; null when nothing needed adding (keep the XMI as it was).
   */
  static String withAggregations( String xmi, String modelId, List<String[]> used ) throws Exception {
    Domain domain = new XmiParser().parseXmi( new ByteArrayInputStream( xmi.getBytes( StandardCharsets.UTF_8 ) ) );
    LogicalModel model = domain.findLogicalModel( modelId );
    if ( model == null ) {
      return null;
    }
    boolean changed = false;
    for ( String[] u : used ) {
      Category category = u[ 0 ].isEmpty() ? null : model.findCategory( u[ 0 ] );
      LogicalColumn column = category != null ? category.findLogicalColumn( u[ 1 ] ) : model.findLogicalColumnInCategories( u[ 1 ] );
      AggregationType a = AggregationType.valueOf( u[ 2 ] );
      if ( column == null || listed( column, a ) ) {
        continue;
      }
      List<AggregationType> list = column.getAggregationList() == null ? new ArrayList<>() : new ArrayList<>( column.getAggregationList() );
      list.add( a );
      column.setAggregationList( list );
      changed = true;
    }
    return changed ? new XmiParser().generateXmi( domain ) : null;
  }

  /**
   * Whether the stock reader keeps this aggregation for the field: its default (none when it has no default) or one it
   * lists. "None" of a field that adds up by default is not kept: the stock reader would sum it.
   */
  static boolean listed( LogicalColumn column, AggregationType a ) {
    AggregationType own = column.getAggregationType() == null ? AggregationType.NONE : column.getAggregationType();
    return a == own || column.getAggregationList() != null && column.getAggregationList().contains( a );
  }

  private static String text( Element e, String name ) {
    NodeList n = e.getElementsByTagName( name );
    return n.getLength() == 0 ? null : n.item( 0 ).getTextContent();
  }

  private static AggregationType aggregation( String name ) {
    if ( name == null || name.trim().isEmpty() ) {
      return null;
    }
    try {
      return AggregationType.valueOf( name.trim().toUpperCase() );
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }
}
