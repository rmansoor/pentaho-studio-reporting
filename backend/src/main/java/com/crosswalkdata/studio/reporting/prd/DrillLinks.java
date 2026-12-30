/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.studio.util.Json;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Drill links (CWBA-101): a column's (or group's) {@code link} makes its cells open another document with
 * parameters from the row:
 * <pre>
 * {"type": "studio", "target": "/home/admin/Customers.xtable", "params": [{"name": "BC_TERRITORY", "field": "BC_TERRITORY"}]}
 * {"type": "prpt",   "target": "/public/Sales.prpt",          "params": [...]}
 * {"type": "url",    "target": "https://example.com/detail",  "params": [...]}
 * </pre>
 * Compiled to Report Designer's drill-down formula on the cell's link ({@code DRILLDOWN(profile; path; params)}): a
 * Studio document opens in its viewer (server URL + {@code api/repos/<path>/<ext>.view?...}), a .prpt in the Pentaho
 * report viewer ({@code local-sugar}), a URL as is ({@code generic-url}). The link works in HTML and
 * PDF and stays editable in Report Designer. A Studio report applies a parameter named after a filter as that
 * filter's value, and one named after a model column as a filter on that column.
 */
final class DrillLinks {
  static final List<String> TYPES = List.of( "studio", "prpt", "url" );
  static final int MAX_PARAMS = 10;

  private DrillLinks() {
  }

  static boolean has( JsonNode c ) {
    return c.path( "link" ).isObject();
  }

  /** Puts the link on a cell and styles it as a link; fields are the report fields the parameters may use. */
  static void apply( Element e, JsonNode link, Set<String> fields, java.awt.Color color ) {
    FormulaExpression href = new FormulaExpression();
    href.setFormula( formula( link, fields ) );
    e.setStyleExpression( ElementStyleKeys.HREF_TARGET, href );
    e.getStyle().setStyleProperty( TextStyleKeys.UNDERLINED, Boolean.TRUE );
    e.getStyle().setStyleProperty( ElementStyleKeys.PAINT, color );
  }

  static String formula( JsonNode link, Set<String> fields ) {
    String type = Json.text( link, "type", "studio" );
    if ( !TYPES.contains( type ) ) {
      throw new Json.BadRequest( "Unknown link type '" + type + "'" );
    }
    String target = Json.required( link, "target" ).trim();
    List<String[]> params = new ArrayList<>();
    for ( JsonNode p : link.path( "params" ) ) {
      String name = Json.required( p, "name" ).trim();
      String field = Json.required( p, "field" );
      if ( name.isEmpty() || !fields.contains( field ) ) {
        throw new Json.BadRequest( "Link parameter " + name + ": " + field + " is not a field of the report" );
      }
      params.add( new String[] { name, field } );
    }
    if ( params.size() > MAX_PARAMS ) {
      throw new Json.BadRequest( "A link can pass at most " + MAX_PARAMS + " parameters" );
    }
    switch ( type ) {
      case "url": {
        if ( !target.matches( "(?i)https?://.+" ) ) {
          throw new Json.BadRequest( "Link URLs must start with http:// or https://" );
        }
        return drilldown( "generic-url", quote( target ), params );
      }
      case "prpt": {
        if ( !target.toLowerCase().endsWith( ".prpt" ) ) {
          throw new Json.BadRequest( "Choose a .prpt report to link to" );
        }
        List<String[]> withPath = new ArrayList<>();
        // the sugar profile turns '/' into ':' but does not encode: encode each segment (spaces in folder names)
        withPath.add( new String[] { "::pentaho-path", null, pathId( target ).replace( ':', '/' ) } );
        withPath.addAll( params );
        return drilldown( "local-sugar", "NA()", withPath );
      }
      default: {
        String ext = target.substring( target.lastIndexOf( '.' ) + 1 ).toLowerCase();
        if ( !List.of( "xtable", "xview", "xboard" ).contains( ext ) ) {
          throw new Json.BadRequest( "Choose a Studio report, analysis or dashboard to link to" );
        }
        // generic-url with the server URL in front: the engine's own local-url profile has unbalanced brackets in
        // this release and never evaluates
        return drilldown( "generic-url", "ENV(\"pentahoBaseURL\") & " + quote( "api/repos/" + pathId( target ) + "/" + ext + ".view" ), params );
      }
    }
  }

  /** DRILLDOWN("profile"; path; {"name"; [field] | ...}); a parameter row with a constant value has field null. */
  static String drilldown( String profile, String path, List<String[]> params ) {
    StringBuilder f = new StringBuilder( "=DRILLDOWN(\"" ).append( profile ).append( "\"; " ).append( path ).append( "; " );
    if ( params.isEmpty() ) {
      f.append( "NA()" );
    } else {
      f.append( '{' );
      for ( int i = 0; i < params.size(); i++ ) {
        String[] p = params.get( i );
        f.append( i > 0 ? " | " : "" ).append( quote( p[ 0 ] ) ).append( "; " )
          .append( p[ 1 ] != null ? "[" + p[ 1 ].replace( "]", "" ) + "]" : quote( p[ 2 ] ) );
      }
      f.append( '}' );
    }
    return f.append( ')' ).toString();
  }

  static String quote( String s ) {
    return "\"" + s.replace( "\"", "\"\"" ) + "\"";
  }

  /** The repository path as the REST API spells it: '/' becomes ':', the rest URL-encoded. */
  static String pathId( String path ) {
    StringBuilder out = new StringBuilder();
    for ( String part : path.replaceAll( "^/+", "" ).split( "/" ) ) {
      out.append( ':' ).append( URLEncoder.encode( part, StandardCharsets.UTF_8 ).replace( "+", "%20" ) );
    }
    return out.toString();
  }

}
