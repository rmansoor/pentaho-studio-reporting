package org.pentaho.studio.reporting.meta;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.PluginQueries;

/**
 * Bean {@code xtable.query} (CWBA-140): one report-model query for another plugin, exactly as
 * {@code POST meta/query} runs it, in the calling user's session. Studio Dashboards uses it to answer a
 * dashboard's widget queries in one request. See {@link PluginQueries} for the contract.
 */
public class MetaQueryProvider extends PluginQueries.Provider {
  @Override
  protected Object query( JsonNode request ) {
    return new MetadataResource().runQuery( request );
  }
}
