/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import com.crosswalkdata.studio.reporting.prd.ConditionalFormats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Conditional formatting in the web designer (RD-2.5, CWBA-243): Quick report's rules (CWBA-95: value, top/bottom,
 * colour scale, arrows) compiled by the same compiler for a designer element's field, as the expressions the designer
 * adds: style formulas, a format-string formula (arrows), and the report's per-group min/max functions. Top/bottom
 * thresholds come from the stored report's rows (its own allow-listed data sources, at most
 * {@link DesignerFields#MAX_ROWS}, the time limit) and are fixed when the rules are applied, as in Quick report.
 */
public final class DesignerConditional {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final String FX = "org.pentaho.reporting.engine.classic.core.function.FormulaExpression";
  static final String CORE = "http://reporting.pentaho.org/namespaces/engine/attributes/core";

  private DesignerConditional() {
  }

  /**
   * {field, rules, group (the group the per-group rules use, or none for the whole report), groupFields (its fields,
   * outermost first), format} for a stored report; the rows are read only when a top/bottom rule needs them.
   */
  public static ObjectNode compile( JsonNode req, MasterReport stored ) {
    String field = req.path( "field" ).asText( "" );
    if ( field.isBlank() ) {
      throw new DocumentApplier.Refused( "Conditional formatting needs a field" );
    }
    String group = req.path( "group" ).isTextual() && !req.path( "group" ).asText().isBlank() ? req.get( "group" ).asText() : null;
    List<String> groupFields = new ArrayList<>();
    req.path( "groupFields" ).forEach( g -> groupFields.add( g.asText() ) );
    if ( group == null ) {
      groupFields.clear();
    }
    List<String> types = new ArrayList<>();
    groupFields.forEach( g -> types.add( "" ) );
    ConditionalFormats.Scope scope = new ConditionalFormats.Scope( group, groupFields.size(), groupFields, types );
    String format = req.path( "format" ).asText( "" );
    String base = ( format.isBlank() ? "#,##0.##" : format ).replace( "\"", "\"\"" );
    boolean[] rowsRead = { false };
    ConditionalFormats.Target target = new ConditionalFormats.Target( field, scope, () -> {
      rowsRead[ 0 ] = true;
      String[] cols = new String[ groupFields.size() + 1 ];
      for ( int i = 0; i < groupFields.size(); i++ ) {
        cols[ i ] = groupFields.get( i );
      }
      cols[ groupFields.size() ] = field;
      List<Object[]> rows = stored == null ? null : DesignerFields.rows( stored, cols );
      if ( rows == null ) {
        throw new DocumentApplier.Refused( "Top/bottom rules need the report's data: its query couldn't be read on the web, or it has more than "
          + DesignerFields.MAX_ROWS + " rows" );
      }
      Map<List<Object>, List<Double>> byGroup = new LinkedHashMap<>();
      for ( Object[] r : rows ) {
        Object v = r[ groupFields.size() ];
        if ( v instanceof Number ) {
          List<Object> key = new ArrayList<>();
          for ( int i = 0; i < groupFields.size(); i++ ) {
            key.add( r[ i ] );
          }
          byGroup.computeIfAbsent( key, k -> new ArrayList<>() ).add( ( (Number) v ).doubleValue() );
        }
      }
      return byGroup;
    }, base, false );
    ConditionalFormats.Compiled c;
    try {
      c = ConditionalFormats.compile( req.path( "rules" ), target );
    } catch ( RuntimeException e ) {
      if ( e instanceof DocumentApplier.Refused ) {
        throw e;
      }
      throw new DocumentApplier.Refused( e.getMessage() == null ? "The rules can't be compiled" : e.getMessage() );
    }
    ObjectNode out = F.objectNode();
    ObjectNode styles = out.putObject( "styleExpressions" );
    for ( Map.Entry<StyleKey, String> e : c.styles.entrySet() ) {
      styles.set( e.getKey().getName(), formula( e.getValue() ) );
    }
    ObjectNode attrs = out.putObject( "attributeExpressions" );
    if ( c.formatString != null ) {
      attrs.putObject( CORE ).set( "format-string", formula( c.formatString ) );
    }
    ArrayNode fns = out.putArray( "functions" );
    for ( String[] fn : c.functions ) {
      ObjectNode f = fns.addObject();
      f.put( "class", "min".equals( fn[ 1 ] ) ? "org.pentaho.reporting.engine.classic.core.function.TotalItemMinFunction"
        : "org.pentaho.reporting.engine.classic.core.function.TotalItemMaxFunction" );
      f.put( "name", fn[ 0 ] );
      ObjectNode p = f.putObject( "properties" ).put( "field", fn[ 2 ] );
      if ( fn[ 3 ] != null ) {
        p.put( "group", fn[ 3 ] );
      }
    }
    if ( rowsRead[ 0 ] ) {
      out.put( "note", "Top/bottom cut-offs are worked out from today's data and saved in the formulas, as in Quick report; apply the rules again when the data changes" );
    }
    return out;
  }

  private static ObjectNode formula( String f ) {
    ObjectNode n = F.objectNode().put( "class", FX );
    n.putObject( "properties" ).put( "formula", f );
    return n;
  }
}
