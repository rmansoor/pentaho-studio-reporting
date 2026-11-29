package org.pentaho.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.TableBackgroundAction;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.render.TableData;

/** Scheduler / "Run in background" action for .xtable (bean {@code xtable.backgroundExecution}). */
public class ReportBackgroundAction extends TableBackgroundAction {
  @Override
  protected TableData table( JsonNode file, StudioParams params ) {
    return new ReportExecutor().toTable( file, params );
  }

  @Override
  protected String label() {
    return "Studio Reporting";
  }
}
