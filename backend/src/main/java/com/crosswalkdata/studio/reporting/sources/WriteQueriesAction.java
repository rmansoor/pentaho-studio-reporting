/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import org.pentaho.platform.engine.security.authorization.core.AbstractAuthorizationAction;

/**
 * The "Write Report Queries" permission: may write SQL and MDX queries for reports on the approved data sources
 * (CWBA-104). Administrators assign it to roles (Administration, Users &amp; Roles); administrator roles have it.
 * It is separate from creating content, because allowing a connection lets everyone with this permission read
 * everything that connection's database account can see.
 */
public class WriteQueriesAction extends AbstractAuthorizationAction {
  // Keeps its org.pentaho name after the package move (CWBA-1140): roles store this name, so a new one would drop the permission.
  public static final String NAME = "org.pentaho.studio.reporting.writeQueries";

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getLocalizedDisplayName( String localeString ) {
    return "Write Report Queries";
  }

  @Override
  public String getLocalizedDescription( String localeString ) {
    return "Allows writing SQL and MDX queries for Studio reports on the data sources an administrator approved. "
      + "Anyone with it can read everything the approved connections' database accounts can see.";
  }
}
