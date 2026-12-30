/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * RD-14.5 (CWBA-385): a schedule on a Quick report that was converted runs its .prpt, as the schedule's owner, with
 * the schedule's output and values. The platform's schedule is not changed: it still names the .xtable, which stays
 * as the backup, and runs the .xtable again if the .prpt goes or can't take the schedule's values.
 */
public final class QuickRedirect {
  private static final Log LOG = LogFactory.getLog( QuickRedirect.class );
  /** The largest .prpt read for a schedule. */
  static final int MAX_BYTES = 64 * 1024 * 1024;

  private QuickRedirect() {
  }

  /**
   * The converted report to run in place of the Quick report at this path, with the schedule's values set; null to
   * run the Quick report as before (not converted, the .prpt can't be read, or it has no parameter for a value).
   *
   * @param values the schedule's values, by parameter name (the Quick report's filter parameters)
   */
  public static MasterReport scheduled( IUnifiedRepository repo, String path, Map<String, List<String>> values ) {
    if ( repo == null || path == null || !path.toLowerCase( java.util.Locale.ROOT ).endsWith( ".xtable" ) ) {
      return null;
    }
    try {
      String target = new QuickMigration( repo, f -> null, () -> false ).target( path );
      if ( target == null ) {
        return null;
      }
      RepositoryFile f = repo.getFile( target );
      if ( f == null || f.isFolder() ) {
        return null;
      }
      byte[] bytes;
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        bytes = in.readNBytes( MAX_BYTES + 1 );
      }
      if ( bytes.length > MAX_BYTES ) {
        LOG.warn( "The schedule on " + path + " runs the Quick report: its converted report " + target + " is too large" );
        return null;
      }
      MasterReport report = DocumentIO.parse( bytes );
      if ( !apply( report, values ) ) {
        LOG.info( "The schedule on " + path + " runs the Quick report: " + target + " has no parameter for one of the schedule's values" );
        return null;
      }
      LOG.info( "The schedule on " + path + " runs its converted report " + target );
      return report;
    } catch ( Exception e ) {
      LOG.warn( "The schedule on " + path + " runs the Quick report: its converted report couldn't be read (" + e.getClass().getSimpleName() + ")" );
      return null;
    }
  }

  /** Sets each value on the report's parameter of that name, typed as the parameter is; false when one has no parameter. */
  static boolean apply( MasterReport report, Map<String, List<String>> values ) {
    if ( values == null || values.isEmpty() ) {
      return true;
    }
    ParameterDefinitionEntry[] defs = report.getParameterDefinition() == null ? new ParameterDefinitionEntry[ 0 ]
      : report.getParameterDefinition().getParameterDefinitions();
    for ( Map.Entry<String, List<String>> v : values.entrySet() ) {
      ParameterDefinitionEntry def = null;
      for ( ParameterDefinitionEntry d : defs ) {
        if ( d.getName().equals( v.getKey() ) ) {
          def = d;
        }
      }
      if ( def == null ) {
        return false;
      }
      Class<?> type = def.getValueType();
      boolean multi = type.isArray();
      Class<?> one = multi ? type.getComponentType() : type;
      // the types a converted Quick report's parameters have; others (an edit in Designer) run the Quick report
      boolean num = one == Double.class || one == Number.class;
      if ( !num && one != String.class && one != Object.class ) {
        return false;
      }
      try {
        report.getParameterValues().put( v.getKey(), com.crosswalkdata.studio.reporting.prd.ReportCompiler.typed( v.getValue(), num, multi ) );
      } catch ( NumberFormatException e ) {
        return false;
      }
    }
    return true;
  }
}
