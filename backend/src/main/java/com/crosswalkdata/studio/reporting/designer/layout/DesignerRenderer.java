/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.layout.AbstractRenderer;
import org.pentaho.reporting.engine.classic.core.layout.RenderComponentFactory;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.output.ContentProcessingException;
import org.pentaho.reporting.engine.classic.core.layout.output.LayoutPagebreakHandler;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessor;
import org.pentaho.reporting.engine.classic.core.layout.process.FillFlowPagesStep;

/**
 * Lays the report out as one page, once: nothing is laid out while the report is being processed; when the page box
 * is closed at the end of the report it is validated, laid out and handed to the output processor. A design layout
 * never restarts a page, so no rollback information is kept.
 */
class DesignerRenderer extends AbstractRenderer {
  private final RenderComponentFactory componentFactory;
  private final FillFlowPagesStep alignStep = new FillFlowPagesStep();
  private int pageCount;

  DesignerRenderer( final OutputProcessor outputProcessor, final RenderComponentFactory componentFactory ) {
    super( outputProcessor );
    if ( componentFactory == null ) {
      throw new NullPointerException( "componentFactory" );
    }
    this.componentFactory = componentFactory;
    initialize();
  }

  @Override
  protected RenderComponentFactory createComponentFactory() {
    return componentFactory;
  }

  /** True once the page box exists and has been closed. */
  private boolean isPageClosed() {
    final LogicalPageBox pageBox = getPageBox();
    return pageBox != null && !pageBox.isOpen();
  }

  @Override
  protected boolean isPageFinished() {
    return isPageClosed();
  }

  @Override
  public LayoutResult validatePages() throws ContentProcessingException {
    if ( !isPageClosed() ) {
      return LayoutResult.LAYOUT_UNVALIDATABLE;
    }
    return super.validatePages();
  }

  @Override
  public boolean processPage( final LayoutPagebreakHandler handler, final Object commitMarker,
                              final boolean performOutput ) throws ContentProcessingException {
    if ( !isPageClosed() ) {
      return false;
    }
    return super.processPage( handler, commitMarker, performOutput );
  }

  @Override
  public void processIncrementalUpdate( final boolean performOutput ) {
    // no intermediate layout
  }

  @Override
  protected boolean performPagination( final LayoutPagebreakHandler handler, final boolean performOutput )
    throws ContentProcessingException {
    final LogicalPageBox pageBox = getPageBox();
    if ( !performOutput || pageBox == null || pageBox.isOpen() ) {
      return false;
    }
    pageBox.setPageOffset( 0 );
    pageBox.setPageEnd( pageBox.getHeight() );
    final long pageEnd = pageBox.computePageEnd();
    pageBox.setPageEnd( pageEnd );

    final OutputProcessor outputProcessor = getOutputProcessor();
    if ( outputProcessor.isNeedAlignedPage() ) {
      outputProcessor.processContent( alignStep.compute( pageBox, 0, pageEnd ) );
    } else {
      outputProcessor.processContent( pageBox );
    }
    outputProcessor.processingFinished();
    pageCount = 1;
    setPagebreaks( 1 );
    return false;
  }

  @Override
  public int getPageCount() {
    return pageCount;
  }

  @Override
  public void createRollbackInformation() {
    // a design layout never restarts a page
  }

  @Override
  public void applyRollbackInformation() {
    // a design layout never restarts a page
  }

  @Override
  public void rollback() {
    // a design layout never restarts a page
  }
}
