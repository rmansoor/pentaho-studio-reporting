/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.studio.common.PluginQueries;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bean {@code xtable.formula.query} (CWBA-804): the formulas of Studio Dashboards' certified metrics on report models,
 * through {@link PluginQueries} ({@code PluginQueries.run("xtable.formula", ...)}). Only JDK types cross the boundary.
 * <ul>
 *   <li>{@code {"check": {"formula", "inputs": [names]}}}: {@code {"ok": true}} or {@code {"ok": false, "message",
 *   "column"?}};</li>
 *   <li>{@code {"evaluate": {"formula", "inputs": [names], "rows": [[numbers]]}}}: {@code {"values": [number|null]}}.</li>
 * </ul>
 * See {@link MetricFormulas} for what a formula may do. It never reads data: the caller passes the values.
 */
public class MetricFormulaProvider extends PluginQueries.Provider {
  @Override
  protected Object query( JsonNode request ) throws Exception {
    Map<String, Object> out = new LinkedHashMap<>();
    if ( request.path( "check" ).isObject() ) {
      JsonNode c = request.path( "check" );
      Map<String, Object> why = MetricFormulas.problem( Json.text( c, "formula", "" ), MetricFormulas.inputs( c ) );
      out.put( "ok", why == null );
      if ( why != null ) {
        out.putAll( why );
      }
      return out;
    }
    JsonNode e = request.path( "evaluate" );
    if ( !e.isObject() ) {
      throw new Json.BadRequest( "Ask to check or to evaluate a formula" );
    }
    List<String> inputs = MetricFormulas.inputs( e );
    JsonNode rowsIn = e.path( "rows" );
    if ( rowsIn.size() > MetricFormulas.MAX_ROWS ) {
      throw new Json.BadRequest( "Too many rows (at most " + MetricFormulas.MAX_ROWS + ")" );
    }
    List<List<Object>> rows = new ArrayList<>( rowsIn.size() );
    for ( JsonNode r : rowsIn ) {
      if ( r.size() > inputs.size() ) {
        throw new Json.BadRequest( "A row has more values than the metric has inputs" );
      }
      List<Object> row = new ArrayList<>( r.size() );
      r.forEach( v -> row.add( v.isNumber() ? (Object) v.doubleValue() : null ) );
      rows.add( row );
    }
    try {
      out.put( "values", MetricFormulas.evaluate( Json.text( e, "formula", "" ), inputs, rows ) );
    } catch ( java.util.concurrent.TimeoutException t ) {
      throw new Json.BadRequest( t.getMessage() );
    }
    return out;
  }
}
