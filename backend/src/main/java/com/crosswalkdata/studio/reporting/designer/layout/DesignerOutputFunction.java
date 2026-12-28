/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.ReportProcessingException;
import org.pentaho.reporting.engine.classic.core.event.ReportEvent;
import org.pentaho.reporting.engine.classic.core.layout.Renderer;
import org.pentaho.reporting.engine.classic.core.layout.output.DefaultOutputFunction;
import org.pentaho.reporting.engine.classic.core.layout.output.LayouterLevel;
import org.pentaho.reporting.engine.classic.core.states.ReportState;

/**
 * Sends each root-level band to the renderer once, in report order. Nothing repeats: repeating group headers and
 * repeating footers are not printed again, the details header isn't refreshed, and the page footer always counts as
 * printable. A banded sub-report processed in its own flow gets its page header laid out at its start and its page
 * footer at its end, in the normal flow.
 */
class DesignerOutputFunction extends DefaultOutputFunction {

  @Override
  protected boolean isDesignTime() {
    return true;
  }

  @Override
  protected boolean isGroupSectionPrintableInternal( final Band b, final boolean testSticky, final boolean testRepeat ) {
    // a repeat: the design layout prints each band once
    if ( testRepeat ) {
      return false;
    }
    return super.isGroupSectionPrintableInternal( b, testSticky, testRepeat );
  }

  @Override
  protected boolean updateRepeatingFooters( final ReportEvent event, final LayouterLevel[] levels ) {
    return false;
  }

  @Override
  protected boolean isPageFooterPrintable( final Band b, final boolean testSticky ) {
    return true;
  }

  @Override
  protected void printPerformanceStats() {
    // no statistics for a design layout
  }

  @Override
  protected void printDesigntimeHeader( final ReportEvent event ) throws ReportProcessingException {
    if ( isBandedSubReportFlow( event ) ) {
      printInNormalFlow( event.getReport().getPageHeader() );
    }
  }

  @Override
  protected void printDesigntimeFooter( final ReportEvent event ) throws ReportProcessingException {
    if ( isBandedSubReportFlow( event ) ) {
      printInNormalFlow( event.getReport().getPageFooter() );
    }
  }

  /** A sub-report processed in a flow of its own (banded), not inline and not the master report. */
  private static boolean isBandedSubReportFlow( final ReportEvent event ) {
    final ReportState state = event.getState();
    return state.isSubReportEvent() && !state.isInlineProcess();
  }

  private void printInNormalFlow( final Band band ) throws ReportProcessingException {
    if ( band == null ) {
      return;
    }
    final Renderer renderer = getRenderer();
    renderer.startSection( Renderer.SectionType.NORMALFLOW );
    print( getRuntime(), band );
    addSubReportMarkers( renderer.endSection() );
  }
}
