package org.pentaho.studio.reporting.sources;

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

  /** Authors (may create content) may run queries they write; others only run queries saved in files they can read. */
  public static boolean isAuthor() {
    return allowed( AUTHOR );
  }

  private static boolean allowed( String action ) {
    IAuthorizationPolicy p = PentahoSystem.get( IAuthorizationPolicy.class );
    return p != null && p.isAllowed( action );
  }
}
