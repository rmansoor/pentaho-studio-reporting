/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportProcessingException;
import org.pentaho.reporting.engine.classic.core.function.OutputFunction;
import org.pentaho.reporting.engine.classic.core.layout.output.AbstractReportProcessor;

/**
 * Runs a report through the engine in design mode: no query runs, each root-level band is laid out once and the
 * single page goes to the {@link DesignerOutputProcessor}. Engine errors reach the caller as the engine throws them.
 */
public class DesignerReportProcessor extends AbstractReportProcessor {
  private final DesignerRenderComponentFactory componentFactory;

  public DesignerReportProcessor( final MasterReport report, final DesignerOutputProcessor outputProcessor,
                                  final DesignerRenderComponentFactory componentFactory )
    throws ReportProcessingException {
    super( report, outputProcessor );
    if ( componentFactory == null ) {
      throw new NullPointerException( "componentFactory" );
    }
    this.componentFactory = componentFactory;
  }

  @Override
  protected OutputFunction createLayoutManager() {
    final DesignerOutputFunction function = new DesignerOutputFunction();
    function.setRenderer( new DesignerRenderer( getOutputProcessor(), componentFactory ) );
    return function;
  }

  /**
   * Lays the report out in a single run. The page is handed to the output processor when the report ends, so there
   * is no second, content-generating run.
   */
  @Override
  public void processReport() throws ReportProcessingException {
    try {
      prepareReportProcessing();
    } finally {
      close();
    }
  }
}
