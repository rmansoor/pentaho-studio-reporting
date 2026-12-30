/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.PluginQueries;
import org.pentaho.studio.util.Json;

/**
 * Bean {@code xtable.query} (CWBA-140): one report-model query for another plugin, exactly as
 * {@code POST meta/query} runs it, in the calling user's session. Studio Dashboards uses it to answer a
 * dashboard's widget queries in one request. See {@link PluginQueries} for the contract.
 *
 * <p>{@code {"describe": {"domain", "model"}}} instead answers the model's categories and columns as
 * {@code GET meta/model} does, for the user (CWBA-151: the widget assistant builds what the language model sees from it
 * on the server, rather than trusting the browser's copy).</p>
 */
public class MetaQueryProvider extends PluginQueries.Provider {
  @Override
  protected Object query( JsonNode request ) throws Exception {
    JsonNode describe = request.path( "describe" );
    if ( describe.isObject() ) {
      return new MetadataResource().describeModel( Json.required( describe, "domain" ), Json.required( describe, "model" ) );
    }
    return new MetadataResource().runQuery( request );
  }
}
