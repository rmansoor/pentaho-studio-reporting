/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.parameters.AbstractParameter;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * The stored report's parameter defaults as a data row (RD-3.1, CWBA-245): what the data preview, the formula editor's
 * evaluation and top/bottom rules run the report's queries with. Only the stored report's own parameters and defaults
 * are used, never values from the browser. A default-value formula goes through {@link DesignerFormulas} (its refused
 * functions, size guards, bounded pool and time limit); one it refuses, or that fails, isn't used and is noted.
 * List parameters' own queries are never run: only their stored default counts.
 */
final class ParameterDefaults {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private ParameterDefaults() {
  }

  static StaticDataRow row( MasterReport report, List<String> notes ) {
    List<String> names = new ArrayList<>();
    List<Object> values = new ArrayList<>();
    ObjectNode known = F.objectNode();
    ParameterDefinitionEntry[] entries = report.getParameterDefinition() == null ? new ParameterDefinitionEntry[ 0 ]
      : report.getParameterDefinition().getParameterDefinitions();
    for ( ParameterDefinitionEntry p : entries ) {
      if ( SystemValues.reserved( p.getName() ) ) {
        continue; // a system value's name: the report's own value for it isn't used
      }
      Object v = p instanceof AbstractParameter ? ( (AbstractParameter) p ).getDefaultValue() : null;
      String formula = p.getParameterAttribute( ParameterAttributeNames.Core.NAMESPACE, ParameterAttributeNames.Core.DEFAULT_VALUE_FORMULA, null );
      if ( formula != null && !formula.isBlank() ) {
        Object computed = formula( p, formula, known, notes );
        if ( computed != null ) {
          v = computed;
        }
      }
      names.add( p.getName() );
      values.add( v );
      know( known, p.getName(), v );
    }
    return new StaticDataRow( names.toArray( new String[ 0 ] ), values.toArray() );
  }

  /** Adds a value to what formulas see (RD-4.2: the parameter preview's values too); arrays and long texts aren't. */
  static void know( ObjectNode known, String name, Object v ) {
    if ( v != null && !v.getClass().isArray() && known.size() < DesignerFormulas.MAX_VALUES ) {
      String s = v instanceof java.util.Date ? new java.text.SimpleDateFormat( "yyyy-MM-dd'T'HH:mm:ss" ).format( (java.util.Date) v ) : String.valueOf( v );
      if ( s.length() <= DesignerFormulas.MAX_VALUE_LENGTH ) {
        if ( v instanceof Number ) {
          known.put( name, new java.math.BigDecimal( s.trim() ) );
        } else if ( v instanceof Boolean ) {
          known.put( name, (Boolean) v );
        } else {
          known.put( name, s );
        }
      }
    }
  }

  /** A default-value formula's value, of the parameter's type; null (and a note) when it can't be used. */
  static Object formula( ParameterDefinitionEntry p, String formula, JsonNode known, List<String> notes ) {
    String refused = DesignerFormulas.refusal( formula );
    if ( refused != null ) {
      notes.add( "The default formula of parameter " + p.getName() + " isn't run here: " + refused );
      return null;
    }
    ObjectNode r;
    try {
      r = DesignerFormulas.evaluate( formula, known );
    } catch ( RuntimeException e ) {
      r = F.objectNode().put( "ok", false );
    }
    if ( !r.path( "ok" ).asBoolean() || !r.hasNonNull( "value" ) ) {
      notes.add( "The default formula of parameter " + p.getName() + " couldn't be evaluated here; its stored default is used"
        + ( r.hasNonNull( "error" ) ? " (" + r.get( "error" ).asText() + ")" : "" ) );
      return null;
    }
    String text = r.get( "value" ).asText();
    try {
      Class<?> type = p.getValueType() == null ? String.class : p.getValueType();
      if ( type.isAssignableFrom( String.class ) ) {
        return text;
      }
      if ( java.util.Date.class.isAssignableFrom( type ) ) {
        return new java.text.SimpleDateFormat( "yyyy-MM-dd'T'HH:mm:ss" ).parse( text );
      }
      return ConverterRegistry.toPropertyValue( text, type );
    } catch ( Exception e ) {
      notes.add( "The default formula of parameter " + p.getName() + " gives a value of another type; its stored default is used" );
      return null;
    }
  }
}
