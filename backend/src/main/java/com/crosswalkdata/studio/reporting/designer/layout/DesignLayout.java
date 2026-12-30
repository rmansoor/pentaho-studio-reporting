/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.layout;

import com.crosswalkdata.studio.reporting.designer.layout.DesignerOutputProcessor;
import com.crosswalkdata.studio.reporting.designer.layout.DesignerOutputProcessorMetaData;
import com.crosswalkdata.studio.reporting.designer.layout.DesignerRenderComponentFactory;
import com.crosswalkdata.studio.reporting.designer.layout.DesignerReportProcessor;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderNode;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.util.InstanceID;
import org.pentaho.reporting.engine.classic.core.util.geom.StrictGeomUtility;

import java.util.HashMap;
import java.util.Map;

/**
 * Where Report Designer's design view would draw each band and element (RD-1.1, CWBA-230): the report is laid out
 * by the engine in design mode (no data is queried) and each box is read back, keyed by the designer document's
 * element ids (the same tree positions as {@code DocumentReader}). Root-level bands give their height; elements give
 * x, y, width and height in points relative to their root-level band. A band the layout doesn't box (an empty band)
 * gives its style's minimum height instead, as Report Designer draws it, marked {@code fromStyle}.
 */
public final class DesignLayout {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private final Map<InstanceID, String> ids = new HashMap<>();
  /** The designer's ids for elements of an edited document (new and moved ones); tree positions otherwise. */
  private Map<Element, String> clientIds = java.util.Map.of();
  private final Map<InstanceID, Element> elements = new HashMap<>();
  private final Map<String, double[]> boxes = new HashMap<>();

  private DesignLayout() {
  }

  /** Lays the report out as Report Designer's design view does. */
  public static LogicalPageBox page( MasterReport report ) throws Exception {
    DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( report.getConfiguration() );
    DesignerRenderComponentFactory factory = new DesignerRenderComponentFactory( md );
    DesignerOutputProcessor out = new DesignerOutputProcessor( md );
    new DesignerReportProcessor( report, out, factory ).processReport();
    return out.getLogicalPage();
  }

  /**
   * {"bands": {id: {y, height, fromStyle?}}, "elements": {id: {band, x, y, width, height}}, "ruled"?: {id: {style:
   * {value, rule}}}, "ms"}.
   */
  public static ObjectNode layout( MasterReport report ) throws Exception {
    return layout( report, null );
  }

  /** As {@link #layout(MasterReport)}, answering in the given ids where an element has one (an edited document). */
  public static ObjectNode layout( MasterReport report, Map<Element, String> clientIds ) throws Exception {
    return layout( report, clientIds, null, null );
  }

  /**
   * RD-6.1: the layout of one sub-report ({@code focus} its document id, {@code sub} the sub-report and
   * {@code asReport} it wrapped as a report of its own with its instance ids kept), answering in its ids.
   */
  public static ObjectNode layoutOf( MasterReport asReport, Element sub, String focus, Map<Element, String> clientIds ) throws Exception {
    return layout( asReport, clientIds, sub, focus );
  }

  private static ObjectNode layout( MasterReport report, Map<Element, String> clientIds, Element root, String rootId ) throws Exception {
    long t = System.nanoTime();
    DesignLayout l = new DesignLayout();
    if ( clientIds != null ) {
      l.clientIds = clientIds;
    }
    // a sub-report's elements are indexed from the sub-report itself; the copies laid out share their instance ids
    l.index( root != null ? root : report, root != null ? rootId : "r" );
    LogicalPageBox page = page( report );
    l.walk( page );
    l.walk( page.getHeaderArea() );
    l.walk( page.getFooterArea() );
    l.walk( page.getRepeatFooterArea() );
    l.walk( page.getWatermarkArea() );
    ObjectNode out = F.objectNode();
    ObjectNode bands = out.putObject( "bands" );
    ObjectNode els = out.putObject( "elements" );
    for ( Map.Entry<InstanceID, Element> en : l.elements.entrySet() ) {
      Element e = en.getValue();
      String id = l.ids.get( en.getKey() );
      double[] box = l.boxes.get( id );
      if ( e instanceof RootLevelBand && !( e instanceof SubReport ) ) {
        ObjectNode b = bands.putObject( id );
        if ( box != null ) {
          b.put( "y", box[ 1 ] );
          b.put( "height", box[ 3 ] );
        } else {
          Object h = e.getStyle().getStyleProperty( ElementStyleKeys.MIN_HEIGHT, null );
          b.put( "height", h instanceof Number && ( (Number) h ).doubleValue() > 0 ? ( (Number) h ).doubleValue() : 0 );
          b.put( "fromStyle", true );
        }
        continue;
      }
      if ( box == null ) {
        continue;
      }
      Element band = rootBand( e );
      double[] bandBox = band == null ? null : l.boxes.get( l.ids.get( band.getObjectID() ) );
      ObjectNode n = els.putObject( id );
      if ( band != null ) {
        n.put( "band", l.ids.get( band.getObjectID() ) );
      }
      n.put( "x", box[ 0 ] - ( bandBox == null ? 0 : bandBox[ 0 ] ) );
      n.put( "y", box[ 1 ] - ( bandBox == null ? 0 : bandBox[ 1 ] ) );
      n.put( "width", box[ 2 ] );
      n.put( "height", box[ 3 ] );
    }
    // RD-10.1: the styles elements get from the stylesheet's rules (the canvas and the property sheet show them)
    java.util.Map<Element, String> named = new java.util.IdentityHashMap<>();
    l.elements.forEach( ( iid, e ) -> named.put( e, l.ids.get( iid ) ) );
    ObjectNode ruled = com.crosswalkdata.studio.reporting.designer.StyleSheets.ruled( report, named );
    if ( ruled.size() > 0 ) {
      out.set( "ruled", ruled );
    }
    out.put( "ms", ( System.nanoTime() - t ) / 1_000_000.0 );
    return out;
  }

  private static Element rootBand( Element e ) {
    for ( Section s = e.getParentSection(); s != null; s = s.getParentSection() ) {
      if ( s instanceof RootLevelBand ) {
        return s;
      }
    }
    return null;
  }

  /** The same ids as the designer document: r, then .i per child, .sJ per banded sub-report. */
  private void index( Element e, String position ) {
    String id = clientIds.getOrDefault( e, position );
    ids.put( e.getObjectID(), id );
    elements.put( e.getObjectID(), e );
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        index( s.getElement( i ), position + "." + i );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) e;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        index( rl.getSubReport( i ), position + ".s" + i );
      }
    }
  }

  private void walk( RenderNode n ) {
    if ( !( n instanceof RenderBox ) ) {
      return;
    }
    RenderBox b = (RenderBox) n;
    String id = ids.get( b.getNodeLayoutProperties().getInstanceId() );
    if ( id != null && !boxes.containsKey( id ) ) {
      boxes.put( id, new double[] { StrictGeomUtility.toExternalValue( b.getX() ), StrictGeomUtility.toExternalValue( b.getY() ),
        StrictGeomUtility.toExternalValue( b.getWidth() ), StrictGeomUtility.toExternalValue( b.getHeight() ) } );
    }
    for ( RenderNode c = b.getFirstChild(); c != null; c = c.getNext() ) {
      walk( c );
    }
  }
}
