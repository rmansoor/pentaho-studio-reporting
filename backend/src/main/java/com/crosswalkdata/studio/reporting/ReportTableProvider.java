/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.PluginTables;
import org.pentaho.studio.render.StudioParams;
import org.pentaho.studio.render.TableData;

/**
 * Bean {@code xtable.tableData}: runs a report for another plugin (studio-dashboards renders report
 * widgets into dashboard PDFs with it). See {@link PluginTables} for the contract.
 */
public class ReportTableProvider extends PluginTables.Provider {
  @Override
  protected TableData table( JsonNode file, StudioParams params ) {
    return new ReportExecutor().toTable( file, params );
  }
}
