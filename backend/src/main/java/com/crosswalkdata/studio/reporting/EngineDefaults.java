/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchemaDefinition;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchemaUtility;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.util.Iterator;

/**
 * CWBA-1331: the engine's built-in data-schema rules (a Metadata column's model name becomes its label, its mask its
 * format, and so on) are read once per server, the first time a report needs them, through that report's resource
 * manager, and kept. The designer reads reports through a manager that sees only the report's own files
 * ({@code DocumentIO.confined()}), so a designer report that ran first left the server with no rules: Metadata
 * columns lost their names (COL0, COL1, ...) and formats in every report until a restart. This reads them once through
 * a full resource manager first, and repairs a rule set that was already left empty.
 */
public final class EngineDefaults {
  private static final Log LOG = LogFactory.getLog( EngineDefaults.class );
  static final String SCHEMA_KEYS = "org.pentaho.reporting.engine.classic.core.DataSchemaDefinition";

  private static volatile boolean ready;

  private EngineDefaults() {
  }

  /** Reads the engine's data-schema rules if that hasn't succeeded yet; never throws. */
  public static void ensure() {
    if ( ready ) {
      return;
    }
    synchronized ( EngineDefaults.class ) {
      if ( ready ) {
        return;
      }
      try {
        ClassicEngineBoot.getInstance().start();
        if ( !declared() ) {
          ready = true; // nothing to read
          return;
        }
        if ( empty( DataSchemaUtility.parseDefaults( new ResourceManager() ) ) ) {
          // kept from an earlier read that couldn't see the files: read again
          DataSchemaUtility.clearCachedDataSchema();
          if ( empty( DataSchemaUtility.parseDefaults( new ResourceManager() ) ) ) {
            DataSchemaUtility.clearCachedDataSchema(); // let the next attempt read again
            LOG.warn( "Studio Reporting: the reporting engine's data-schema rules could not be read; reports on "
              + "Metadata models will show columns without their model names and formats" );
            return;
          }
        }
        ready = true;
      } catch ( RuntimeException | LinkageError e ) {
        LOG.warn( "Studio Reporting: the reporting engine's data-schema rules could not be read", e );
      }
    }
  }

  static boolean declared() {
    Iterator<?> keys = ClassicEngineBoot.getInstance().getGlobalConfig().findPropertyKeys( SCHEMA_KEYS );
    return keys.hasNext();
  }

  static boolean empty( DataSchemaDefinition d ) {
    return d.getIndirectRules().length == 0 && d.getDirectRules().length == 0 && d.getGlobalRules().length == 0;
  }

  /** For tests: forget that the rules were read. */
  static void reset() {
    ready = false;
  }
}
