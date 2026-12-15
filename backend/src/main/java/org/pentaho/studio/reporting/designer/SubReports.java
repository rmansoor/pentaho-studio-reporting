/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.PageFooter;
import org.pentaho.reporting.engine.classic.core.PageHeader;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.ReportFooter;
import org.pentaho.reporting.engine.classic.core.ReportHeader;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.Watermark;
import org.pentaho.reporting.engine.classic.core.function.ExpressionCollection;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.util.Map;

/**
 * RD-6.1 (CWBA-257): a sub-report opened in its own tab. Finds it by its document id (as {@link DocumentReader} gives
 * ids: {@code r}, then {@code .i} per child and {@code .sJ} per banded sub-report, or the designer's ids for an edited
 * document), and wraps it as a report of its own for the design layout and the field list: its bands copied with
 * their instance ids kept (so a layout answers in the sub-report's ids), the parent's page setup, resources and
 * bundle, its own data source or else the nearest enclosing report's, its functions, and the parameters it imports.
 */
public final class SubReports {
  private SubReports() {
  }

  /** The sub-report with that id, or null. */
  public static SubReport find( MasterReport report, String id, Map<Element, String> clientIds ) {
    Element[] found = new Element[ 1 ];
    walk( report, "r", id, clientIds == null ? Map.of() : clientIds, found );
    return found[ 0 ] instanceof SubReport ? (SubReport) found[ 0 ] : null;
  }

  private static void walk( Element e, String position, String id, Map<Element, String> clientIds, Element[] found ) {
    if ( found[ 0 ] != null ) {
      return;
    }
    if ( id.equals( clientIds.getOrDefault( e, position ) ) ) {
      found[ 0 ] = e;
      return;
    }
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        walk( s.getElement( i ), position + "." + i, id, clientIds, found );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) e;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        walk( rl.getSubReport( i ), position + ".s" + i, id, clientIds, found );
      }
    }
  }

  /** The sub-report as a report of its own, for laying it out and listing its fields; {@code parent} is unchanged. */
  public static MasterReport asReport( SubReport sub, MasterReport parent ) {
    MasterReport m = new MasterReport();
    m.setPageDefinition( parent.getPageDefinition() );
    m.setResourceManager( parent.getResourceManager() );
    m.setBundle( parent.getBundle() );
    m.setContentBase( parent.getContentBase() );
    DataFactory df = dataFactoryOf( sub );
    if ( df != null ) {
      m.setDataFactory( df.derive() );
    }
    m.setQuery( sub.getQuery() );
    m.setQueryLimit( sub.getQueryLimit() );
    m.setQueryTimeout( sub.getQueryTimeout() );
    m.setPageHeader( (PageHeader) sub.getPageHeader().derive( true ) );
    m.setPageFooter( (PageFooter) sub.getPageFooter().derive( true ) );
    m.setReportHeader( (ReportHeader) sub.getReportHeader().derive( true ) );
    m.setReportFooter( (ReportFooter) sub.getReportFooter().derive( true ) );
    m.setWatermark( (Watermark) sub.getWatermark().derive( true ) );
    m.setRootGroup( (Group) sub.getRootGroup().derive( true ) );
    m.setExpressions( (ExpressionCollection) sub.getExpressions().clone() );
    // what it imports from its parent are fields like parameters (RD-6.2 edits them)
    DefaultParameterDefinition params = new DefaultParameterDefinition();
    for ( ParameterMapping p : sub.getInputMappings() ) {
      if ( p.getAlias() != null && !"*".equals( p.getAlias() ) ) {
        params.addParameterDefinition( new PlainParameter( p.getAlias(), Object.class ) );
      }
    }
    m.setParameterDefinition( params );
    return m;
  }

  /** Its own data source, or the nearest enclosing report's (as the engine runs a sub-report without one). */
  static DataFactory dataFactoryOf( SubReport sub ) {
    if ( sub.getDataFactory() != null ) {
      return sub.getDataFactory();
    }
    for ( Section s = sub.getParentSection(); s != null; s = s.getParentSection() ) {
      if ( s instanceof AbstractReportDefinition && ( (AbstractReportDefinition) s ).getDataFactory() != null ) {
        return ( (AbstractReportDefinition) s ).getDataFactory();
      }
    }
    return null;
  }
}
