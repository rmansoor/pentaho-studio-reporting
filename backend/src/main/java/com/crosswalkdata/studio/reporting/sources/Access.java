/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;

/** Who may do what with report data sources (CWBA-104). */
public final class Access {
  static final String ADMIN = "org.pentaho.security.administerSecurity";
  static final String AUTHOR = "org.pentaho.repository.create";

  private Access() {
  }

  /** Administrators choose which connections and catalogs reports may use. */
  public static boolean isAdmin() {
    return allowed( ADMIN );
  }

  /** Authors may create content (e.g. import reports). */
  public static boolean isAuthor() {
    return allowed( AUTHOR );
  }

  /**
   * Who may run queries they write on the approved sources: the dedicated "Write Report Queries" permission
   * ({@link WriteQueriesAction}), not content creation, so reading through a connection is granted deliberately.
   * Others only run queries saved in files they can read.
   */
  public static boolean canWriteQueries() {
    return allowed( WriteQueriesAction.NAME );
  }

  private static boolean allowed( String action ) {
    IAuthorizationPolicy p = PentahoSystem.get( IAuthorizationPolicy.class );
    return p != null && p.isAllowed( action );
  }
}
