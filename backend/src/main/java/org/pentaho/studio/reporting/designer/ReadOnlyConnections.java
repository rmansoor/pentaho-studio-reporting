package org.pentaho.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * The web designer's SQL runs (field list, preview, test, formula evaluation, top/bottom rows) on read-only
 * connections in a transaction that is rolled back when the connection closes (review of #57): a database that
 * honours read-only refuses writes a function call inside a SELECT could make, and anything else is undone. Asking for
 * a writable or auto-commit connection again is ignored. A safeguard, not the boundary: the connection's database
 * account is.
 */
final class ReadOnlyConnections {
  private static final Log LOG = LogFactory.getLog( ReadOnlyConnections.class );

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
      Connection c = delegate.createConnection( user, password );
      c.setReadOnly( true );
      boolean tx;
      try {
        c.setAutoCommit( false );
        tx = true;
      } catch ( SQLException e ) {
        tx = false;
        LOG.debug( "The connection can't start a transaction; it stays read-only", e );
      }
      final boolean rollback = tx;
      InvocationHandler h = ( proxy, m, args ) -> {
        switch ( m.getName() ) {
          case "setReadOnly":
          case "setAutoCommit":
          case "commit":
            return null; // stays read-only, in its transaction, never committed
          case "close":
            try {
              if ( rollback && !c.isClosed() ) {
                c.rollback();
              }
            } catch ( SQLException e ) {
              LOG.debug( "Rolling back a designer connection failed", e );
            }
            c.close();
            return null;
          case "unwrap":
            throw new SQLException( "Not available" );
          case "isWrapperFor":
            return false;
          default:
            try {
              return m.invoke( c, args );
            } catch ( InvocationTargetException e ) {
              throw e.getCause();
            }
        }
      };
      return (Connection) Proxy.newProxyInstance( ReadOnlyConnections.class.getClassLoader(), new Class<?>[] { Connection.class }, h );
    }

    @Override
    public Object getConnectionHash() {
      return delegate.getConnectionHash();
    }
  }
}
