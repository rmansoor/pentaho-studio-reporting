/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.ReportDefinition;
import org.pentaho.reporting.engine.classic.core.function.ProcessingContext;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.output.LogicalPageKey;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessor;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessorMetaData;

/**
 * Receives the one logical page of a design-mode layout and keeps it. It asks for an aligned copy of the page, so the
 * box it keeps holds the header, footer and watermark areas next to the content.
 */
public class DesignerOutputProcessor implements OutputProcessor {
  private final DesignerOutputProcessorMetaData metaData;
  private LogicalPageBox logicalPage;
  private int pageCursor;
  private boolean finished;

  public DesignerOutputProcessor( final DesignerOutputProcessorMetaData metaData ) {
    if ( metaData == null ) {
      throw new NullPointerException( "metaData" );
    }
    this.metaData = metaData;
  }

  /** The laid-out page, or null while the report hasn't been processed. */
  public LogicalPageBox getLogicalPage() {
    return logicalPage;
  }

  @Override
  public void processingStarted( final ReportDefinition report, final ProcessingContext processingContext ) {
    // nothing to prepare: the page arrives once, at the end of the report
  }

  @Override
  public OutputProcessorMetaData getMetaData() {
    return metaData;
  }

  @Override
  public void processContent( final LogicalPageBox pageBox ) {
    this.logicalPage = pageBox;
  }

  @Override
  public void processRecomputedContent( final LogicalPageBox pageBox ) {
    // the design layout never recomputes a page
  }

  @Override
  public void processingFinished() {
    finished = true;
  }

  @Override
  public int getPageCursor() {
    return pageCursor;
  }

  @Override
  public void setPageCursor( final int pageCursor ) {
    this.pageCursor = pageCursor;
  }

  @Override
  public int getLogicalPageCount() {
    return logicalPage == null ? 0 : 1;
  }

  @Override
  public LogicalPageKey getLogicalPage( final int page ) {
    if ( page != 0 || logicalPage == null ) {
      throw new IndexOutOfBoundsException( "page " + page + " of " + getLogicalPageCount() );
    }
    return new LogicalPageKey( 0, 1, 1 );
  }

  @Override
  public boolean isPaginationFinished() {
    return finished;
  }

  @Override
  public boolean isNeedAlignedPage() {
    return true;
  }

  @Override
  public int getPhysicalPageCount() {
    return getLogicalPageCount();
  }
}
