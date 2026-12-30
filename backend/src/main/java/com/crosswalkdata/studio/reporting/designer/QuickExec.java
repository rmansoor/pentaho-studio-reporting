/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The {@code exec} of Quick settings (CWBA-706): the query a saved report runs on the server, worked out from the
 * settings as the editor works it out when it saves (reportExec and queryBody in studio-common's reportModel.ts). A
 * .prpt keeps no stored queries (CWBA-384), so its server-side runs (dashboard PDFs and schedules) get theirs from here.
 * Keep the two in step: QuickExecTest compares this with the exec the editor saved in real Quick reports.
 */
final class QuickExec {
  private static final Set<String> NULL_OPS = Set.of( "IS_NULL", "NOT_NULL" );

  private QuickExec() {
  }

  /** The settings with their exec, as the editor would have saved them (no dashboard bindings). */
  static JsonNode with( JsonNode settings ) {
    if ( settings == null || !settings.isObject() ) {
      return settings;
    }
    ObjectNode out = settings.deepCopy();
    out.set( "exec", of( settings ) );
    return out;
  }

  static ObjectNode of( JsonNode spec ) {
    ObjectNode exec = Json.MAPPER.createObjectNode();
    if ( spec.hasNonNull( "source" ) ) {
      // CWBA-104: the server reads the query's fields (in SELECT order) and parameters from here
      ObjectNode q = exec.putObject( "query" );
      ArrayNode cols = q.putArray( "columns" );
      spec.path( "source" ).path( "columns" ).forEach( c -> field( cols, c.path( "name" ).asText(), "NONE" ) );
      q.putArray( "filters" );
      ArrayNode params = exec.putArray( "params" );
      for ( JsonNode p : spec.path( "source" ).path( "params" ) ) {
        ObjectNode o = params.addObject();
        copy( p, "name", o, "name" );
        copy( p, "label", o, "label" );
        o.put( "op", p.path( "multi" ).asBoolean() ? "IN" : "EQUAL" );
        copy( p, "name", o, "column" );
        ArrayNode vs = o.putArray( "values" );
        p.path( "default" ).forEach( v -> vs.addObject().<ObjectNode>set( "u", v.deepCopy() ).set( "c", v.deepCopy() ) );
      }
      return exec;
    }
    ObjectNode q = body( spec );
    exec.set( "query", q );
    ArrayNode filters = q.putArray( "filters" );
    ArrayNode params = exec.putArray( "params" );
    for ( JsonNode f : spec.path( "filters" ) ) {
      String op = f.path( "op" ).asText();
      ObjectNode o = filters.addObject();
      copy( f, "column", o, "column" );
      copy( f, "op", o, "op" );
      copy( f, "values", o, "values" );
      o.put( "combine", f.hasNonNull( "combine" ) ? f.get( "combine" ).asText() : "AND" );
      aggregation( f, o );
      if ( !NULL_OPS.contains( op ) ) {
        copy( f, "id", o, "param" );
        ObjectNode p = params.addObject();
        copy( f, "id", p, "name" );
        String label = f.path( "prompt" ).path( "label" ).asText( "" );
        if ( !label.isEmpty() ) {
          p.put( "label", label );
        } else {
          copy( f, "caption", p, "label" );
        }
        copy( f, "op", p, "op" );
        copy( f, "column", p, "column" );
        ArrayNode vs = p.putArray( "values" );
        f.path( "values" ).forEach( v -> vs.addObject().<ObjectNode>set( "u", v.deepCopy() ).set( "c", v.deepCopy() ) );
      }
    }
    return exec;
  }

  /** queryBody without filters: the fields, sorts and limits. */
  private static ObjectNode body( JsonNode spec ) {
    ObjectNode q = Json.MAPPER.createObjectNode();
    copy( spec, "domain", q, "domain" );
    copy( spec, "model", q, "model" );
    copy( spec.path( "options" ), "distinct", q, "distinct" );
    copy( spec.path( "options" ), "rowLimit", q, "limit" );
    JsonNode crosstab = spec.path( "crosstab" );
    if ( "crosstab".equals( spec.path( "options" ).path( "layout" ).asText() ) && crosstab.isObject() ) {
      // CWBA-100: only the crosstab's fields, sorted by the row fields, then the column fields (as the engine needs)
      ArrayNode cols = q.putArray( "columns" );
      for ( String part : new String[] { "rows", "columns", "measures" } ) {
        crosstab.path( part ).forEach( f -> field( cols, f.asText(), crossAgg( spec, f.asText() ) ) );
      }
      ArrayNode sorts = q.putArray( "sorts" );
      for ( String part : new String[] { "rows", "columns" } ) {
        crosstab.path( part ).forEach( f -> sort( sorts, f.asText(), crossAgg( spec, f.asText() ), "ASC" ) );
      }
      return q;
    }
    ArrayNode cols = q.putArray( "columns" );
    List<String> seen = new ArrayList<>();
    spec.path( "groups" ).forEach( g -> {
      field( cols, g.path( "column" ).asText(), "NONE" );
      seen.add( g.path( "column" ).asText() );
    } );
    spec.path( "columns" ).forEach( c -> {
      if ( !calc( c ) ) {
        field( cols, c.path( "column" ).asText(), c.path( "aggregation" ).asText() );
        seen.add( c.path( "column" ).asText() );
      }
    } );
    spec.path( "columns" ).forEach( c -> c.path( "calc" ).path( "refs" ).forEach( r -> {
      if ( !seen.contains( r.path( "column" ).asText() ) ) {
        field( cols, r.path( "column" ).asText(), r.path( "aggregation" ).asText() );
        seen.add( r.path( "column" ).asText() );
      }
    } ) );
    // A rank column orders the rows by its source within the innermost group (the server does the same).
    JsonNode rank = null;
    for ( JsonNode c : spec.path( "columns" ) ) {
      JsonNode calc = c.path( "calc" );
      if ( "rank".equals( calc.path( "kind" ).asText() ) && !calc.path( "source" ).asText( "" ).isEmpty() ) {
        rank = calc;
        break;
      }
    }
    JsonNode rankSrc = null;
    if ( rank != null ) {
      for ( JsonNode c : spec.path( "columns" ) ) {
        if ( !calc( c ) && c.path( "column" ).asText().equals( rank.path( "source" ).asText() ) ) {
          rankSrc = c;
          break;
        }
      }
    }
    ArrayNode sorts = q.putArray( "sorts" );
    spec.path( "groups" ).forEach( g -> sort( sorts, g.path( "column" ).asText(), "NONE", g.path( "sort" ).asText() ) );
    if ( rankSrc != null ) {
      sort( sorts, rankSrc.path( "column" ).asText(), rankSrc.path( "aggregation" ).asText(),
        "asc".equals( rank.path( "dir" ).asText() ) ? "ASC" : "DESC" );
    }
    for ( JsonNode c : spec.path( "columns" ) ) {
      if ( !c.path( "sort" ).asText( "" ).isEmpty() && !calc( c )
        && ( rankSrc == null || !c.path( "column" ).asText().equals( rankSrc.path( "column" ).asText() ) ) ) {
        sort( sorts, c.path( "column" ).asText(), c.path( "aggregation" ).asText(), c.path( "sort" ).asText() );
      }
    }
    return q;
  }

  private static boolean calc( JsonNode column ) {
    return column.hasNonNull( "calc" );
  }

  private static String crossAgg( JsonNode spec, String field ) {
    for ( JsonNode c : spec.path( "columns" ) ) {
      if ( c.path( "column" ).asText().equals( field ) && !calc( c ) ) {
        return c.path( "aggregation" ).asText();
      }
    }
    return "NONE";
  }

  private static void field( ArrayNode cols, String column, String aggregation ) {
    cols.addObject().put( "column", column ).put( "aggregation", aggregation );
  }

  private static void sort( ArrayNode sorts, String column, String aggregation, String dir ) {
    sorts.addObject().put( "column", column ).put( "aggregation", aggregation ).put( "dir", dir );
  }

  private static void aggregation( JsonNode f, ObjectNode o ) {
    String a = f.path( "aggregation" ).asText( "" );
    if ( !a.isEmpty() && !"NONE".equals( a ) ) {
      o.put( "aggregation", a );
    }
  }

  /** As JSON.stringify writes it: a missing or undefined value is left out. */
  private static void copy( JsonNode from, String key, ObjectNode to, String as ) {
    JsonNode v = from.get( key );
    if ( v != null ) {
      to.set( as, v.deepCopy() );
    }
  }
}
