/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.PluginQueries;
import org.pentaho.studio.util.Json;

/**
 * Bean {@code prpt.query} (CWBA-706): the Quick settings of a .prpt, for Studio Dashboards' server-side rendering of a
 * report widget (dashboard PDFs and schedules), read with the calling user's access, as {@code GET
 * designer/quick/table} reads them. {@code {"path"}} in; the settings, with the query saved in the file, out. They stay
 * on the server: the dashboard runs them through {@code xtable.tableData} as it runs a saved .xtable.
 */
public class QuickTableProvider extends PluginQueries.Provider {
  @Override
  protected Object query( JsonNode request ) {
    return QuickResource.readableSettings( Json.required( request, "path" ) );
  }
}
