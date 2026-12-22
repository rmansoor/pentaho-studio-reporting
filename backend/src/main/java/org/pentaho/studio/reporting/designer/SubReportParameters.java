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

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.SubReport;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * RD-6.2 (CWBA-258): what a sub-report takes from its parent and gives back. In the document, as in the engine, a
 * mapping's {@code name} is always the parent's field and its {@code alias} the sub-report's. An import reads the
 * parent's field once, as the sub-report starts; an export is read by the parent after the sub-report. One import of
 * {@code *} to {@code *} passes every field. The engine passes an export on under the sub-report's name, whatever the
 * parent's is, and exports of every field are switched off in it: new exports have one name and aren't {@code *}.
 */
final class SubReportParameters {
  static final int MAX_MAPPINGS = 200;
  private static final String ALL = "*";
  /** The engine's own values (who runs the report, the server's address): read by a report, never set by one. */
  private static final String SYSTEM = "env::";

  private SubReportParameters() {
  }

  /** Applies the edited mappings; returns how many of the two lists changed. A list left out stays as it is. */
  static int apply( SubReport report, String id, JsonNode before, JsonNode after ) {
    int changes = 0;
    if ( after.has( "inputMappings" ) && !same( before.path( "inputMappings" ), after.get( "inputMappings" ) ) ) {
      report.setInputMappings( read( id + ": imported parameters", before.path( "inputMappings" ), after.get( "inputMappings" ), true ) );
      changes++;
    }
    if ( after.has( "exportMappings" ) && !same( before.path( "exportMappings" ), after.get( "exportMappings" ) ) ) {
      report.setExportMappings( read( id + ": exported parameters", before.path( "exportMappings" ), after.get( "exportMappings" ), false ) );
      changes++;
    }
    return changes;
  }

  private static boolean same( JsonNode before, JsonNode after ) {
    return before.equals( after ) || before.isMissingNode() && after.isArray() && after.isEmpty();
  }

  private static ParameterMapping[] read( String where, JsonNode before, JsonNode after, boolean imports ) {
    if ( !after.isArray() || after.size() > MAX_MAPPINGS ) {
      throw new DocumentApplier.Refused( where + " are a list of at most " + MAX_MAPPINGS );
    }
    Set<JsonNode> stored = new HashSet<>();
    before.forEach( stored::add );
    List<ParameterMapping> out = new ArrayList<>();
    Set<String> targets = new HashSet<>();
    for ( JsonNode m : after ) {
      String name = m.path( "name" ).asText( "" );
      String alias = m.path( "alias" ).asText( "" );
      // the side that receives the value: the engine keeps one mapping for each
      String target = imports ? alias : name;
      if ( !targets.add( target ) ) {
        throw new DocumentApplier.Refused( where + ": two of them set " + target );
      }
      // one the file already has stays as it is, whatever it holds
      if ( !stored.contains( m ) ) {
        ReportData.name( name, where + ": the parent's field" );
        ReportData.name( alias, where + ": the sub-report's field" );
        if ( ALL.equals( name ) != ALL.equals( alias ) ) {
          throw new DocumentApplier.Refused( where + ": * stands for every field, on both sides" );
        }
        if ( !imports && ( ALL.equals( name ) || !name.equals( alias ) ) ) {
          throw new DocumentApplier.Refused( where + ": " + ( ALL.equals( name ) ? "choose the fields; every field can't be exported"
            : "the parent reads " + alias + " under that name; it can't be renamed to " + name ) );
        }
        if ( target.startsWith( SYSTEM ) ) {
          throw new DocumentApplier.Refused( where + ": " + target + " is a system value; it can be read, not set" );
        }
      }
      out.add( new ParameterMapping( name, alias ) );
    }
    return out.toArray( new ParameterMapping[ 0 ] );
  }
}
