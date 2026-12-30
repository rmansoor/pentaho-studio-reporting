/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Calculated columns (CWBA-96), for the report editor:
 * <ul>
 *   <li>GET {@code /formula/functions}: the formula functions by category, for the function picker.</li>
 *   <li>POST {@code /formula/validate} {"formula", "fields": [names]}: {"ok": true} or {"ok": false, "message",
 *   "column"} (1-based position in the formula).</li>
 *   <li>POST {@code /formula/calc} {"file", "fields": [query field names], "rows": [[...]]}: the calculated values
 *   for the editor's live table, {"columns": [names], "values": [[...]], "errors": {columnId: {...}}}.</li>
 * </ul>
 */
@Path( "/studio-reporting/api/formula" )
public class FormulaResource {
  private static final Log LOG = LogFactory.getLog( FormulaResource.class );
  /**
   * Any signed-in user may call {@code /calc}: viewers of a report with calculated columns need it, so it is not
   * limited to authors. The formula engine is sandboxed (no data access), so what it costs is CPU; the limits keep
   * that to what a report view can need: no more rows than a query returns, and a bounded number of values.
   */
  static final int MAX_ROWS = com.crosswalkdata.studio.reporting.meta.MetadataResource.HARD_ROW_LIMIT;
  /** Rows times calculated columns. */
  static final long MAX_VALUES = 1_000_000L;
  static final int MAX_FIELDS = 500;

  @GET
  @Path( "/functions" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response functions() {
    try {
      return Json.ok( CalcColumns.functions( Locale.US ) );
    } catch ( Exception e ) {
      LOG.error( "Listing formula functions failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  @POST
  @Path( "/validate" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response validate( String body ) {
    try {
      JsonNode req = Json.parse( body );
      Set<String> fields = new HashSet<>();
      req.path( "fields" ).forEach( f -> fields.add( f.asText() ) );
      String f = Json.text( req, "formula", "" ).trim();
      Map<String, Object> err = CalcColumns.check( f.startsWith( "=" ) ? f.substring( 1 ) : f, fields::contains, new HashSet<>() );
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "ok", err == null );
      if ( err != null ) {
        out.putAll( err );
        // positions refer to the formula as typed (with a leading '=' if any)
        if ( f.startsWith( "=" ) && err.get( "column" ) instanceof Integer ) {
          out.put( "column", (Integer) err.get( "column" ) + 1 );
        }
      }
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "Formula validation failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /** POST {"formula", "control"?, "dataType"?}: {"values": [...]} (a prompt's default formula, CWBA-103). */
  @POST
  @Path( "/eval" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response eval( String body ) {
    try {
      JsonNode req = Json.parse( body );
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "values", PromptRules.evaluate( Json.required( req, "formula" ).trim(), Json.text( req, "control", "" ), Json.text( req, "dataType", "" ) ) );
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "Formula evaluation failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /** Why a {@code /calc} request is refused for its size, or null. */
  static String tooMuch( int fields, JsonNode rows, JsonNode columns ) {
    if ( fields > MAX_FIELDS ) {
      return "Too many fields (at most " + MAX_FIELDS + ")";
    }
    if ( rows.size() > MAX_ROWS ) {
      return "Too many rows (at most " + MAX_ROWS + ")";
    }
    for ( JsonNode r : rows ) {
      if ( r.size() > fields ) {
        return "A row has more values than there are fields";
      }
    }
    long calcs = 0;
    for ( JsonNode c : columns ) {
      calcs += CalcColumns.isCalc( c ) ? 1 : 0;
    }
    if ( calcs * rows.size() > MAX_VALUES ) {
      return "Too many values to calculate (rows times calculated columns, at most " + MAX_VALUES + ")";
    }
    return null;
  }

  @POST
  @Path( "/calc" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response calc( String body ) {
    try {
      JsonNode req = Json.parse( body );
      List<String> fields = new ArrayList<>();
      req.path( "fields" ).forEach( f -> fields.add( f.asText() ) );
      JsonNode rowsNode = req.path( "rows" );
      String tooMuch = tooMuch( fields.size(), rowsNode, req.path( "file" ).path( "columns" ) );
      if ( tooMuch != null ) {
        return Json.error( 400, tooMuch );
      }
      List<List<Object>> rows = new ArrayList<>( rowsNode.size() );
      for ( JsonNode r : rowsNode ) {
        List<Object> row = new ArrayList<>( r.size() );
        for ( JsonNode v : r ) {
          row.add( v.isNull() ? null : v.isNumber() ? (Object) v.doubleValue() : v.isBoolean() ? (Object) v.booleanValue() : v.asText() );
        }
        rows.add( row );
      }
      CalcColumns.Plan plan = CalcColumns.plan( req.path( "file" ), fields );
      List<String> names = new ArrayList<>();
      plan.ordered.forEach( c -> names.add( c.name ) );
      List<List<Object>> values = new ArrayList<>( rows.size() );
      for ( Object[] v : CalcColumns.evaluate( plan, rows ) ) {
        List<Object> out = new ArrayList<>( v.length );
        for ( Object o : v ) {
          out.add( Json.value( o ) );
        }
        values.add( out );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "columns", names );
      out.put( "values", values );
      out.put( "errors", plan.errors );
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "Calculated columns failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }
}
