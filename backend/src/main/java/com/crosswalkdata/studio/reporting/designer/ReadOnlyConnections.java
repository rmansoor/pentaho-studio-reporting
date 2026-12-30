/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.studio.common.sql.ReadOnlyJdbc;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * The reporting engine's adapter to the shared read-only connections ({@link ReadOnlyJdbc}, CWBA-334): the web
 * designer's SQL runs (field list, preview, test, formula evaluation, top/bottom rows, parameter lists) on connections
 * that are read-only, in a transaction rolled back when they close (review of #57). A safeguard, not the boundary:
 * the connection's database account is.
 */
final class ReadOnlyConnections {

  private ReadOnlyConnections() {
  }

  static ConnectionProvider wrap( ConnectionProvider p ) {
    return p == null || p instanceof ReadOnly ? p : new ReadOnly( p );
  }

  static final class ReadOnly implements ConnectionProvider {
    private static final long serialVersionUID = 1L;
    final ConnectionProvider delegate;

    ReadOnly( ConnectionProvider delegate ) {
      this.delegate = delegate;
    }

    @Override
    public Connection createConnection( String user, String password ) throws SQLException {
      return ReadOnlyJdbc.connection( delegate.createConnection( user, password ) );
    }

    @Override
    public Object getConnectionHash() {
      return delegate.getConnectionHash();
    }
  }
}
