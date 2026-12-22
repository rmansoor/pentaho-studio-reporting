/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import java.util.Set;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * RD-4.3: the report's system values, the engine's {@code env::} fields (who runs the report, the server's address,
 * the locale), as the field list labels them and as the formula editor evaluates them: for the caller, through
 * Pentaho's own report environment, which is what the report sees when it runs on the server.
 */
final class SystemValues {

  /** Each env:: field the engine maps (classic-engine.properties env-mapping), with what it holds. */
  static final Map<String, String> LABELS = new LinkedHashMap<>();

  static {
    LABELS.put( "env::username", "User name" );
    LABELS.put( "env::roles", "User's roles, comma separated" );
    LABELS.put( "env::roles-array", "User's roles, as a list" );
    LABELS.put( "env::locale", "Locale" );
    LABELS.put( "env::locale-language", "Locale's language" );
    LABELS.put( "env::locale-short", "Locale, short form" );
    LABELS.put( "env::serverBaseURL", "Server address" );
    LABELS.put( "env::pentahoBaseURL", "Pentaho address" );
    LABELS.put( "env::hostColonPort", "Host and port" );
    LABELS.put( "env::requestURL", "Request address" );
    LABELS.put( "env::solutionRoot", "Solution folder on the server" );
  }

  /**
   * Values the editor leaves out: the server's file-system path isn't shown in the editor (the report still sees
   * it), and a list has no single value to show.
   */
  private static final java.util.Set<String> NOT_EVALUATED = java.util.Set.of( "env::solutionRoot", "env::roles-array" );

  /** The environment's value for a property name (username, roles...); tests replace it. */
  static Function<String, Object> lookup = SystemValues::pentaho;

  private SystemValues() {
  }

  /** The engine's own fields: a report reads them; nothing in it may have such a name of its own. */
  static boolean reserved( String name ) {
    return name != null && name.startsWith( "env::" );
  }

  /** Refuses a name of a system value; {@code what} has it ("Parameter env::username"). */
  static void free( String name, String what ) {
    if ( reserved( name ) ) {
      throw new DocumentApplier.Refused( what + ": " + name + " is the name of a system value; choose another name" );
    }
  }

  /** Refuses a report that has something named like a system value. */
  static void check( MasterReport report ) {
    List<String> found = problems( report );
    if ( !found.isEmpty() ) {
      throw new DocumentApplier.Refused( found.get( 0 ) );
    }
  }

  /** What in a report has a system value's name: parameters, functions, and what sub-reports import or export. */
  static List<String> problems( MasterReport report ) {
    Set<String> found = new LinkedHashSet<>();
    ParameterPreview.names( report ).forEach( n -> problem( found, n, "A parameter of the report" ) );
    PreviewRules.walk( report, e -> {
      if ( e instanceof AbstractReportDefinition ) {
        for ( Expression x : ( (AbstractReportDefinition) e ).getExpressions().getExpressions() ) {
          problem( found, x.getName(), "A function of the report" );
        }
      }
      if ( e instanceof SubReport ) {
        for ( ParameterMapping m : ( (SubReport) e ).getInputMappings() ) {
          problem( found, m.getAlias(), "A sub-report's imported parameter" );
        }
        for ( ParameterMapping m : ( (SubReport) e ).getExportMappings() ) {
          problem( found, m.getName(), "A sub-report's exported parameter" );
        }
      }
    } );
    return new ArrayList<>( found );
  }

  private static void problem( Set<String> found, String name, String what ) {
    if ( reserved( name ) ) {
      found.add( what + " is named " + name + ", the name of a system value. Rename or remove it" );
    }
  }

  /** A field's label, or null when it isn't a system value. */
  static String label( String field ) {
    return LABELS.get( field );
  }

  /** Adds the caller's system values to {@code values} where it has none of its own. */
  static ObjectNode addTo( ObjectNode values ) {
    for ( String field : LABELS.keySet() ) {
      if ( NOT_EVALUATED.contains( field ) || values.has( field ) ) {
        continue;
      }
      Object v;
      try {
        v = lookup.apply( field.substring( "env::".length() ) );
      } catch ( RuntimeException | LinkageError e ) {
        v = null; // outside a running server
      }
      if ( v != null && !( v instanceof Object[] ) ) {
        values.put( field, String.valueOf( v ) );
      }
    }
    return values;
  }

  private static Object pentaho( String name ) {
    org.pentaho.reporting.engine.classic.core.ClassicEngineBoot boot = org.pentaho.reporting.engine.classic.core.ClassicEngineBoot.getInstance();
    return new org.pentaho.reporting.platform.plugin.PentahoReportEnvironment( boot.getGlobalConfig() ).getEnvironmentProperty( name );
  }
}
